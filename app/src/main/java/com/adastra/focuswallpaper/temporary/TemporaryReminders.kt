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
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

internal class TemporaryReminders(private val context: Context) {
    private val prefs = context.getSharedPreferences("temporary_reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun settings(): ReminderSchedule = ReminderSchedule(prefs.getBoolean("enabled", false),
        DayOfWeek.values().associateWith { day ->
            val saved = prefs.getString("day_${day.value}", null)
            if (saved == null) ReminderDay() else runCatching {
                val json = JSONObject(saved)
                ReminderDay(json.getBoolean("enabled"), json.getString("title"), ReminderMode.valueOf(json.getString("mode")),
                    json.getInt("interval"), json.getInt("clockMinute"), json.getInt("start"), json.getInt("end"),
                    json.getBoolean("sound"), json.getBoolean("vibration")).takeIf(ReminderDay::isValid) ?: ReminderDay()
            }.getOrDefault(ReminderDay())
        })

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("enabled", enabled).apply()
        sync()
    }

    fun save(day: DayOfWeek, rule: ReminderDay) {
        require(rule.isValid())
        val json = JSONObject().put("enabled", rule.enabled).put("title", rule.title).put("mode", rule.mode.name)
            .put("interval", rule.intervalMinutes).put("clockMinute", rule.clockMinute).put("start", rule.start)
            .put("end", rule.end).put("sound", rule.sound).put("vibration", rule.vibration)
        prefs.edit().putString("day_${day.value}", json.toString()).apply()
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
        val previousDue = previous > 0 && allowed && settings.dueRule(Instant.ofEpochMilli(previous), now, zone) != null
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
        val rule = settings().dueRule(Instant.ofEpochMilli(at), now, zone)
        // Rearm from the actual delivery time. Duplicate or delayed broadcasts cannot replay skipped slots.
        sync(replace = true, now = now, zone = zone)
        if (rule != null && TimerEngine.notificationsAllowed(context)) show(rule)
    }

    private fun alarmIntent(at: Long, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        context, 0, Intent(context, TemporaryReminderReceiver::class.java).setAction(FIRE_ACTION)
            .setData(Uri.fromParts("jigeum-temporary-reminder", at.toString(), null)),
        flag or PendingIntent.FLAG_IMMUTABLE
    )

    private fun show(rule: ReminderDay) {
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
            .setContentTitle(rule.title).setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).build()
        try {
            manager.cancel("temporary_reminder", 1)
            manager.notify("temporary_reminder", 1, notification)
        }
        catch (_: SecurityException) { /* The system can revoke permission after the check. */ }
    }

    companion object {
        const val FIRE_ACTION = "com.adastra.focuswallpaper.temporary.FIRE"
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
