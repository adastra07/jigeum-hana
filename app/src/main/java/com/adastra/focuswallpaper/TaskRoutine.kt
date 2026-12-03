package com.adastra.focuswallpaper

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

enum class RoutinePeriod(val key: String) { INTERVAL("interval"), MONTHLY("monthly"), WEEKLY("weekly") }

data class TaskRoutine(
    val period: RoutinePeriod,
    val value: Int,
    val startsOn: LocalDate,
    val skipShortMonths: Boolean = false
) {
    init {
        require(startsOn.year in 1..9999)
        require(!skipShortMonths || period == RoutinePeriod.MONTHLY)
        require(when (period) {
            RoutinePeriod.INTERVAL -> value in 1..MAX_INTERVAL
            RoutinePeriod.MONTHLY -> value in 1..31
            RoutinePeriod.WEEKLY -> value in 1..127
        })
    }

    fun nextAfter(date: LocalDate): LocalDate = when (period) {
        RoutinePeriod.INTERVAL -> {
            val elapsed = ChronoUnit.DAYS.between(startsOn, date).coerceAtLeast(0)
            startsOn.plusDays((elapsed / value + 1) * value)
        }
        RoutinePeriod.MONTHLY -> nextMonthlyAfter(date)
        RoutinePeriod.WEEKLY -> (1L..7L).asSequence().map(date::plusDays)
            .first { value and dayBit(it) != 0 }
    }

    private fun nextMonthlyAfter(date: LocalDate): LocalDate {
        var month = YearMonth.from(date)
        while (true) {
            if (!skipShortMonths || value <= month.lengthOfMonth()) {
                val due = month.atDay(minOf(value, month.lengthOfMonth()))
                if (due.isAfter(date)) return due
            }
            month = month.plusMonths(1)
        }
    }

    companion object {
        const val MAX_INTERVAL = 9999

        fun decode(period: String, value: Int, startsOn: String, skipShortMonths: Boolean): TaskRoutine =
            TaskRoutine(RoutinePeriod.entries.first { it.key == period }, value, LocalDate.parse(startsOn), skipShortMonths)

        private fun dayBit(date: LocalDate) = 1 shl (date.dayOfWeek.value - 1)
    }
}

fun Task.resetRoutineIfDue(today: LocalDate): Task =
    if (deletedAt == 0L && done && routine != null && routineResetOn?.let { !it.isAfter(today) } == true)
        copy(done = false, completedAt = 0, routineResetOn = null)
    else this
