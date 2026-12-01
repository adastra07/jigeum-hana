package com.adastra.focuswallpaper

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Separate additive database; existing checklist preferences and timer records are untouched. */
class NoteRepository(context: Context) : SQLiteOpenHelper(context.applicationContext, "notes.db", null, 2) {
    private companion object {
        const val ACTIVE_FOLDER_IDS = """
            WITH RECURSIVE active_folders(id) AS (
                SELECT id FROM note_folders WHERE parent_id IS NULL AND deleted_at=0
                UNION ALL
                SELECT folders.id FROM note_folders folders
                JOIN active_folders ON folders.parent_id=active_folders.id
                WHERE folders.deleted_at=0
            )
            SELECT id FROM active_folders
        """
        const val ACTIVE_FOLDER_PARENT = "(parent_id IS NULL OR parent_id IN ($ACTIVE_FOLDER_IDS))"
        const val ACTIVE_NOTE_FOLDER = "(folder_id IS NULL OR folder_id IN ($ACTIVE_FOLDER_IDS))"
        const val MAX_FOLDER_NAME_LENGTH = 24
        const val CALENDAR_FOLDER_NAME = "캘린더 메모"
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE note_categories (id TEXT PRIMARY KEY, name TEXT NOT NULL, color INTEGER NOT NULL, position INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE notes (id TEXT PRIMARY KEY, payload TEXT NOT NULL, category_id TEXT NOT NULL, date_start TEXT, date_end TEXT, deleted_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX note_dates ON notes(deleted_at,date_start,date_end)")
        db.insertOrThrow("note_categories", null, ContentValues().apply {
            put("id", NOTE_UNCATEGORIZED); put("name", "미분류"); put("color", 0xffc8d6ef.toInt()); put("position", 0)
        })
        createFolders(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "Unsupported note database migration: $oldVersion to $newVersion" }
        createFolders(db)
    }
    private fun createFolders(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE note_folders (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                parent_id TEXT REFERENCES note_folders(id),
                deleted_at INTEGER NOT NULL DEFAULT 0 CHECK(deleted_at>=0)
            )
        """.trimIndent())
        db.execSQL("CREATE UNIQUE INDEX unique_folder_name ON note_folders(COALESCE(parent_id,''),name COLLATE NOCASE)")
        db.execSQL("CREATE INDEX folders_by_parent ON note_folders(parent_id)")
        db.execSQL("ALTER TABLE notes ADD COLUMN folder_id TEXT REFERENCES note_folders(id)")
        db.execSQL("CREATE INDEX note_by_folder ON notes(folder_id)")
    }

    fun folders(includeTrash: Boolean = false): List<NoteFolder> = readFolders(
        if (includeTrash) null else "id IN ($ACTIVE_FOLDER_IDS)"
    )

    private fun readFolders(selection: String?, args: Array<String>? = null): List<NoteFolder> = readableDatabase.query(
        "note_folders", arrayOf("id", "name", "parent_id", "deleted_at"), selection, args,
        null, null, "name COLLATE NOCASE,id"
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(NoteFolder(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getLong(3)))
            }
        }
    }

    private fun findFolder(id: String, activeOnly: Boolean = false): NoteFolder? {
        val selection = if (activeOnly) "id=? AND id IN ($ACTIVE_FOLDER_IDS)" else "id=?"
        return readFolders(selection, arrayOf(id)).singleOrNull()
    }

    fun saveFolder(folder: NoteFolder) {
        require(folder.id.isNotBlank() && folder.name.isNotBlank() && folder.deletedAt >= 0)
        val values = ContentValues().apply {
            put("id", folder.id)
            put("name", folder.name)
            put("parent_id", folder.parentId)
            put("deleted_at", folder.deletedAt)
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = findFolder(folder.id)
            if (folder.parentId != existing?.parentId) {
                val seen = mutableSetOf(folder.id)
                var parentId = folder.parentId
                while (parentId != null) {
                    require(seen.add(parentId)) { "Folder hierarchy has a cycle" }
                    val parent = requireNotNull(findFolder(parentId)) { "Missing parent folder" }
                    if (existing == null) break
                    parentId = parent.parentId
                }
            }
            if (existing == null) {
                db.insertOrThrow("note_folders", null, values)
            } else {
                db.update("note_folders", values, "id=?", arrayOf(folder.id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun moveFolder(id: String, parentId: String?): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val folder = findFolder(id, activeOnly = true) ?: return false
            if (parentId != null && findFolder(parentId, activeOnly = true) == null) return false
            if (folder.parentId != parentId) {
                val name = availableFolderName(folder, parentId)
                saveFolder(folder.copy(name = name, parentId = parentId))
            }
            db.setTransactionSuccessful()
            return true
        } catch (_: IllegalArgumentException) {
            return false
        } catch (_: SQLiteConstraintException) {
            return false
        } finally {
            db.endTransaction()
        }
    }

    private fun availableFolderName(folder: NoteFolder, parentId: String?): String {
        var name = folder.name
        var number = 2
        while (folderNameOccupied(folder.id, parentId, name)) {
            val suffix = " (${number++})"
            var end = minOf(folder.name.length, MAX_FOLDER_NAME_LENGTH - suffix.length)
            if (end > 0 && Character.isHighSurrogate(folder.name[end - 1])) end--
            name = folder.name.substring(0, end).trimEnd() + suffix
        }
        return name
    }

    private fun folderNameOccupied(id: String, parentId: String?, name: String): Boolean {
        if (parentId == null && name == CALENDAR_FOLDER_NAME) return true
        return readableDatabase.rawQuery(
            "SELECT 1 FROM note_folders WHERE COALESCE(parent_id,'')=? AND name=? COLLATE NOCASE AND id<>? LIMIT 1",
            arrayOf(parentId.orEmpty(), name, id)
        ).use { it.moveToFirst() }
    }

    fun trashFolder(id: String, now: Long) {
        val values = ContentValues().apply { put("deleted_at", now.coerceAtLeast(1)) }
        writableDatabase.update("note_folders", values, "id=? AND deleted_at=0 AND $ACTIVE_FOLDER_PARENT", arrayOf(id))
    }

    fun restoreFolder(id: String) {
        val values = ContentValues().apply { put("deleted_at", 0) }
        writableDatabase.update("note_folders", values, "id=? AND deleted_at>0 AND $ACTIVE_FOLDER_PARENT", arrayOf(id))
    }

    fun permanentlyDeleteFolder(id: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            deleteFolderTrees(db, "id=? AND deleted_at>0 AND $ACTIVE_FOLDER_PARENT", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun deleteFolderTrees(db: SQLiteDatabase, rootSelection: String, args: Array<String>? = null) {
        val folderIds = """
            WITH RECURSIVE folder_tree(id) AS (
                SELECT id FROM note_folders WHERE $rootSelection
                UNION
                SELECT folders.id FROM note_folders folders JOIN folder_tree ON folders.parent_id=folder_tree.id
            )
            SELECT id FROM folder_tree
        """.trimIndent()
        db.delete("notes", "date_start IS NULL AND folder_id IN ($folderIds)", args)
        db.delete("note_folders", "id IN ($folderIds)", args)
    }
    fun categories(): List<NoteCategory> = readableDatabase.rawQuery("SELECT id,name,color FROM note_categories ORDER BY position,id", null).use { c ->
        buildList { while (c.moveToNext()) add(NoteCategory(c.getString(0), c.getString(1), c.getInt(2))) }
    }
    fun saveCategory(category: NoteCategory) {
        val db = writableDatabase
        val position = db.rawQuery("SELECT position FROM note_categories WHERE id=?", arrayOf(category.id)).use { c -> if (c.moveToFirst()) c.getInt(0) else null }
            ?: db.rawQuery("SELECT COALESCE(MAX(position),-1)+1 FROM note_categories", null).use { c -> c.moveToFirst(); c.getInt(0) }
        db.insertWithOnConflict("note_categories", null, ContentValues().apply {
            put("id", category.id); put("name", category.name); put("color", category.color); put("position", position)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
    }
    fun moveCategory(id: String, direction: Int, hiddenIds: Set<String> = emptySet()) {
        val all = categories(); val visible = all.filterNot { it.id in hiddenIds }
        val visibleIndex = visible.indexOfFirst { it.id == id }; val neighbour = visibleIndex + direction
        if (direction !in listOf(-1, 1) || visibleIndex < 0 || neighbour !in visible.indices) return
        val index = all.indexOfFirst { it.id == id }; val target = all.indexOfFirst { it.id == visible[neighbour].id }
        val order = all.toMutableList().apply { val other = this[target]; this[target] = this[index]; this[index] = other }
        val db = writableDatabase; db.beginTransaction()
        try {
            order.forEachIndexed { i, category -> db.update("note_categories", ContentValues().apply { put("position", i) }, "id=?", arrayOf(category.id)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun removeCategory(id: String) {
        require(id != NOTE_UNCATEGORIZED)
        val db = writableDatabase; db.beginTransaction()
        try {
            notes(includeTrash = true).filter { it.categoryId == id }.forEach { save(it.copy(categoryId = NOTE_UNCATEGORIZED)) }
            db.delete("note_categories", "id=?", arrayOf(id)); db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun notes(includeTrash: Boolean = false, calendarOnly: Boolean = true): List<Note> {
        val clauses = mutableListOf<String>()
        if (!includeTrash) clauses.add("deleted_at=0")
        if (calendarOnly) clauses.add("date_start IS NOT NULL")
        return readNotes(clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND "))
    }

    fun ordinaryNotes(includeTrash: Boolean = false): List<Note> = readNotes(
        if (includeTrash) "date_start IS NULL" else "date_start IS NULL AND deleted_at=0 AND $ACTIVE_NOTE_FOLDER"
    )

    fun ordinaryNotesInFolder(folderId: String?): List<Note> {
        val inFolder = if (folderId == null) "folder_id IS NULL" else "folder_id=? AND $ACTIVE_NOTE_FOLDER"
        return readNotes("date_start IS NULL AND deleted_at=0 AND $inFolder", folderId?.let { arrayOf(it) })
    }

    fun moveOrdinaryNotes(ids: Set<String>, folderId: String?): Boolean {
        if (ids.isEmpty()) return false
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (folderId != null && findFolder(folderId, activeOnly = true) == null) return false
            // Older Android SQLite versions limit each query to 999 parameters.
            for (chunk in ids.chunked(500)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val notes = readNotes(
                    "id IN ($placeholders) AND date_start IS NULL AND deleted_at=0 AND $ACTIVE_NOTE_FOLDER",
                    chunk.toTypedArray()
                )
                if (notes.size != chunk.size) return false
                notes.filter { it.folderId != folderId }.forEach { save(it.copy(folderId = folderId)) }
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun setFavorite(id: String, favorite: Boolean) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val note = readNotes("id=? AND date_start IS NULL AND deleted_at=0 AND $ACTIVE_NOTE_FOLDER", arrayOf(id)).singleOrNull()
            if (note != null && note.isFavorite != favorite) save(note.copy(isFavorite = favorite))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun readNotes(selection: String?, args: Array<String>? = null): List<Note> = readableDatabase.query(
        "notes", arrayOf("payload"), selection, args, null, null, "updated_at DESC,id"
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(NoteCodec.decode(cursor.getString(0))) }
    }
    fun get(id: String): Note? = readableDatabase.rawQuery("SELECT payload FROM notes WHERE id=?", arrayOf(id)).use { c ->
        if (c.moveToFirst()) NoteCodec.decode(c.getString(0)) else null
    }
    fun save(note: Note) {
        require(note.schedule?.isValid() != false)
        require(note.schedule == null || (note.folderId == null && !note.isFavorite))
        val values = ContentValues().apply {
            put("id", note.id); put("payload", NoteCodec.encode(note)); put("category_id", note.categoryId)
            put("date_start", note.schedule?.start?.toString()); put("date_end", note.schedule?.end?.toString())
            put("deleted_at", note.deletedAt); put("updated_at", note.updatedAt)
            put("folder_id", note.folderId)
        }
        val db = writableDatabase
        val datedCondition = if (note.schedule == null) "date_start IS NULL" else "date_start IS NOT NULL"
        if (db.update("notes", values, "id=? AND $datedCondition", arrayOf(note.id)) == 0) {
            db.insertOrThrow("notes", null, values)
        }
    }
    fun permanentlyDelete(id: String) { writableDatabase.delete("notes", "id=? AND deleted_at>0 AND date_start IS NOT NULL", arrayOf(id)) }
    fun emptyCalendarTrash() { writableDatabase.delete("notes", "deleted_at>0 AND date_start IS NOT NULL", null) }
    fun permanentlyDeleteOrdinary(id: String) {
        writableDatabase.delete("notes", "id=? AND deleted_at>0 AND date_start IS NULL AND $ACTIVE_NOTE_FOLDER", arrayOf(id))
    }

    fun emptyOrdinaryTrash() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            deleteFolderTrees(db, "deleted_at>0")
            db.delete("notes", "deleted_at>0 AND date_start IS NULL", null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
