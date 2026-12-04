package com.adastra.focuswallpaper

import android.app.Activity
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BackupImporterTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun backup(snapshot: BackupSnapshot = BackupSnapshot.capture(context),
                       schemaVersion: Int = if (snapshot.notes == null) BackupDatabase.LEGACY_SCHEMA_VERSION else BackupDatabase.SCHEMA_VERSION): File =
        File.createTempFile("import-test-", ".db", context.cacheDir).also { BackupDatabase.write(context, it, snapshot, schemaVersion) }
    private fun find(view: View, description: String): View? {
        if (view.contentDescription == description || view.tag == description) return view
        if (view is ViewGroup) for(i in 0 until view.childCount) find(view.getChildAt(i), description)?.let { return it }
        return null
    }
    @Test fun exportedDataRoundTripsIncludingOrderTrashSettingsAndPausedStopwatch() {
        val store = Store(context)
        val categories = listOf(TaskCategory("other", "먼저", "준비\n마무리"), TaskCategory(DEFAULT_CATEGORY, "나중"))
        store.saveCategories(categories)
        val start = LocalDate.of(2026, 12, 1)
        val routine = TaskRoutine(RoutinePeriod.MONTHLY, 31, start, skipShortMonths = true)
        val task = Task("trash", "삭제", done = true, categoryId = "other", deletedAt = 12,
            isPinned = true, routine = routine, routineResetOn = routine.nextAfter(start))
        store.saveTasks(listOf(Task("watch", "시간", stopwatch = true, stopwatchMs = 123456), task))
        store.presets = listOf(0, 20, 180); store.fontStep = 8; store.wallpaperEnabled = false
        store.showCalendarInNotes = true
        store.notesStartView = "folders"
        store.selected = "watch"; store.category = "other"
        store.timer = TimerState(status = "paused", taskId = "watch", title = "시간", mode = "stopwatch", elapsedMs = 123456)
        val repo = NoteRepository(context)
        repo.saveCategory(NoteCategory("new", "분류", 123))
        val note = Note("note", "제목", "본문\n'한글'", "new", NoteSchedule(LocalDate.of(2026,11,24)), deletedAt = 123)
        repo.save(note)
        val parent = NoteFolder(id = "z-parent", name = "상위")
        val child = NoteFolder(id = "a-child", name = "하위", parentId = parent.id)
        val hiddenParent = NoteFolder(id = "z-hidden", name = "삭제한 폴더", deletedAt = 567)
        val hiddenChild = NoteFolder(id = "a-hidden", name = "함께 숨긴 폴더", parentId = hiddenParent.id)
        val deletedChild = NoteFolder(id = "deleted-child", name = "먼저 삭제한 폴더", parentId = hiddenChild.id, deletedAt = 345)
        val folders = listOf(parent, child, hiddenParent, hiddenChild, deletedChild)
        folders.forEach { repo.saveFolder(it) }
        val memo = Note(id = "memo", title = "폴더 메모", body = "본문\n'한글'", folderId = child.id, isFavorite = true)
        val hiddenMemo = Note(id = "hidden-memo", title = "폴더에 남은 메모", folderId = hiddenChild.id, isFavorite = true)
        val memoTrash = Note(id = "memo-trash", title = "먼저 삭제한 메모", folderId = hiddenChild.id, deletedAt = 456)
        val memos = listOf(memo, hiddenMemo, memoTrash)
        memos.forEach { repo.save(it) }
        val file = backup(); val snapshot = BackupImporter.read(context, file)
        assertEquals(task, snapshot.tasks.single { it.id == task.id })
        assertEquals(categories, snapshot.taskCategories)
        store.saveTasks(listOf(Task(text = "임시"))); store.presets = listOf(1,2,3); store.fontStep = 0
        store.showCalendarInNotes = false
        store.notesStartView = "recent"
        repo.save(Note(id = "replace", title = "교체", schedule = NoteSchedule(LocalDate.now())))
        val otherFolder = NoteFolder(id = "other-folder", name = "교체할 폴더")
        repo.saveFolder(otherFolder)
        repo.save(Note(id = "ordinary", title = "교체할 메모", folderId = otherFolder.id))
        BackupImporter.restore(context, snapshot)
        assertEquals(snapshot.tasks, store.tasks()); assertEquals(snapshot.taskCategories, store.categories())
        assertEquals(snapshot.presets, store.presets); assertEquals(8, store.fontStep); assertFalse(store.wallpaperEnabled)
        assertEquals(note, repo.get("note")); assertNull(repo.get("replace")); assertNull(repo.get("ordinary"))
        assertEquals(snapshot.calendarCategories, repo.categories())
        assertEquals(folders.toSet(), repo.folders(includeTrash = true).toSet())
        assertEquals(memos.toSet(), repo.ordinaryNotes(includeTrash = true).toSet())
        assertEquals(listOf(memo), repo.ordinaryNotes())
        assertTrue(store.showCalendarInNotes)
        assertEquals("folders", store.notesStartView)
        assertEquals("paused", store.timer.status); assertEquals(123456L, store.timer.elapsedMs); assertEquals(0L, store.timer.startedAt)
        assertEquals("watch", store.selected); assertEquals("other", store.category)
        assertFalse(File(context.filesDir,"import-undo.json").exists())
        repo.close(); SQLiteDatabase.deleteDatabase(file)
    }

    @Test fun earlierVersionTwoBackupWithoutChecklistColumnsUsesDefaults() {
        val task = Task(id = "old", text = "기존 할 일", done = true, completedAt = 10)
        Store(context).saveTasks(listOf(task))
        val file = backup(schemaVersion = BackupDatabase.NOTES_SCHEMA_VERSION)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE checklist_presets")
            val original = context.assets.open("backup-schema-v1.sql").bufferedReader().use { it.readText() }.split(';').map { it.trim() }
            val columns = mapOf(
                "task_categories" to "id,name,position",
                "tasks" to "id,title,category_id,position,completed,focus_mode,focus_minutes,stopwatch_elapsed_ms,deleted_at_epoch_ms,completed_at_epoch_ms"
            )
            columns.forEach { (table, fields) ->
                db.execSQL("CREATE TEMP TABLE original_rows AS SELECT $fields FROM $table")
                db.execSQL("DROP TABLE $table")
                db.execSQL(original.single { it.startsWith("CREATE TABLE $table (") })
                db.execSQL("INSERT INTO $table SELECT * FROM original_rows")
                db.execSQL("DROP TABLE original_rows")
            }
        }
        val snapshot = BackupImporter.read(context, file)
        assertEquals(listOf(task), snapshot.tasks)
        assertEquals("", snapshot.taskCategories.single().template)
        assertEquals(listOf(ChecklistPreset.DEFAULT), snapshot.checklistPresets)
        SQLiteDatabase.deleteDatabase(file)
    }

    @Test fun checklistPresetsRoundTripWithIndependentListsTitlesAndLastSelections() {
        val store = Store(context)
        val home = TaskCategory(id = "home", name = "집")
        store.saveCategories(store.categories() + home)
        store.category = home.id
        assertTrue(store.renameChecklistPreset(DEFAULT_CHECKLIST_PRESET, "일상"))
        assertTrue(store.addChecklistPreset("업무"))
        val work = store.activeChecklistPreset()
        assertEquals(listOf(work.defaultCategoryId), store.checklistCategories().map { it.id })
        val inbox = TaskCategory(id = "inbox", name = "접수", presetId = work.id)
        val other = TaskCategory(id = "active", name = "진행 중", presetId = work.id)
        store.saveCategories(store.categories() + inbox + other)
        store.category = inbox.id
        val tasks = listOf(Task(id = "home-task", text = "집안일", categoryId = home.id),
            Task(id = "work-task", text = "업무", categoryId = other.id, isPinned = true))
        store.saveTasks(tasks)
        val expected = store.checklistPresets()
        val file = backup(schemaVersion = BackupDatabase.NOTES_SCHEMA_VERSION)
        val snapshot = BackupImporter.read(context, file)
        assertEquals(expected, snapshot.checklistPresets)
        store.category = home.id
        store.renameChecklistPreset(DEFAULT_CHECKLIST_PRESET, "다른 이름")
        BackupImporter.restore(context, snapshot)
        assertEquals(expected, store.checklistPresets())
        assertEquals(inbox.id, store.category)
        assertEquals(tasks, store.tasks())
        store.removeCategory(other.id)
        assertEquals(work.defaultCategoryId, store.tasks().single { it.id == "work-task" }.categoryId)
        assertEquals(home.id, store.tasks().single { it.id == "home-task" }.categoryId)
        assertTrue(store.selectChecklistPreset(DEFAULT_CHECKLIST_PRESET))
        assertEquals(home.id, store.category)
        SQLiteDatabase.deleteDatabase(file)
    }

    @Test fun presetTrashRoundTripsAndTheFirstPresetCanBePermanentlyDeleted() {
        val store = Store(context)
        val original = store.activeChecklistPreset()
        val extra = TaskCategory("original-list", "정리 중", "템플릿")
        store.saveCategories(store.categories() + extra)
        store.category = extra.id
        assertTrue(store.addChecklistPreset("업무"))
        val remaining = store.activeChecklistPreset()
        val work = Task("work", "유지", categoryId = remaining.defaultCategoryId)
        val tasks = listOf(Task("archived", "보관", categoryId = extra.id, stopwatchMs = 55),
            Task("previously-trashed", "삭제", deletedAt = 10), work)
        store.saveTasks(tasks)
        assertTrue(store.trashChecklistPreset(original.id, 25))
        val trashFile = backup()
        val snapshot = BackupImporter.read(context, trashFile)
        assertEquals(listOf(original.copy(lastCategoryId = extra.id, deletedAt = 25), remaining), snapshot.checklistPresets)
        assertEquals(tasks, snapshot.tasks)
        assertTrue(store.emptyTaskTrash())
        BackupImporter.restore(context, snapshot)
        assertEquals(listOf(remaining), store.checklistPresets())
        assertEquals(remaining.defaultCategoryId, store.category)
        assertTrue(store.restoreChecklistPreset(original.id))
        assertTrue(store.selectChecklistPreset(original.id))
        assertEquals(extra.id, store.category)
        assertEquals(extra, store.checklistCategories().last())
        assertEquals(tasks, store.tasks())
        assertFalse(store.permanentlyDeleteChecklistPreset(original.id))
        assertTrue(store.trashChecklistPreset(original.id, 30))
        assertTrue(store.permanentlyDeleteChecklistPreset(original.id))
        val purgedFile = backup()
        val purged = BackupImporter.read(context, purgedFile)
        assertEquals(listOf(remaining), purged.checklistPresets)
        assertEquals(listOf(remaining.defaultCategoryId), purged.taskCategories.map { it.id })
        assertEquals(listOf(work), purged.tasks)
        BackupImporter.restore(context, purged)
        assertEquals(remaining, store.activeChecklistPreset())
        assertEquals(purged.taskCategories, store.categories())
        SQLiteDatabase.deleteDatabase(trashFile)
        SQLiteDatabase.deleteDatabase(purgedFile)
    }

    @Test fun deletingTheOnlyListReplacesItWithoutRevivingTheLegacyListOnRestore() {
        val store = Store(context)
        val first = store.activeChecklistPreset()
        val old = store.checklistCategories().single().copy(name = "이전 목록", template = "이전 템플릿")
        store.saveCategories(listOf(old))
        val task = Task("kept", "남길 할 일", stopwatchMs = 60)
        val trash = Task("deleted", "휴지통", deletedAt = 12)
        store.saveTasks(listOf(task, trash))
        assertTrue(store.addChecklistPreset("다른 프리셋"))
        val other = store.activeChecklistPreset()
        assertTrue(store.selectChecklistPreset(first.id))
        assertTrue(store.removeCategory(old.id))
        val replacement = store.checklistCategories().single()
        assertNotEquals(old.id, replacement.id)
        assertEquals("할 일", replacement.name)
        assertEquals("", replacement.template)
        val expected = first.copy(defaultCategoryId = replacement.id, lastCategoryId = replacement.id)
        assertEquals(expected, store.activeChecklistPreset())
        assertEquals(replacement.id, store.category)
        val kept = listOf(task.copy(categoryId = replacement.id), trash.copy(categoryId = replacement.id))
        assertEquals(kept, store.tasks())

        val file = backup()
        val snapshot = BackupImporter.read(context, file)
        assertEquals(listOf(expected, other), snapshot.checklistPresets)
        assertTrue(store.selectChecklistPreset(other.id))
        BackupImporter.restore(context, snapshot)
        assertEquals(expected, store.activeChecklistPreset())
        assertEquals(listOf(replacement), store.checklistCategories())
        assertEquals(kept, store.tasks())
        assertTrue(store.selectChecklistPreset(other.id))
        assertEquals(other.defaultCategoryId, store.checklistCategories().single().id)
        SQLiteDatabase.deleteDatabase(file)
    }

    @Test fun versionOneRestoreKeepsLiveMemoFoldersAndTrash() {
        val storedTask = Task(id = "old-task", text = "이전 백업")
        val store = Store(context)
        store.saveTasks(listOf(storedTask))
        val file = backup(BackupSnapshot.capture(context).copy(notes = null))
        val snapshot = BackupImporter.read(context, file)
        assertNull(snapshot.notes)

        store.saveTasks(listOf(Task(text = "교체할 할 일")))
        val repo = NoteRepository(context)
        val folder = NoteFolder(id = "folder", name = "현재 폴더")
        repo.saveFolder(folder)
        val memo = Note(id = "memo", title = "현재 메모", folderId = folder.id, isFavorite = true)
        val trash = Note(id = "memo-trash", title = "휴지통 메모", folderId = folder.id, deletedAt = 456)
        repo.save(memo)
        repo.save(trash)
        BackupImporter.restore(context, snapshot)
        assertEquals(listOf(storedTask), store.tasks())
        assertEquals(listOf(folder), repo.folders())
        assertEquals(setOf(memo, trash), repo.ordinaryNotes(includeTrash = true).toSet())
        assertFalse(store.showCalendarInNotes)
        assertEquals("recent", store.notesStartView)
        repo.close()
        SQLiteDatabase.deleteDatabase(file)
    }
    @Test fun backupRejectsCyclesAndOverlappingMemoIds() {
        val cycle = backup()
        SQLiteDatabase.openDatabase(cycle.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("INSERT INTO note_folders VALUES ('first','첫째',NULL,0),('second','둘째','first',0)")
            db.execSQL("UPDATE note_folders SET parent_id='second' WHERE id='first'")
            db.rawQuery("PRAGMA foreign_key_check", null).use { assertFalse(it.moveToFirst()) }
        }
        assertThrows(IllegalArgumentException::class.java) { BackupImporter.read(context, cycle) }
        SQLiteDatabase.deleteDatabase(cycle)

        val overlap = backup()
        SQLiteDatabase.openDatabase(overlap.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("INSERT INTO ordinary_notes VALUES ('same','메모','',NULL,0,0,0,'plain',0)")
            db.execSQL("INSERT INTO calendar_entries VALUES ('same','일정','','uncategorized','2026-11-24','2026-11-24',NULL,NULL,0,0,0,'plain')")
        }
        assertThrows(IllegalArgumentException::class.java) { BackupImporter.read(context, overlap) }
        SQLiteDatabase.deleteDatabase(overlap)
    }
    @Test fun invalidFilesAreRejectedBeforeAnyDataChanges() {
        val store = Store(context); store.saveTasks(listOf(Task(text = "유지")))
        val before = context.getSharedPreferences("focus",0).all.toMap()
        val file = backup()
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("PRAGMA user_version=99"); db.close()
        assertThrows(IllegalArgumentException::class.java) { BackupImporter.read(context, file) }
        file.writeText("not a database")
        assertThrows(Exception::class.java) { BackupImporter.read(context, file) }
        assertEquals(before, context.getSharedPreferences("focus",0).all)
        SQLiteDatabase.deleteDatabase(file)
    }
    @Test fun weakenedInputSchemaCannotBypassValueAndReferenceChecks() {
        val file = backup()
        val db = SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("PRAGMA ignore_check_constraints=ON")
        db.execSQL("UPDATE app_settings SET font_step=99")
        db.close()
        assertThrows(Exception::class.java) { BackupImporter.read(context,file) }
        SQLiteDatabase.deleteDatabase(file)
    }
    @Test fun invalidDatesAndMissingDefaultCategoryAreRejected() {
        val store = Store(context); store.saveCategories(listOf(TaskCategory("other","분류"),TaskCategory(DEFAULT_CATEGORY,"기본")))
        val file = backup()
        val db = SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("UPDATE focus_state SET selected_category_id='other'")
        db.execSQL("DELETE FROM task_categories WHERE id='default'"); db.close()
        assertThrows(IllegalArgumentException::class.java) { BackupImporter.read(context,file) }
        SQLiteDatabase.deleteDatabase(file)
        val next = backup(); val editor = SQLiteDatabase.openDatabase(next.path,null,SQLiteDatabase.OPEN_READWRITE)
        editor.execSQL("INSERT INTO calendar_entries VALUES ('bad','','','uncategorized','2026-99-99','2026-99-99',NULL,NULL,0,0,0,'plain')");editor.close()
        assertThrows(Exception::class.java) { BackupImporter.read(context,next) }
        SQLiteDatabase.deleteDatabase(next)
    }
    @Test fun writeFailureRollsBackCalendarAndPreferences() {
        val repo = NoteRepository(context)
        val ordinary = Note(id="conflict",title="보존")
        repo.save(ordinary)
        val existing = Note(id="calendar",title="유지",schedule=NoteSchedule(LocalDate.now()))
        repo.save(existing)
        val snapshot = BackupSnapshot.capture(context).copy(entries=listOf(ordinary.copy(schedule=NoteSchedule(LocalDate.now()))), notes = null)
        val before = context.getSharedPreferences("focus",0).all.toMap()
        assertThrows(IllegalArgumentException::class.java) { BackupImporter.restore(context,snapshot) }
        assertEquals(ordinary,repo.get("conflict")); assertEquals(existing,repo.get("calendar"))
        assertEquals(before,context.getSharedPreferences("focus",0).all)
        val invalidV2 = snapshot.copy(notes = BackupNotes(emptyList(), listOf(ordinary)))
        assertThrows(IllegalArgumentException::class.java) { BackupImporter.restore(context, invalidV2) }
        assertEquals(ordinary, repo.get("conflict")); assertEquals(existing, repo.get("calendar"))
        assertEquals(before, context.getSharedPreferences("focus", 0).all)
        repo.close()
    }
    @Test fun interruptedPreferenceCommitRecoversAndCompletedCommitIsKept() {
        val prefs = context.getSharedPreferences("focus",0)
        prefs.edit().putString("selected","partially-imported").commit()
        val undo = JSONObject().put("selected",JSONObject().put("type","string").put("value","old"))
            .put("remaining",JSONObject().put("type","long").put("value",123L))
        val file = File(context.filesDir,"import-undo.json");file.writeText(undo.toString())
        BackupImporter.recover(context)
        assertEquals("old",prefs.getString("selected",null));assertEquals(123L,prefs.getLong("remaining",0)); assertFalse(file.exists())
        val repo = NoteRepository(context);repo.writableDatabase.execSQL("CREATE TABLE IF NOT EXISTS import_commits(token TEXT PRIMARY KEY)")
        repo.writableDatabase.execSQL("INSERT INTO import_commits VALUES ('pending')")
        prefs.edit().putString("selected","completed").commit();file.writeText(undo.toString())
        BackupImporter.recover(context)
        assertEquals("completed",prefs.getString("selected",null));assertFalse(file.exists())
        repo.readableDatabase.rawQuery("SELECT * FROM import_commits",null).use { assertFalse(it.moveToFirst()) };repo.close()
    }
    @Test fun pickerAndConfirmationCancellationKeepLiveDataAndButtonsShareCompactRow() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup();val activity=controller.get()
        find(activity.window.decorView,"nav:settings")!!.performClick()
        val export = find(activity.window.decorView,"백업 파일로 내보내기")!!
        val importButton = find(activity.window.decorView,"백업 파일 가져오기")!!
        assertSame(export.parent,importButton.parent)
        assertEquals(export.minimumHeight,importButton.minimumHeight)
        importButton.performClick()
        val picker = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,picker.intent.action);assertEquals("*/*",picker.intent.type)
        val before=context.getSharedPreferences("focus",0).all.toMap()
        shadowOf(activity).receiveResult(picker.intent,Activity.RESULT_CANCELED,null)
        assertEquals(before,context.getSharedPreferences("focus",0).all)
        val file=backup();val uri=Uri.parse("content://test.documents/import.db")
        shadowOf(activity.contentResolver).registerInputStream(uri,file.inputStream())
        importButton.performClick();val next=shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(next.intent,Activity.RESULT_OK,Intent().setData(uri))
        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10)
        while(ShadowAlertDialog.getLatestAlertDialog()?.isShowing != true && System.nanoTime()<deadline) {
            Thread.sleep(10);shadowOf(Looper.getMainLooper()).idle()
        }
        val dialog=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(dialog);assertTrue(dialog.isShowing)
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(BackupImporter.isBusy());assertEquals(before,context.getSharedPreferences("focus",0).all)
        SQLiteDatabase.deleteDatabase(file);controller.pause().stop().destroy()
    }
}
