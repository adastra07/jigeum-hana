package com.adastra.focuswallpaper.temporary

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import com.adastra.focuswallpaper.MainActivity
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
        val rule = ReminderDay(enabled = true, title = "일어나기", intervalMinutes = 20, sound = false)
        reminders.save(DayOfWeek.MONDAY, rule)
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
        val alert = notifications.activeNotifications.single().notification
        assertEquals("일어나기", alert.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(0, alert.flags and Notification.FLAG_ONGOING_EVENT)
        val channel = notifications.getNotificationChannel(alert.channelId)
        assertNull(channel.sound)
        assertTrue(channel.shouldVibrate())
        assertEquals(Instant.parse("2026-12-14T10:00:00Z").toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        notifications.cancelAll()
        reminders.fire(first.toEpochMilli(), late, utc)
        assertTrue(notifications.activeNotifications.isEmpty())
        reminders.setEnabled(false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertEquals(rule, TemporaryReminders(context).settings().day(DayOfWeek.MONDAY))
    }

    @Test fun temporaryMenuCollapsesSeparatelyAndSavesEachWeekdayIndependently() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        root.findViewWithTag<View>("nav:settings").performClick()
        val details = root.findViewWithTag<View>("temporary:content")
        assertEquals(View.GONE, details.visibility)
        root.findViewWithTag<View>("temporary:toggle").performClick()
        assertEquals(View.VISIBLE, details.visibility)
        assertEquals(View.GONE, root.findViewWithTag<View>("settings:other-content").visibility)
        root.findViewWithTag<Switch>("temporary:day:1:enabled").performClick()
        root.findViewWithTag<View>("temporary:day:1:edit").performClick()
        val edit = ShadowAlertDialog.getLatestAlertDialog()
        val form = edit.window!!.decorView
        form.findViewWithTag<EditText>("temporary:title").setText("월요일 정리")
        form.findViewWithTag<View>("temporary:start").performClick()
        val picker = ShadowAlertDialog.getLatestAlertDialog() as TimePickerDialog
        picker.updateTime(10, 15)
        picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        form.findViewWithTag<Spinner>("temporary:mode").setSelection(ReminderMode.CLOCK.ordinal)
        form.findViewWithTag<EditText>("temporary:clock-minute").setText("20")
        form.findViewWithTag<Switch>("temporary:sound").performClick()
        form.findViewWithTag<Switch>("temporary:vibration").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        edit.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val settings = TemporaryReminders(activity).settings()
        assertFalse(settings.enabled)
        assertEquals(ReminderDay(enabled = true, title = "월요일 정리", mode = ReminderMode.CLOCK,
            clockMinute = 20, start = 615, sound = false, vibration = false), settings.day(DayOfWeek.MONDAY))
        assertEquals(ReminderDay(), settings.day(DayOfWeek.TUESDAY))
        root.findViewWithTag<Switch>("temporary:enabled").performClick()
        assertTrue(TemporaryReminders(activity).settings().enabled)
        root.findViewWithTag<View>("temporary:toggle").performClick()
        assertEquals(View.GONE, details.visibility)
        controller.pause().stop().destroy()
    }
}
