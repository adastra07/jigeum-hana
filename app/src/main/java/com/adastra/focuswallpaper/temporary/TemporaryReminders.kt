package com.adastra.focuswallpaper.temporary

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.provider.Settings
import com.adastra.focuswallpaper.MainActivity
import com.adastra.focuswallpaper.R
import com.adastra.focuswallpaper.TimerEngine
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

internal class TemporaryReminders(private val context: Context) {
    private val prefs = context.getSharedPreferences("temporary_reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun settings() = ReminderSchedule(prefs.getBoolean("enabled", false), readAlarms())

    private fun readAlarms(): List<ReminderAlarm> {
        val saved = prefs.getString("alarms", null)
        if (saved != null) {
            val array = runCatching { JSONArray(saved) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                runCatching {
                    val item = array.getJSONObject(index)
                    val days = item.getJSONArray("days")
                    val weekdays = (0 until days.length()).map { DayOfWeek.of(days.getInt(it)) }.toSet()
                    decode(item, item.getString("id"), weekdays)
                }.getOrNull()
            }.distinctBy { it.id }
        }
        // v1.39 stored at most one reminder per weekday. Preserve the settings of every saved day.
        val previous = DayOfWeek.values().mapNotNull { day ->
            val item = prefs.getString("day_${day.value}", null) ?: return@mapNotNull null
            runCatching { decode(JSONObject(item), "legacy-${day.value}", setOf(day)) }.getOrNull()
        }
        persist(previous)
        return previous
    }

    private fun decode(item: JSONObject, id: String, days: Set<DayOfWeek>): ReminderAlarm? = ReminderAlarm(
        id = id, days = days, enabled = item.getBoolean("enabled"), title = item.getString("title"),
        mode = ReminderMode.valueOf(item.getString("mode")), intervalMinutes = item.getInt("interval"),
        clockMinute = item.getInt("clockMinute"), start = item.getInt("start"), end = item.getInt("end"),
        sound = item.getBoolean("sound"), vibration = item.getBoolean("vibration"),
        autoDismiss = item.optBoolean("autoDismiss", false)
    ).takeIf(ReminderAlarm::isValid)

    private fun persist(items: List<ReminderAlarm>) {
        val encoded = JSONArray()
        items.forEach { alarm ->
            encoded.put(JSONObject().put("id", alarm.id).put("days", JSONArray(alarm.days.map { it.value }))
                .put("enabled", alarm.enabled).put("title", alarm.title).put("mode", alarm.mode.name)
                .put("interval", alarm.intervalMinutes).put("clockMinute", alarm.clockMinute).put("start", alarm.start)
                .put("end", alarm.end).put("sound", alarm.sound).put("vibration", alarm.vibration)
                .put("autoDismiss", alarm.autoDismiss))
        }
        val update = prefs.edit().putString("alarms", encoded.toString())
        DayOfWeek.values().forEach { update.remove("day_${it.value}") }
        update.apply()
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("enabled", enabled).apply()
        sync()
    }

    fun save(alarm: ReminderAlarm) {
        require(alarm.isValid())
        val items = readAlarms()
        persist(if (items.any { it.id == alarm.id }) items.map { if (it.id == alarm.id) alarm else it } else items + alarm)
        sync(replace = true)
    }

    fun remove(id: String) {
        val before = readAlarms()
        val after = before.filterNot { it.id == id }
        if (after.size == before.size) return
        persist(after)
        context.getSystemService(NotificationManager::class.java).cancel(notificationTag(id), 1)
        sync(replace = true)
    }

    fun sync(replace: Boolean = false, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) {
        val previous = prefs.getLong("scheduledAt", 0)
        if (previous == 0L && !prefs.getBoolean("enabled", false)) return
        val settings = settings()
        val exact = TimerEngine.exactAllowed(context)
        val allowed = TimerEngine.notificationsAllowed(context)
        val next = if (allowed) settings.nextAfter(now, zone)?.toEpochMilli() else null
        val pending = if (previous > 0) alarmIntent(previous, PendingIntent.FLAG_NO_CREATE) else null
        val previousDue = previous > 0 && allowed && settings.dueAlarms(Instant.ofEpochMilli(previous), now, zone).isNotEmpty()
        if (!replace && pending != null && prefs.getBoolean("scheduledExactly", false) == exact &&
            (previous == next || previousDue)) return

        if (pending != null) {
            alarms.cancel(pending)
            pending.cancel()
        }
        if (next == null) {
            prefs.edit().remove("scheduledAt").remove("scheduledExactly").apply()
            return
        }
        val intent = checkNotNull(alarmIntent(next, PendingIntent.FLAG_UPDATE_CURRENT))
        val scheduledExactly = try {
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
            exact
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
            false
        }
        prefs.edit().putLong("scheduledAt", next).putBoolean("scheduledExactly", scheduledExactly).apply()
    }

    fun fire(at: Long, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) {
        if (at <= 0 || at != prefs.getLong("scheduledAt", 0)) return
        val due = settings().dueAlarms(Instant.ofEpochMilli(at), now, zone)
        // Rearm from the delivery time so every eligible alarm posts at most once per broadcast.
        sync(replace = true, now = now, zone = zone)
        if (TimerEngine.notificationsAllowed(context)) due.forEach(::show)
    }

    private fun alarmIntent(at: Long, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        context, 0, Intent(context, TemporaryReminderReceiver::class.java).setAction(FIRE_ACTION)
            .setData(Uri.fromParts("jigeum-temporary-reminder", at.toString(), null)),
        flag or PendingIntent.FLAG_IMMUTABLE
    )

    private fun show(rule: ReminderAlarm) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val alerts = when {
            rule.sound && rule.vibration -> "소리·진동"
            rule.sound -> "소리"
            rule.vibration -> "진동"
            else -> "무음"
        }
        val channelId = "temporary_reminders_${if (rule.sound) 1 else 0}${if (rule.vibration) 1 else 0}"
        manager.createNotificationChannel(NotificationChannel(channelId, "임시 알림 · $alerts",
            if (rule.sound || rule.vibration) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_LOW).apply {
            enableVibration(rule.vibration)
            setSound(Settings.System.DEFAULT_NOTIFICATION_URI.takeIf { rule.sound },
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        })
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, channelId).setSmallIcon(R.drawable.ic_focus)
            .setContentTitle(rule.title).setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
            .apply { if (rule.autoDismiss) setTimeoutAfter(60_000L) }
            .build()
        try {
            manager.cancel("temporary_reminder", 1)
            val tag = notificationTag(rule.id)
            manager.cancel(tag, 1)
            manager.notify(tag, 1, notification)
        }
        catch (_: SecurityException) { /* The system can revoke permission after the check. */ }
    }

    companion object {
        const val FIRE_ACTION = "com.adastra.focuswallpaper.temporary.FIRE"
        private fun notificationTag(id: String) = "temporary_reminder:$id"
    }
}

class TemporaryReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = TemporaryReminders(context)
        when (intent.action) {
            TemporaryReminders.FIRE_ACTION -> intent.data?.schemeSpecificPart?.toLongOrNull()?.let { reminders.fire(it) }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> reminders.sync(replace = true)
        }
    }
}
