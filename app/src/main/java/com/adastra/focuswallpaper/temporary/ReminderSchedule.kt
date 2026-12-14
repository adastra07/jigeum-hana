package com.adastra.focuswallpaper.temporary

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal const val MINUTES_PER_DAY = 24 * 60

internal enum class ReminderMode(val label: String) {
    INTERVAL("시간 간격"),
    CLOCK("매시 지정 분")
}

internal data class ReminderAlarm(
    val id: String,
    val days: Set<DayOfWeek> = emptySet(),
    val enabled: Boolean = true,
    val title: String = "임시 알림",
    val mode: ReminderMode = ReminderMode.INTERVAL,
    val intervalMinutes: Int = 30,
    val clockMinute: Int = 30,
    val start: Int = 9 * 60,
    val end: Int = 18 * 60,
    val sound: Boolean = true,
    val vibration: Boolean = true,
    val autoDismiss: Boolean = false
) {
    private fun minutes(): Sequence<Int> = when (mode) {
        ReminderMode.INTERVAL -> generateSequence(start + intervalMinutes) { it + intervalMinutes }.takeWhile { it < end }
        ReminderMode.CLOCK -> (start until end).asSequence().filter { it % 60 == clockMinute }
    }

    fun slots(date: LocalDate, zone: ZoneId): Sequence<Instant> {
        if (!enabled || date.dayOfWeek !in days) return emptySequence()
        return minutes().mapNotNull { minute ->
            val local = date.atStartOfDay().plusMinutes(minute.toLong())
            zone.rules.getValidOffsets(local).firstOrNull()?.let(local::toInstant)
        }
    }

    fun isValid() = id.isNotBlank() && days.isNotEmpty() && title.isNotBlank() &&
        intervalMinutes in 1 until MINUTES_PER_DAY && clockMinute in 0..59 &&
        start in 0 until end && end <= MINUTES_PER_DAY && minutes().any()
}

internal data class ReminderSchedule(val enabled: Boolean, val alarms: List<ReminderAlarm>) {
    fun nextAfter(now: Instant, zone: ZoneId): Instant? {
        if (!enabled || alarms.none { it.enabled }) return null
        val today = now.atZone(zone).toLocalDate()
        // Scan two weeks so a daylight saving transition can skip a day's only slot.
        for (offset in 0L..14L) {
            val date = today.plusDays(offset)
            val next = alarms.mapNotNull { alarm -> alarm.slots(date, zone).firstOrNull { it > now } }.minOrNull()
            if (next != null) return next
        }
        return null
    }

    fun dueAlarms(scheduled: Instant, now: Instant, zone: ZoneId): List<ReminderAlarm> {
        if (!enabled || scheduled > now) return emptyList()
        val current = now.atZone(zone)
        val date = current.toLocalDate()
        if (scheduled.atZone(zone).toLocalDate() != date) return emptyList()
        val minute = current.hour * 60 + current.minute
        return alarms.filter { alarm ->
            minute in alarm.start until alarm.end && alarm.slots(date, zone).any { it in scheduled..now }
        }
    }
}
