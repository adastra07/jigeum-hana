package com.adastra.focuswallpaper.temporary

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import com.adastra.focuswallpaper.MainActivity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TemporaryRemindersTest {
    @Test fun eachDeliveryIsOneShotAndReplacesItselfWithOneFutureAlarm() {
        val context = RuntimeEnvironment.getApplication()
        val reminders = TemporaryReminders(context)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val notifications = context.getSystemService(NotificationManager::class.java)
        val days = setOf(DayOfWeek.MONDAY)
        val rule = ReminderAlarm("stretch", days, title = "일어나기", intervalMinutes = 20, sound = false, autoDismiss = true)
        val water = ReminderAlarm("water", days, title = "물 마시기", mode = ReminderMode.CLOCK, vibration = false)
        reminders.save(rule)
        reminders.save(water)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reminders.setEnabled(true)
        val utc = ZoneOffset.UTC
        reminders.sync(replace = true, now = Instant.parse("2026-12-14T09:05:00Z"), zone = utc)
        val scheduled = alarms.scheduledAlarms.single()
        val first = Instant.parse("2026-12-14T09:20:00Z")
        assertEquals(first.toEpochMilli(), scheduled.triggerAtMs)
        assertEquals(0L, scheduled.intervalMs)
        val late = Instant.parse("2026-12-14T09:45:00Z")
        reminders.fire(first.toEpochMilli(), late, utc)
        val byTitle = notifications.activeNotifications.map { it.notification }.associateBy {
            it.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        }
        assertEquals(setOf("일어나기", "물 마시기"), byTitle.keys)
        val alert = byTitle.getValue("일어나기")
        assertEquals(0, alert.flags and Notification.FLAG_ONGOING_EVENT)
        assertEquals(60_000L, alert.timeoutAfter)
        assertEquals(0L, byTitle.getValue("물 마시기").timeoutAfter)
        val channel = notifications.getNotificationChannel(alert.channelId)
        assertNull(channel.sound)
        assertTrue(channel.shouldVibrate())
        val otherChannel = notifications.getNotificationChannel(byTitle.getValue("물 마시기").channelId)
        assertNotNull(otherChannel.sound)
        assertFalse(otherChannel.shouldVibrate())
        assertEquals(Instant.parse("2026-12-14T10:00:00Z").toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        notifications.cancelAll()
        reminders.fire(first.toEpochMilli(), late, utc)
        assertTrue(notifications.activeNotifications.isEmpty())
        reminders.setEnabled(false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertEquals(listOf(rule, water), TemporaryReminders(context).settings().alarms)
    }

    @Test fun addButtonOpensEditorWithWeekdayCirclesAndSideBySideSoundControls() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        root.findViewWithTag<View>("nav:settings").performClick()
        val details = root.findViewWithTag<View>("temporary:content")
        assertEquals(View.GONE, details.visibility)
        root.findViewWithTag<View>("temporary:toggle").performClick()
        assertEquals(View.VISIBLE, details.visibility)
        assertEquals(View.GONE, root.findViewWithTag<View>("settings:other-content").visibility)
        root.findViewWithTag<View>("temporary:add").performClick()
        val edit = ShadowAlertDialog.getLatestAlertDialog()
        val form = edit.window!!.decorView
        val monday = form.findViewWithTag<ViewGroup>("temporary:weekday:1")
        val wednesday = form.findViewWithTag<View>("temporary:weekday:3")
        assertFalse(monday.isSelected)
        monday.performClick()
        wednesday.performClick()
        monday.performClick()
        assertFalse(monday.isSelected)
        monday.performClick()
        assertEquals(GradientDrawable.OVAL, (monday.getChildAt(0).background as GradientDrawable).shape)
        assertTrue(monday.isSelected)
        assertTrue(wednesday.isSelected)
        form.findViewWithTag<EditText>("temporary:title").setText("아침 정리")
        form.findViewWithTag<View>("temporary:start").performClick()
        val picker = ShadowAlertDialog.getLatestAlertDialog() as TimePickerDialog
        picker.updateTime(10, 15)
        picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        form.findViewWithTag<Spinner>("temporary:mode").setSelection(ReminderMode.CLOCK.ordinal)
        form.findViewWithTag<EditText>("temporary:clock-minute").setText("20")
        val sound = form.findViewWithTag<Switch>("temporary:sound")
        val vibration = form.findViewWithTag<Switch>("temporary:vibration")
        assertSame(sound.parent, vibration.parent)
        assertEquals(LinearLayout.HORIZONTAL, (sound.parent as LinearLayout).orientation)
        sound.performClick()
        vibration.performClick()
        val autoDismiss = form.findViewWithTag<Switch>("temporary:auto-dismiss")
        assertFalse(autoDismiss.isChecked)
        autoDismiss.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        edit.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val settings = TemporaryReminders(activity).settings()
        assertFalse(settings.enabled)
        val alarm = settings.alarms.single()
        assertEquals(ReminderAlarm(alarm.id, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            title = "아침 정리", mode = ReminderMode.CLOCK, clockMinute = 20, start = 615, sound = false, vibration = false,
            autoDismiss = true), alarm)
        root.findViewWithTag<View>("temporary:alarm:${alarm.id}:edit").performClick()
        val existing = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(existing.window!!.decorView.findViewWithTag<View>("temporary:weekday:3").isSelected)
        val savedTimeout = existing.window!!.decorView.findViewWithTag<Switch>("temporary:auto-dismiss")
        assertTrue(savedTimeout.isChecked)
        savedTimeout.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        existing.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        assertFalse(TemporaryReminders(activity).settings().alarms.single().autoDismiss)
        root.findViewWithTag<Switch>("temporary:alarm:${alarm.id}:enabled").performClick()
        assertFalse(TemporaryReminders(activity).settings().alarms.single().enabled)
        root.findViewWithTag<Switch>("temporary:enabled").performClick()
        assertTrue(TemporaryReminders(activity).settings().enabled)
        root.findViewWithTag<View>("temporary:toggle").performClick()
        assertEquals(View.GONE, details.visibility)
        controller.pause().stop().destroy()
    }

    @Test fun oldWeekdaySettingsMigrateOnceIncludingDisabledAlarms() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("temporary_reminders", Context.MODE_PRIVATE)
        val saved = JSONObject().put("title", "이전 알림").put("mode", "CLOCK").put("interval", 35)
            .put("clockMinute", 15).put("start", 540).put("end", 1080).put("sound", false).put("vibration", true)
        prefs.edit().putBoolean("enabled", true)
            .putString("day_1", saved.put("enabled", true).toString())
            .putString("day_3", saved.put("enabled", false).toString()).commit()
        val reminders = TemporaryReminders(context)
        val monday = ReminderAlarm("legacy-1", setOf(DayOfWeek.MONDAY), title = "이전 알림",
            mode = ReminderMode.CLOCK, intervalMinutes = 35, clockMinute = 15, sound = false)
        val wednesday = monday.copy(id = "legacy-3", days = setOf(DayOfWeek.WEDNESDAY), enabled = false)
        val migrated = ReminderSchedule(true, listOf(monday, wednesday))
        assertEquals(migrated, reminders.settings())
        assertEquals(migrated, TemporaryReminders(context).settings())
        assertFalse(prefs.contains("day_1"))
        reminders.remove(monday.id)
        assertEquals(listOf(wednesday), TemporaryReminders(context).settings().alarms)
    }
}
