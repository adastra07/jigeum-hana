package com.adastra.focuswallpaper

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import java.io.File

data class BackupNotes(val folders: List<NoteFolder>, val memos: List<Note>) {
    internal fun foldersParentFirst(): List<NoteFolder> {
        require(folders.map { it.id }.toSet().size == folders.size) { "Duplicate folder ID" }
        val children = folders.groupBy { it.parentId }
        val ordered = buildList<NoteFolder> {
            addAll(children[null].orEmpty())
            var index = 0
            while (index < size) {
                addAll(children[get(index).id].orEmpty())
                index++
            }
        }
        require(ordered.size == folders.size) { "Missing parent or folder cycle" }
        return ordered
    }
}

/** Immutable point-in-time values, independent from the live preferences/database afterwards. */
data class BackupSnapshot(
    val createdAt: Long, val appVersion: String,
    val taskCategories: List<TaskCategory>, val tasks: List<Task>,
    val calendarCategories: List<NoteCategory>, val entries: List<Note>,
    val settings: Map<String, Any>, val presets: List<Int>, val focus: Map<String, Any?>,
    /** Format 1 omits this collection. Formats 2 and 3 can contain an empty collection. */
    val notes: BackupNotes? = null,
    val checklistPresets: List<ChecklistPreset> = listOf(ChecklistPreset.DEFAULT)
) {
    companion object {
        fun capture(context: Context): BackupSnapshot {
            val store = Store(context)
            val now = System.currentTimeMillis()
            val timer = store.timer
            val elapsed = timer.elapsed(now, SystemClock.elapsedRealtime(), Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1))
            val rawTasks = context.getSharedPreferences("focus", Context.MODE_PRIVATE).getString("tasks", "[]").orEmpty()
            val tasks = TaskCodec.decode(rawTasks)
            require(tasks.size == JSONArray(rawTasks).length()) { "Invalid task records" }
            val frozenTasks = tasks.map {
                if (timer.isStopwatch && timer.taskId == it.id && timer.status in listOf("running", "paused")) it.copy(stopwatchMs = elapsed) else it.copy()
            }
            val rawCategories = JSONArray(context.getSharedPreferences("focus", Context.MODE_PRIVATE).getString("categories", "[]"))
            val categoryIds = (0 until rawCategories.length()).map { index ->
                val value = rawCategories.getJSONObject(index)
                require(value.getString("name").isNotBlank())
                value.getString("id").also { require(it.isNotBlank()) }
            }
            require(categoryIds.distinct().size == categoryIds.size) { "Duplicate category IDs" }
            val categories = store.categories()
            val checklistPresets = store.checklistPresets(categories, includeTrash = true)
            val activePresets = checklistPresets.filter { it.deletedAt == 0L }
            val activeIds = activePresets.mapTo(HashSet()) { it.id }
            val selectedCategory = categories.firstOrNull { it.id == store.category && it.presetId in activeIds }?.id
                ?: activePresets.first().lastCategoryId
            val repo = NoteRepository(context)
            val calendarCategories: List<NoteCategory>
            val entries: List<Note>
            val notes: BackupNotes
            try {
                val db = repo.readableDatabase
                db.beginTransactionNonExclusive()
                try {
                    calendarCategories = repo.categories()
                    entries = repo.notes(includeTrash = true)
                    notes = BackupNotes(repo.folders(includeTrash = true), repo.ordinaryNotes(includeTrash = true))
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            } finally { repo.close() }
            val ids = tasks.map { it.id }.toSet()
            val remaining = if (timer.isStopwatch) 0 else timer.remaining(now)
            val status = when {
                timer.status == "running" && !timer.isStopwatch && remaining == 0L -> "finished"
                timer.status == "running" -> "paused"
                else -> timer.status
            }
            return BackupSnapshot(now, context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty(),
                categories, frozenTasks, calendarCategories, entries,
                mapOf("default_focus_mode" to store.defaultFocusMode, "font_step" to store.fontStep,
                    "last_minutes" to store.lastMinutes, "last_stopwatch" to store.lastStopwatch,
                    "wallpaper_enabled" to store.wallpaperEnabled, "wallpaper_color_argb" to store.wallpaperColor,
                    "calendar_hide_uncategorized" to store.hideCalendarUncategorized,
                    "completed_tasks_last" to store.completedTasksLast,
                    "show_calendar_in_notes" to store.showCalendarInNotes,
                    "notes_start_view" to store.notesStartView,
                    "checklist_start_mode" to store.checklistStartMode, "calendar_start_mode" to store.calendarStartMode,
                    "last_calendar_category_id" to store.lastCalendarCategory.takeIf { id -> calendarCategories.any { it.id == id } }.orEmpty()),
                store.presets.toList(), mapOf(
                    "selected_task_id" to store.selected.takeIf { it in ids },
                    "selected_category_id" to selectedCategory,
                    "timer_task_id" to timer.taskId.takeIf { it in ids }, "title" to timer.title,
                    "mode" to timer.mode, "status" to status, "was_running" to (timer.status == "running"),
                    "remaining_ms" to remaining, "elapsed_ms" to elapsed), notes, checklistPresets)
        }
    }
}

object BackupDatabase {
    const val LEGACY_SCHEMA_VERSION = 1
    const val NOTES_SCHEMA_VERSION = 2
    const val SCHEMA_VERSION = 3
    const val APPLICATION_ID = 0x4a484e41
    private fun values(fields: Map<String, Any?>) = ContentValues().apply {
        fields.forEach { (key, value) -> when (value) {
            null -> putNull(key)
            is String -> put(key, value)
            is Int -> put(key, value)
            is Long -> put(key, value)
            is Boolean -> put(key, if (value) 1 else 0)
            else -> error("Unsupported backup value")
        } }
    }
    fun write(context: Context, file: File, snapshot: BackupSnapshot,
              schemaVersion: Int = if (snapshot.notes == null) LEGACY_SCHEMA_VERSION else SCHEMA_VERSION) {
        require(!file.exists() || file.length() == 0L) { "Backup destination is not empty" }
        val notes = snapshot.notes
        require(schemaVersion in LEGACY_SCHEMA_VERSION..SCHEMA_VERSION)
        require((notes == null) == (schemaVersion == LEGACY_SCHEMA_VERSION))
        if (notes != null) {
            val calendarIds = snapshot.entries.map { it.id }.toSet()
            require(notes.memos.none { it.id in calendarIds }) { "Duplicate memo and calendar entry ID" }
            val categories = snapshot.taskCategories.associateBy { it.id }
            val presets = snapshot.checklistPresets.associateBy { it.id }
            if (schemaVersion == NOTES_SCHEMA_VERSION) {
                require(presets[DEFAULT_CHECKLIST_PRESET]?.defaultCategoryId == DEFAULT_CATEGORY)
                require(presets.values.none { it.deletedAt != 0L })
            }
            val selected = categories[snapshot.focus["selected_category_id"] as? String]
            require(presets[selected?.presetId]?.deletedAt == 0L) { "Selected checklist preset must be active" }
            require(snapshot.taskCategories.all { it.presetId in presets })
            require(snapshot.checklistPresets.all { preset ->
                categories[preset.defaultCategoryId]?.presetId == preset.id && categories[preset.lastCategoryId]?.presetId == preset.id
            }) { "Checklist preset lists must belong to the preset" }
        }
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        try {
            db.disableWriteAheadLogging()
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { check(it.moveToFirst() && it.getString(0).equals("delete", true)) }
            db.setForeignKeyConstraintsEnabled(true)
            db.beginTransaction()
            try {
                fun applySchema(asset: String) {
                    context.assets.open(asset).bufferedReader().use { it.readText() }.split(';')
                        .map { it.trim() }.filter { it.isNotEmpty() }.forEach { db.execSQL(it) }
                }
                applySchema("backup-schema-v1.sql")
                if (notes != null) applySchema("backup-schema-v2-extension.sql")
                if (schemaVersion == SCHEMA_VERSION) applySchema("backup-schema-v3-extension.sql")
                db.version = schemaVersion
                db.execSQL("PRAGMA application_id=$APPLICATION_ID")
                fun insert(table: String, fields: Map<String, Any?>) { db.insertOrThrow(table, null, values(fields)) }
                insert("backup_info", mapOf("id" to 1, "format" to "jigeum-hana", "schema_version" to schemaVersion,
                    "app_version" to snapshot.appVersion, "created_at_epoch_ms" to snapshot.createdAt))
                snapshot.taskCategories.forEachIndexed { i, c ->
                    val fields = mapOf("id" to c.id, "name" to c.name, "position" to i)
                    insert("task_categories", if (notes == null) fields else fields + mapOf("template_text" to c.template, "preset_id" to c.presetId))
                }
                if (notes != null) snapshot.checklistPresets.forEachIndexed { index, preset ->
                    val fields = mapOf("id" to preset.id, "title" to preset.title, "position" to index,
                        "default_category_id" to preset.defaultCategoryId, "last_category_id" to preset.lastCategoryId)
                    insert("checklist_presets", if (schemaVersion == SCHEMA_VERSION) fields + ("deleted_at_epoch_ms" to preset.deletedAt) else fields)
                }
                snapshot.tasks.forEachIndexed { i, t ->
                    val fields = mapOf("id" to t.id, "title" to t.text, "category_id" to t.categoryId,
                        "position" to i, "completed" to t.done, "focus_mode" to (if (t.stopwatch) "stopwatch" else if (t.minutes == 0) "unassigned" else "timer"),
                        "focus_minutes" to t.minutes, "stopwatch_elapsed_ms" to t.stopwatchMs, "deleted_at_epoch_ms" to t.deletedAt, "completed_at_epoch_ms" to t.completedAt)
                    val routine = t.routine
                    val extra = if (notes == null) emptyMap() else mapOf(
                        "is_pinned" to t.isPinned, "routine_period" to routine?.period?.key, "routine_value" to routine?.value,
                        "routine_starts_on" to routine?.startsOn?.toString(), "routine_skip_short_months" to (routine?.skipShortMonths ?: false),
                        "routine_reset_on" to t.routineResetOn?.toString())
                    insert("tasks", fields + extra)
                }
                snapshot.calendarCategories.forEachIndexed { i, c -> insert("calendar_categories", mapOf("id" to c.id, "name" to c.name, "color_argb" to c.color, "position" to i)) }
                snapshot.entries.forEach { n ->
                    val s = requireNotNull(n.schedule)
                    require(s.isValid() && n.folderId == null && !n.isFavorite)
                    insert("calendar_entries", mapOf("id" to n.id, "title" to n.title, "body" to n.body, "category_id" to n.categoryId,
                        "start_date" to s.start.toString(), "end_date" to s.end.toString(), "start_minute" to s.startMinute, "end_minute" to s.endMinute,
                        "deleted_at_epoch_ms" to n.deletedAt, "created_at_epoch_ms" to n.createdAt, "updated_at_epoch_ms" to n.updatedAt, "body_format" to n.bodyFormat))
                }
                if (notes != null) {
                    notes.foldersParentFirst().forEach { folder ->
                        require(folder.id.isNotBlank() && folder.name.isNotBlank())
                        insert("note_folders", mapOf("id" to folder.id, "name" to folder.name,
                            "parent_id" to folder.parentId, "deleted_at_epoch_ms" to folder.deletedAt))
                    }
                    notes.memos.forEach { memo ->
                        require(memo.id.isNotBlank() && memo.schedule == null && memo.bodyFormat == "plain")
                        insert("ordinary_notes", mapOf("id" to memo.id, "title" to memo.title, "body" to memo.body,
                            "folder_id" to memo.folderId, "deleted_at_epoch_ms" to memo.deletedAt,
                            "created_at_epoch_ms" to memo.createdAt, "updated_at_epoch_ms" to memo.updatedAt,
                            "body_format" to memo.bodyFormat, "is_favorite" to memo.isFavorite))
                    }
                }
                val settings = if (notes == null) snapshot.settings - listOf("show_calendar_in_notes", "notes_start_view") else snapshot.settings
                insert("app_settings", settings + ("id" to 1))
                require(snapshot.presets.size == 3)
                snapshot.presets.forEachIndexed { i, m -> insert("focus_presets", mapOf("position" to i, "minutes" to m)) }
                insert("focus_state", snapshot.focus + ("id" to 1))
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        } finally { db.close() }
        // Verify the standalone file after closing the writer, without a WAL/SHM companion.
        val reader = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        try {
            reader.rawQuery("PRAGMA quick_check", null).use { check(it.moveToFirst() && it.getString(0) == "ok") }
            reader.rawQuery("PRAGMA foreign_key_check", null).use { check(!it.moveToFirst()) }
        } finally { reader.close() }
    }
}
