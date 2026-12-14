package com.adastra.focuswallpaper.temporary

import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ReminderScheduleTest {
    private val monday = DayOfWeek.MONDAY
    private val utc = ZoneOffset.UTC
    private val interval = ReminderAlarm("water", setOf(monday), title = "물 마시기", start = 545, end = 621, intervalMinutes = 20)

    @Test fun intervalStartsAfterTheOpeningTimeAndClockModeUsesTheSameMinuteEveryHour() {
        val times = ReminderSchedule(true, listOf(interval))
        val clock = ReminderSchedule(true, listOf(interval.copy(mode = ReminderMode.CLOCK, clockMinute = 20)))
        val start = Instant.parse("2026-12-14T09:05:00Z")
        assertEquals(Instant.parse("2026-12-14T09:25:00Z"), times.nextAfter(start, utc))
        assertEquals(Instant.parse("2026-12-14T09:20:00Z"), clock.nextAfter(start, utc))
        assertEquals(Instant.parse("2026-12-14T10:20:00Z"), clock.nextAfter(Instant.parse("2026-12-14T09:20:00Z"), utc))
        assertEquals(Instant.parse("2026-12-21T09:25:00Z"), times.nextAfter(Instant.parse("2026-12-14T10:05:00Z"), utc))
        assertFalse(interval.copy(end = 565).isValid())
    }

    @Test fun switchingOffEitherLevelSkipsTheDayAndDelayedOldSlotsExpireAtTheClosingTime() {
        val tuesday = interval.copy(id = "tuesday", days = setOf(DayOfWeek.TUESDAY), mode = ReminderMode.CLOCK,
            clockMinute = 0, start = 600, end = 601, title = "화요일")
        val next = ReminderSchedule(true, listOf(interval, tuesday))
        val due = Instant.parse("2026-12-14T09:25:00Z")
        val late = Instant.parse("2026-12-14T10:02:00Z")
        assertEquals(listOf(interval), next.dueAlarms(due, late, utc))
        assertTrue(next.dueAlarms(due, Instant.parse("2026-12-14T10:21:00Z"), utc).isEmpty())
        assertNull(next.copy(enabled = false).nextAfter(due, utc))
        val weekdayOff = next.copy(alarms = listOf(interval.copy(enabled = false), tuesday))
        assertEquals(Instant.parse("2026-12-15T10:00:00Z"), weekdayOff.nextAfter(due, utc))
        assertTrue(weekdayOff.dueAlarms(due, late, utc).isEmpty())
    }

    @Test fun oneAlarmCanRepeatOnSeveralDaysAndOverlappingRulesBothFire() {
        val days = setOf(monday, DayOfWeek.WEDNESDAY)
        val clock = interval.copy(id = "clock", days = days, mode = ReminderMode.CLOCK, clockMinute = 25)
        val schedule = ReminderSchedule(true, listOf(interval, clock))
        val at = Instant.parse("2026-12-14T09:25:00Z")
        assertEquals(listOf(interval, clock), schedule.dueAlarms(at, at, utc))
        assertEquals(Instant.parse("2026-12-16T09:25:00Z"), schedule.nextAfter(Instant.parse("2026-12-14T10:25:00Z"), utc))
    }

    @Test fun clockSlotsUseLocalTimeAndAvoidNonexistentOrRepeatedTimesAtDaylightSavingChanges() {
        val zone = ZoneId.of("America/New_York")
        val clock = ReminderAlarm("dst", setOf(DayOfWeek.SUNDAY), mode = ReminderMode.CLOCK, start = 120, end = 180)
        val spring = ReminderSchedule(true, listOf(clock))
        assertEquals(Instant.parse("2026-03-15T06:30:00Z"), spring.nextAfter(Instant.parse("2026-03-08T06:59:00Z"), zone))
        val fall = spring.copy(alarms = listOf(clock.copy(start = 60, end = 120)))
        val first = Instant.parse("2026-11-01T05:30:00Z")
        assertEquals(first, fall.nextAfter(Instant.parse("2026-11-01T04:59:00Z"), zone))
        assertEquals(Instant.parse("2026-11-08T06:30:00Z"), fall.nextAfter(first, zone))
    }
}
