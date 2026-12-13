package com.adastra.focuswallpaper.temporary

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

internal const val MINUTES_PER_DAY = 24 * 60

internal enum class ReminderMode(val label: String) {
    INTERVAL("시간 간격"),
    CLOCK("매시 지정 분")
}

internal data class ReminderDay(
    val enabled: Boolean = false,
    val title: String = "임시 알림",
    val mode: ReminderMode = ReminderMode.INTERVAL,
    val intervalMinutes: Int = 30,
    val clockMinute: Int = 30,
    val start: Int = 9 * 60,
    val end: Int = 18 * 60,
    val sound: Boolean = true,
    val vibration: Boolean = true
) {
    fun slots(): Sequence<Int> = when (mode) {
        ReminderMode.INTERVAL -> generateSequence(start + intervalMinutes) { it + intervalMinutes }.takeWhile { it < end }
        ReminderMode.CLOCK -> (start until end).asSequence().filter { it % 60 == clockMinute }
    }

    fun isValid() = title.isNotBlank() && intervalMinutes in 1 until MINUTES_PER_DAY && clockMinute in 0..59 &&
        start in 0 until end && end <= MINUTES_PER_DAY && slots().any()
}

internal data class ReminderSchedule(val enabled: Boolean, val days: Map<DayOfWeek, ReminderDay>) {
    fun day(day: DayOfWeek): ReminderDay = days[day] ?: ReminderDay()

    fun nextAfter(now: Instant, zone: ZoneId): Instant? {
        if (!enabled) return null
        val today = now.atZone(zone).toLocalDate()
        // Scan two weeks so a daylight saving transition can skip a day's only slot.
        for (offset in 0L..14L) {
            val date = today.plusDays(offset)
            val rule = day(date.dayOfWeek)
            if (!rule.enabled) continue
            for (minute in rule.slots()) {
                val local = date.atStartOfDay().plusMinutes(minute.toLong())
                val offsetAtTime = zone.rules.getValidOffsets(local).firstOrNull() ?: continue
                val instant = local.toInstant(offsetAtTime)
                if (instant > now) return instant
            }
        }
        return null
    }

    fun dueRule(scheduled: Instant, now: Instant, zone: ZoneId): ReminderDay? {
        if (!enabled || scheduled > now) return null
        val due = scheduled.atZone(zone)
        val current = now.atZone(zone)
        if (due.toLocalDate() != current.toLocalDate()) return null
        val rule = day(due.dayOfWeek)
        val minute = current.hour * 60 + current.minute
        val scheduledMinute = due.hour * 60 + due.minute
        return rule.takeIf { it.enabled && minute in it.start until it.end && scheduledMinute in it.slots() }
    }
}
