package com.adastra.focuswallpaper

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class TaskRoutineTest {
    private val start = LocalDate.of(2026, 12, 3)

    @Test fun intervalUsesSettingDateRatherThanCompletionDate() {
        val schedule = TaskRoutine(RoutinePeriod.INTERVAL, 3, start)
        val task = Task("routine", "할 일", routine = schedule, isPinned = true, stopwatch = true, stopwatchMs = 123)
        val done = TaskOrder.setCompleted(listOf(task), task.id, true, 1, start.plusDays(1)).single()
        assertEquals(start.plusDays(3), done.routineResetOn)
        assertEquals(start.plusDays(6), schedule.nextAfter(start.plusDays(3)))
        assertEquals(done, done.resetRoutineIfDue(start.plusDays(2)))
        assertEquals(task, done.resetRoutineIfDue(start.plusDays(8)))
        val deleted = done.trash(4)
        assertEquals(deleted, deleted.resetRoutineIfDue(start.plusDays(8)))
        assertEquals(task, deleted.restore().resetRoutineIfDue(start.plusDays(8)))
    }

    @Test fun monthlyCanUseLastDayOrSkipShortMonthsIncludingLeapYears() {
        val date = LocalDate.of(2028, 1, 31)
        val monthEnd = TaskRoutine(RoutinePeriod.MONTHLY, 31, date)
        assertEquals(LocalDate.of(2028, 2, 29), monthEnd.nextAfter(date))
        assertEquals(LocalDate.of(2028, 3, 31), monthEnd.copy(skipShortMonths = true).nextAfter(date))
        assertEquals(LocalDate.of(2028, 3, 31), monthEnd.nextAfter(LocalDate.of(2028, 2, 29)))
    }

    @Test fun weeklyUsesTheNextSelectedWeekdayAndSurvivesCodecAndDrag() {
        val weekly = TaskRoutine(RoutinePeriod.WEEKLY, (1 shl 0) or (1 shl 3), start)
        val done = TaskOrder.setCompleted(listOf(Task("a", "A", routine = weekly)), "a", true, 50, start).single()
        assertEquals(LocalDate.of(2026, 12, 7), done.routineResetOn)
        val other = Task("b", "B", done = true, completedAt = 100)
        val reordered = TaskOrder.reorder(listOf(done, other), DEFAULT_CATEGORY, listOf("b", "a"), true)
        val restored = TaskCodec.decode(TaskCodec.encode(reordered)).first { it.id == done.id }
        assertEquals(done.routine, restored.routine)
        assertEquals(done.routineResetOn, restored.routineResetOn)
        assertFalse(restored.resetRoutineIfDue(LocalDate.of(2026, 12, 7)).done)
    }
}
