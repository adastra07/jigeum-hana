package com.adastra.focuswallpaper

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object TaskOrder {
    internal enum class Group(val byCompletion: Boolean = false) {
        PINNED, PINNED_COMPLETED(true), ORDINARY, COMPLETED(true)
    }

    internal fun group(task: Task, completedLast: Boolean): Group = when {
        task.isPinned && task.done -> Group.PINNED_COMPLETED
        task.isPinned -> Group.PINNED
        task.done && completedLast -> Group.COMPLETED
        else -> Group.ORDINARY
    }

    /** Keep the saved order as the return position; completion only changes the projection. */
    fun visible(tasks: List<Task>, categoryId: String, completedLast: Boolean): List<Task> {
        val active = tasks.filter { it.categoryId == categoryId && it.deletedAt == 0L }
        return active.groupBy { group(it, completedLast) }.toSortedMap().flatMap { (group, tasks) ->
            if (group.byCompletion) tasks.sortedBy { it.completedAt } else tasks
        }
    }
    fun setCompleted(tasks: List<Task>, taskId: String, completed: Boolean, now: Long,
                     today: LocalDate = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()): List<Task> {
        val latest = tasks.maxOfOrNull { it.completedAt } ?: 0L
        val stamp = maxOf(now, if (latest < Long.MAX_VALUE) latest + 1 else latest, 1L)
        return tasks.map { if (it.id == taskId && it.deletedAt == 0L && it.done != completed)
            it.copy(done = completed, completedAt = if (completed) stamp else 0,
                routineResetOn = if (completed) it.routine?.nextAfter(today) else null) else it }
    }
    // Replace only this category's active slots, using current objects so live records survive.
    fun reorder(tasks: List<Task>, categoryId: String, ids: List<String>, completedLast: Boolean = false): List<Task> {
        val visible = tasks.filter { it.categoryId == categoryId && it.deletedAt == 0L }
        if (ids.size != visible.size || ids.toSet().size != ids.size || ids.toSet() != visible.map { it.id }.toSet()) return tasks
        val byId = visible.associateBy { it.id }
        val byGroup = ids.map { byId.getValue(it) }.groupBy { group(it, completedLast) }
        val previous = visible(tasks, categoryId, completedLast).groupBy { group(it, completedLast) }
        val positions = byGroup.filter { (group, ordered) -> group.byCompletion && ordered != previous[group] }.values.flatMap { ordered ->
            ordered.mapIndexed { index, task -> task.id to index.toLong() + 1 }
        }.toMap()
        val iterators = byGroup.mapValues { it.value.iterator() }
        // Each group uses its original slots so unpinning and unchecking retain their return positions.
        return tasks.map { task ->
            when {
                task.categoryId != categoryId || task.deletedAt != 0L -> task
                group(task, completedLast).byCompletion -> positions[task.id]?.let { task.copy(completedAt = it) } ?: task
                else -> iterators.getValue(group(task, completedLast)).next()
            }
        }
    }
}
