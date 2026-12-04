package com.adastra.focuswallpaper

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

const val DEFAULT_CATEGORY = "default"
const val DEFAULT_CHECKLIST_PRESET = "default"
data class Task(
    val id: String = UUID.randomUUID().toString(), var text: String,
    var done: Boolean = false, var minutes: Int = 25,
    val categoryId: String = DEFAULT_CATEGORY, val deletedAt: Long = 0,
    val stopwatch: Boolean = false, val stopwatchMs: Long = 0, val completedAt: Long = 0,
    val isPinned: Boolean = false, val routine: TaskRoutine? = null, val routineResetOn: LocalDate? = null
) {
    val hasTimer: Boolean get() = !stopwatch && minutes > 0
    val hasClock: Boolean get() = stopwatch || hasTimer
    fun trash(now: Long) = copy(deletedAt = now.coerceAtLeast(1))
    fun restore() = copy(deletedAt = 0)
}
data class TaskCategory(val id: String = UUID.randomUUID().toString(), val name: String, val template: String = "",
                        val presetId: String = DEFAULT_CHECKLIST_PRESET)

data class ChecklistPreset(val id: String, val title: String, val defaultCategoryId: String,
                           val lastCategoryId: String = defaultCategoryId, val deletedAt: Long = 0) {
    fun defaultAfterRemoving(categoryId: String, categories: List<TaskCategory>): TaskCategory? {
        val remaining = categories.filter { it.presetId == id && it.id != categoryId }
        return remaining.firstOrNull { it.id == defaultCategoryId } ?: remaining.firstOrNull()
    }

    companion object { val DEFAULT = ChecklistPreset(DEFAULT_CHECKLIST_PRESET, "체크리스트", DEFAULT_CATEGORY) }
}

internal fun encodeChecklistPresets(presets: List<ChecklistPreset>): String = JSONArray().apply {
    presets.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("defaultCategoryId", it.defaultCategoryId)
        .put("lastCategoryId", it.lastCategoryId).put("deletedAt", it.deletedAt)) }
}.toString()

internal fun encodeTaskCategories(categories: List<TaskCategory>): String = JSONArray().apply {
    categories.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("template", it.template).put("presetId", it.presetId)) }
}.toString()

// New fields are optional when reading the original APK's JSON.
object TaskCodec {
    fun decode(json: String): MutableList<Task> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { index ->
            val o = array.optJSONObject(index) ?: return@mapNotNull null
            val id = o.optString("id")
            val routine = o.optJSONObject("routine")?.let { value ->
                runCatching {
                    TaskRoutine.decode(value.getString("period"), value.getInt("value"), value.getString("startsOn"),
                        value.optBoolean("skipShortMonths"))
                }.getOrNull()
            }
            val done = o.optBoolean("done")
            val resetOn = if (done && routine != null) runCatching { LocalDate.parse(o.optString("routineResetOn")) }.getOrNull() else null
            if (id.isEmpty()) null else Task(id, o.optString("text"), done,
                o.optInt("minutes", 25).coerceIn(0, 180), o.optString("categoryId", DEFAULT_CATEGORY), o.optLong("deletedAt", 0),
                o.optBoolean("stopwatch", false), o.optLong("stopwatchMs", 0).coerceAtLeast(0), o.optLong("completedAt", 0).coerceAtLeast(0),
                isPinned = o.optBoolean("isPinned"), routine = routine, routineResetOn = resetOn)
        }.toMutableList()
    }
    fun encode(tasks: List<Task>): String = JSONArray().apply {
        tasks.forEach { task ->
            put(JSONObject().put("id", task.id).put("text", task.text).put("done", task.done)
                .put("minutes", task.minutes).put("categoryId", task.categoryId).put("deletedAt", task.deletedAt)
                .put("stopwatch", task.stopwatch).put("stopwatchMs", task.stopwatchMs).put("completedAt", task.completedAt)
                .put("isPinned", task.isPinned).apply {
                    task.routine?.let { routine ->
                        put("routine", JSONObject().put("period", routine.period.key).put("value", routine.value)
                            .put("startsOn", routine.startsOn.toString()).put("skipShortMonths", routine.skipShortMonths))
                    }
                    task.routineResetOn?.let { put("routineResetOn", it.toString()) }
                })
        }
    }.toString()
}
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("focus", Context.MODE_PRIVATE)
    var selected: String
        get() = prefs.getString("selected", "").orEmpty()
        set(value) { prefs.edit().putString("selected", value).commit() }
    var category: String
        get() = prefs.getString("category", DEFAULT_CATEGORY).orEmpty()
        set(value) { prefs.edit().putString("category", value).commit() }
    var timer: TimerState
        get() = TimerState(prefs.getString("status", "idle").orEmpty(), prefs.getLong("end", 0),
            prefs.getLong("remaining", 0), prefs.getString("title", "").orEmpty(), prefs.getString("timerTaskId", "").orEmpty(),
            prefs.getString("timerMode", "timer").orEmpty(), prefs.getLong("stopwatchElapsed", 0),
            prefs.getLong("stopwatchStarted", 0), prefs.getLong("stopwatchRealtime", -1), prefs.getInt("stopwatchBoot", -1))
        set(value) { timerEditor(value).commit() }
    private fun timerEditor(value: TimerState): SharedPreferences.Editor = prefs.edit()
        .putString("status", value.status).putLong("end", value.endAt).putLong("remaining", value.pausedMs)
        .putString("title", value.title).putString("timerTaskId", value.taskId).putString("timerMode", value.mode)
        .putLong("stopwatchElapsed", value.elapsedMs).putLong("stopwatchStarted", value.startedAt)
        .putLong("stopwatchRealtime", value.startedRealtime).putInt("stopwatchBoot", value.bootCount)
    fun saveTimerAndTasks(value: TimerState, tasks: List<Task>) {
        timerEditor(value).putString("tasks", TaskCodec.encode(tasks)).commit()
    }
    var defaultFocusMode: String
        get() = prefs.getString("defaultFocusMode", FocusDefaults.LAST)?.takeIf { it in FocusDefaults.modes } ?: FocusDefaults.LAST
        set(value) { require(value in FocusDefaults.modes); prefs.edit().putString("defaultFocusMode", value).commit() }
    var fontStep: Int
        get() = prefs.getInt("fontStep", AppearancePreferences.DEFAULT_FONT_STEP).coerceIn(AppearancePreferences.fontSizes.indices)
        set(value) { require(value in AppearancePreferences.fontSizes.indices); prefs.edit().putInt("fontStep", value).commit() }
    var lastStopwatch: Boolean
        get() = prefs.getBoolean("lastStopwatch", false)
        set(value) { prefs.edit().putBoolean("lastStopwatch", value).commit() }
    var lastMinutes: Int
        get() = prefs.getInt("lastMinutes", presets[1]).coerceIn(0, 180)
        set(value) { require(value in 0..180); prefs.edit().putInt("lastMinutes", value).commit() }
    var checklistStartMode: String
        get() = prefs.getString("checklistStartMode", StartupSelection.LAST)?.takeIf { it in StartupSelection.modes } ?: StartupSelection.LAST
        set(value) { require(value in StartupSelection.modes); prefs.edit().putString("checklistStartMode", value).commit() }
    var calendarStartMode: String
        get() = prefs.getString("calendarStartMode", StartupSelection.FIRST)?.takeIf { it in StartupSelection.modes } ?: StartupSelection.FIRST
        set(value) { require(value in StartupSelection.modes); prefs.edit().putString("calendarStartMode", value).commit() }
    var lastCalendarCategory: String
        get() = prefs.getString("lastCalendarCategory", "").orEmpty()
        set(value) { if (lastCalendarCategory != value) prefs.edit().putString("lastCalendarCategory", value).commit() }
    var completedTasksLast: Boolean
        get() = prefs.getBoolean("completedTasksLast", true)
        set(value) { prefs.edit().putBoolean("completedTasksLast", value).commit() }
    var hideCalendarUncategorized: Boolean
        get() = prefs.getBoolean("hideCalendarUncategorized", false)
        set(value) { prefs.edit().putBoolean("hideCalendarUncategorized", value).commit() }
    var showCalendarInNotes: Boolean
        get() = prefs.getBoolean("showCalendarInNotes", false)
        set(value) { prefs.edit().putBoolean("showCalendarInNotes", value).apply() }
    var notesStartView: String
        get() = if (prefs.getString("notesStartView", "recent") == "folders") "folders" else "recent"
        set(value) {
            require(value == "recent" || value == "folders")
            prefs.edit().putString("notesStartView", value).apply()
        }
    var wallpaperEnabled: Boolean
        get() = prefs.getBoolean("wallpaperEnabled", true)
        set(value) { prefs.edit().putBoolean("wallpaperEnabled", value).commit() }
    var wallpaperColor: Int
        get() = prefs.getInt("wallpaperColor", WallpaperPalette.colors.first().second)
        set(value) { prefs.edit().putInt("wallpaperColor", value).commit() }
    // -1 denotes a pre-tracking installation; 0 is cleared, 1 is app-applied focus text.
    var focusWallpaperState: Int
        get() = prefs.getInt("focusWallpaperState", -1)
        set(value) { prefs.edit().putInt("focusWallpaperState", value).commit() }
    var appliedWallpaperColor: Int
        get() = prefs.getInt("appliedWallpaperColor", wallpaperColor)
        set(value) { prefs.edit().putInt("appliedWallpaperColor", value).commit() }
    var presets: List<Int>
        get() = runCatching {
            val a = JSONArray(prefs.getString("presets", "[5,25,60]"))
            require(a.length() == 3)
            (0..2).map { a.getInt(it).also { n -> require(n in 0..180) } }
        }.getOrDefault(listOf(5, 25, 60))
        set(value) {
            require(value.size == 3 && value.all { it in 0..180 })
            prefs.edit().putString("presets", JSONArray(value).toString()).commit()
        }
    fun categories(): List<TaskCategory> = runCatching {
        val array = JSONArray(prefs.getString("categories", "[]"))
        val result = (0 until array.length()).mapNotNull {
            val o = array.optJSONObject(it) ?: return@mapNotNull null
            val id = o.optString("id"); val name = o.optString("name")
            if (id.isBlank() || name.isBlank()) null else TaskCategory(id, name, o.optString("template"),
                o.optString("presetId", DEFAULT_CHECKLIST_PRESET))
        }.distinctBy { it.id }
        if (result.isNotEmpty() && (prefs.contains("checklistPresets") || result.any { it.id == DEFAULT_CATEGORY })) result
        else listOf(TaskCategory(DEFAULT_CATEGORY, "할 일")) + result
    }.getOrDefault(listOf(TaskCategory(DEFAULT_CATEGORY, "할 일")))

    fun checklistPresets(categories: List<TaskCategory> = categories(), includeTrash: Boolean = false): List<ChecklistPreset> {
        val saved = runCatching {
            val values = JSONArray(prefs.getString("checklistPresets", "[]"))
            (0 until values.length()).mapNotNull { index ->
                val value = values.optJSONObject(index) ?: return@mapNotNull null
                val id = value.optString("id")
                val title = value.optString("title")
                val defaultId = value.optString("defaultCategoryId")
                if (id.isBlank() || title.isBlank() || categories.none { it.id == defaultId && it.presetId == id }) null
                else ChecklistPreset(id, title, defaultId, value.optString("lastCategoryId", defaultId), value.optLong("deletedAt").coerceAtLeast(0))
            }.distinctBy { it.id }
        }.getOrDefault(emptyList())
        val all = saved.ifEmpty { listOf(ChecklistPreset.DEFAULT) }
        val selected = category
        return all.filter { includeTrash || it.deletedAt == 0L }.map { preset ->
            val lists = categories.filter { it.presetId == preset.id }
            val last = when {
                preset.deletedAt == 0L && lists.any { it.id == selected } -> selected
                lists.any { it.id == preset.lastCategoryId } -> preset.lastCategoryId
                else -> preset.defaultCategoryId
            }
            preset.copy(lastCategoryId = last)
        }
    }

    fun activeChecklistPreset(): ChecklistPreset {
        val categories = categories()
        val selected = categories.firstOrNull { it.id == category }?.presetId ?: DEFAULT_CHECKLIST_PRESET
        val presets = checklistPresets(categories)
        return presets.firstOrNull { it.id == selected } ?: presets.firstOrNull() ?: ChecklistPreset.DEFAULT
    }

    fun checklistCategories(): List<TaskCategory> = categories().filter { it.presetId == activeChecklistPreset().id }

    fun selectChecklistPreset(id: String): Boolean {
        val presets = checklistPresets(includeTrash = true)
        val target = presets.firstOrNull { it.id == id && it.deletedAt == 0L } ?: return false
        return prefs.edit().putString("checklistPresets", encodeChecklistPresets(presets))
            .putString("category", target.lastCategoryId).commit()
    }

    fun addChecklistPreset(title: String): Boolean {
        val all = categories()
        val presets = checklistPresets(all, includeTrash = true)
        val id = UUID.randomUUID().toString()
        val default = TaskCategory(name = "할 일", presetId = id)
        return prefs.edit().putString("checklistPresets", encodeChecklistPresets(presets + ChecklistPreset(id, title, default.id)))
            .putString("categories", encodeTaskCategories(all + default)).putString("category", default.id).commit()
    }

    fun renameChecklistPreset(id: String, title: String): Boolean {
        val presets = checklistPresets(includeTrash = true)
        if (presets.none { it.id == id && it.deletedAt == 0L }) return false
        return prefs.edit().putString("checklistPresets", encodeChecklistPresets(presets.map {
            if (it.id == id) it.copy(title = title) else it
        })).commit()
    }

    fun saveCategories(categories: List<TaskCategory>) {
        require(checklistPresets(includeTrash = true).all { preset -> categories.any { it.id == preset.defaultCategoryId && it.presetId == preset.id } })
        prefs.edit().putString("categories", encodeTaskCategories(categories)).commit()
    }
    fun removeCategory(id: String): Boolean {
        val all = categories()
        val removed = all.firstOrNull { it.id == id } ?: return false
        val presets = checklistPresets(all, includeTrash = true)
        val preset = presets.firstOrNull { it.id == removed.presetId && it.deletedAt == 0L } ?: return false
        val existing = preset.defaultAfterRemoving(id, all)
        val destination = existing ?: TaskCategory(name = "할 일", presetId = preset.id)
        val defaultId = destination.id
        val tasks = tasks().map { if (it.categoryId == id) it.copy(categoryId = defaultId) else it }
        val categories = if (existing == null) all.map { if (it.id == id) destination else it }
            else all.filterNot { it.id == id }
        val updated = preset.copy(defaultCategoryId = defaultId,
            lastCategoryId = if (preset.lastCategoryId == id) defaultId else preset.lastCategoryId)
        // Change task assignments and tabs in one transaction, including trash items.
        val edit = prefs.edit().putString("tasks", TaskCodec.encode(tasks)).putString("categories", encodeTaskCategories(categories))
            .putString("checklistPresets", encodeChecklistPresets(presets.map { if (it.id == preset.id) updated else it }))
        if (category == id) edit.putString("category", defaultId)
        return edit.commit()
    }

    fun moveChecklistCategory(id: String, destinationId: String): TaskCategory? {
        val lists = categories()
        val list = lists.firstOrNull { it.id == id } ?: return null
        if (list.presetId == destinationId) return null
        val presets = checklistPresets(lists, includeTrash = true)
        val source = presets.firstOrNull { it.id == list.presetId && it.deletedAt == 0L } ?: return null
        if (presets.none { it.id == destinationId && it.deletedAt == 0L }) return null
        val remaining = lists.filter { it.id != id }
        val moved = list.copy(presetId = destinationId, name = availableListName(list.name, remaining, destinationId))
        val replacement = if (source.defaultCategoryId == id) TaskCategory(
            name = availableListName("할 일", remaining, source.id), presetId = source.id
        ) else null
        val defaultId = replacement?.id ?: source.defaultCategoryId
        val updatedSource = source.copy(defaultCategoryId = defaultId,
            lastCategoryId = if (source.lastCategoryId == id) defaultId else source.lastCategoryId)
        val updatedLists = (if (replacement == null) remaining else lists.map { if (it.id == id) replacement else it }) + moved
        val edit = prefs.edit().putString("categories", encodeTaskCategories(updatedLists))
            .putString("checklistPresets", encodeChecklistPresets(presets.map { if (it.id == source.id) updatedSource else it }))
        if (category == id) edit.putString("category", defaultId)
        return moved.takeIf { edit.commit() }
    }

    private fun availableListName(name: String, lists: List<TaskCategory>, presetId: String): String {
        val occupied = lists.filter { it.presetId == presetId }.mapTo(HashSet()) { it.name }
        if (name !in occupied) return name
        var number = 2
        while (true) {
            val suffix = " (${number++})"
            val stem = name.take(24 - suffix.length).dropLastWhile { it.isHighSurrogate() }.trimEnd()
            val candidate = stem + suffix
            if (candidate !in occupied) return candidate
        }
    }

    fun trashChecklistPreset(id: String, now: Long): Boolean {
        val presets = checklistPresets(includeTrash = true)
        val active = presets.filter { it.deletedAt == 0L }
        val index = active.indexOfFirst { it.id == id }
        if (active.size < 2 || index < 0) return false
        val edit = prefs.edit().putString("checklistPresets", encodeChecklistPresets(presets.map {
            if (it.id == id) it.copy(deletedAt = now.coerceAtLeast(1)) else it
        }))
        if (activeChecklistPreset().id == id) edit.putString("category", active[(index + 1) % active.size].lastCategoryId)
        return edit.commit()
    }

    fun restoreChecklistPreset(id: String): Boolean {
        val presets = checklistPresets(includeTrash = true)
        if (presets.none { it.id == id && it.deletedAt > 0 }) return false
        return prefs.edit().putString("checklistPresets", encodeChecklistPresets(presets.map {
            if (it.id == id) it.copy(deletedAt = 0) else it
        })).commit()
    }

    fun permanentlyDeleteChecklistPreset(id: String): Boolean {
        val presets = checklistPresets(includeTrash = true)
        if (presets.none { it.id == id && it.deletedAt > 0 }) return false
        return purgeTaskTrash(presets, setOf(id), emptyAll = false)
    }

    fun emptyTaskTrash(): Boolean {
        val presets = checklistPresets(includeTrash = true)
        val removed = presets.filter { it.deletedAt > 0 }.mapTo(HashSet()) { it.id }
        return purgeTaskTrash(presets, removed, emptyAll = true)
    }

    private fun purgeTaskTrash(presets: List<ChecklistPreset>, removed: Set<String>, emptyAll: Boolean): Boolean {
        val lists = categories()
        val removedLists = lists.filter { it.presetId in removed }.mapTo(HashSet()) { it.id }
        val remainingTasks = tasks().filterNot { it.categoryId in removedLists || (emptyAll && it.deletedAt > 0) }
        return prefs.edit().putString("tasks", TaskCodec.encode(remainingTasks))
            .putString("categories", encodeTaskCategories(lists.filterNot { it.id in removedLists }))
            .putString("checklistPresets", encodeChecklistPresets(presets.filterNot { it.id in removed })).commit()
    }
    fun tasks(): MutableList<Task> = try { TaskCodec.decode(prefs.getString("tasks", "[]").orEmpty()) }
        catch (_: org.json.JSONException) { mutableListOf() }
    fun saveTasks(tasks: List<Task>) { prefs.edit().putString("tasks", TaskCodec.encode(tasks)).commit() }
}
