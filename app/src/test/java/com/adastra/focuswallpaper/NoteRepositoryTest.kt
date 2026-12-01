package com.adastra.focuswallpaper

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteConstraintException
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NoteRepositoryTest {
    private lateinit var context: Context
    private lateinit var repo: NoteRepository
    private val day = LocalDate.of(2026, 11, 25)
    @Before fun createDatabase() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("notes.db")
        repo = NoteRepository(context)
    }
    @After fun closeDatabase() { repo.close(); context.deleteDatabase("notes.db") }
    @Test fun notesAndCategoryOrderSurviveReopeningAndColorChangesAreShared() {
        val category = NoteCategory("school", "공부", NoteUi.colors[0])
        repo.saveCategory(category)
        val note = Note(title = "수학", categoryId = category.id, schedule = NoteSchedule(day))
        repo.save(note); repo.moveCategory(category.id, -1)
        repo.saveCategory(category.copy(color = NoteUi.colors[1]))
        repo.close(); repo = NoteRepository(context)
        assertEquals(note, repo.get(note.id))
        assertEquals(category.id, repo.categories().first().id)
        assertEquals(NoteUi.colors[1], repo.categories().first().color)
    }
    @Test fun deletingCategoryMovesActiveAndTrashedNotesWithoutLosingTheirData() {
        val category = NoteCategory("school", "공부", NoteUi.colors[0]); repo.saveCategory(category)
        val active = Note(title = "수학", body = "범위", categoryId = category.id, schedule = NoteSchedule(day))
        val trash = active.copy(id = "trash").trash(10)
        repo.save(active); repo.save(trash); repo.removeCategory(category.id)
        assertEquals(active.copy(categoryId = NOTE_UNCATEGORIZED), repo.get(active.id))
        assertEquals(trash.copy(categoryId = NOTE_UNCATEGORIZED), repo.get(trash.id))
        assertEquals(listOf(NOTE_UNCATEGORIZED), repo.categories().map { it.id })
    }
    @Test fun calendarTrashNeverDeletesActiveNotesOrdinaryNotesOrChecklistItems() {
        val active = Note(title = "활성", schedule = NoteSchedule(day))
        val deleted = active.copy(id = "deleted").trash(10)
        val ordinary = Note(title = "일반 메모").trash(10)
        val task = Task(text = "할 일").trash(10)
        Store(context).saveTasks(listOf(task))
        listOf(active, deleted, ordinary).forEach { repo.save(it) }
        repo.permanentlyDelete(active.id)
        assertEquals(active, repo.get(active.id))
        repo.emptyCalendarTrash()
        assertNull(repo.get(deleted.id)); assertEquals(active, repo.get(active.id))
        assertEquals(ordinary, repo.get(ordinary.id)); assertEquals(listOf(task), Store(context).tasks())
    }
    @Test fun migratingVersionOneKeepsDatedAndUndatedRecordsAndAddsEmptyFolders() {
        val category = NoteCategory("school", "학교", NoteUi.colors[0])
        val dated = Note(id = "date", title = "시험", categoryId = category.id, schedule = NoteSchedule(day))
        val undated = Note(id = "note", title = "준비", body = "계산기").trash(10)
        context.openOrCreateDatabase("notes.db", Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE note_categories (id TEXT PRIMARY KEY, name TEXT NOT NULL, color INTEGER NOT NULL, position INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE notes (id TEXT PRIMARY KEY, payload TEXT NOT NULL, category_id TEXT NOT NULL, date_start TEXT, date_end TEXT, deleted_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX note_dates ON notes(deleted_at,date_start,date_end)")
            db.execSQL("INSERT INTO note_categories VALUES (?, ?, ?, 0)", arrayOf(category.id, category.name, category.color))
            db.execSQL("INSERT INTO note_categories VALUES (?, '미분류', 0, 1)", arrayOf(NOTE_UNCATEGORIZED))
            for (note in listOf(dated, undated)) {
                db.execSQL("INSERT INTO notes VALUES (?, ?, ?, ?, ?, ?, ?)", arrayOf(
                    note.id, NoteCodec.encode(note), note.categoryId, note.schedule?.start?.toString(),
                    note.schedule?.end?.toString(), note.deletedAt, note.updatedAt
                ))
            }
            db.version = 1
        }

        assertEquals(2, repo.readableDatabase.version)
        assertEquals(listOf(category.id, NOTE_UNCATEGORIZED), repo.categories().map { it.id })
        assertEquals(listOf(dated), repo.notes(includeTrash = true))
        assertEquals(listOf(undated), repo.ordinaryNotes(includeTrash = true))
        assertTrue(repo.folders().isEmpty())
        val folder = NoteFolder(name = "지난 메모")
        repo.saveFolder(folder)
        repo.save(undated.copy(folderId = folder.id))
        assertEquals(folder.id, repo.get(undated.id)?.folderId)
    }
    @Test fun trashingAndRestoringAFolderPreservesHierarchyAndIndependentTrash() {
        val root = NoteFolder(id = "root", name = "아이디어")
        val folder = NoteFolder(id = "folder", name = "일지", parentId = root.id)
        val child = NoteFolder(id = "child", name = "기록", parentId = folder.id)
        val hiddenChild = NoteFolder(id = "hidden-child", name = "먼저 버린 폴더", parentId = folder.id)
        listOf(root, folder, child, hiddenChild).forEach(repo::saveFolder)
        val active = Note(title = "활성", body = "본문", updatedAt = 15, folderId = root.id, isFavorite = true)
        val trashed = Note(title = "삭제", folderId = folder.id).trash(10)
        val nested = Note(title = "하위 폴더 메모", updatedAt = 14, folderId = child.id)
        val hidden = Note(title = "먼저 버린 폴더의 메모", folderId = hiddenChild.id)
        val calendar = Note(title = "일정", schedule = NoteSchedule(day))
        listOf(active, trashed, nested, hidden, calendar).forEach(repo::save)
        val renamed = folder.copy(name = child.name)
        repo.saveFolder(renamed)
        val moved = active.copy(folderId = folder.id)
        repo.save(moved)
        repo.trashFolder(hiddenChild.id, 20)
        repo.trashFolder(folder.id, 30)
        repo.close()
        repo = NoteRepository(context)

        assertEquals(listOf(root), repo.folders())
        assertEquals(setOf(root, renamed.copy(deletedAt = 30), child, hiddenChild.copy(deletedAt = 20)),
            repo.folders(includeTrash = true).toSet())
        assertTrue(repo.ordinaryNotes().isEmpty())
        assertEquals(setOf(moved, trashed, nested, hidden), repo.ordinaryNotes(includeTrash = true).toSet())
        repo.restoreFolder(hiddenChild.id)
        repo.setFavorite(nested.id, true)
        repo.restoreFolder(folder.id)

        assertEquals(setOf(root, renamed, child), repo.folders().toSet())
        assertEquals(listOf(moved, nested), repo.ordinaryNotes())
        assertEquals(setOf(moved, trashed, nested, hidden), repo.ordinaryNotes(includeTrash = true).toSet())
        assertEquals(listOf(calendar), repo.notes())
    }
    @Test fun folderWritesRejectMissingParentsCyclesAndDuplicateNamesWithoutChangingData() {
        val folder = NoteFolder(id = "folder", name = "Record")
        val subfolder = NoteFolder(id = "child", name = "Record", parentId = folder.id)
        repo.saveFolder(folder)
        repo.saveFolder(subfolder)

        assertThrows(IllegalArgumentException::class.java) { repo.saveFolder(folder.copy(parentId = subfolder.id)) }
        assertThrows(IllegalArgumentException::class.java) { repo.saveFolder(subfolder.copy(parentId = "missing")) }
        assertThrows(SQLiteConstraintException::class.java) { repo.saveFolder(NoteFolder(name = "record")) }
        assertThrows(SQLiteConstraintException::class.java) { repo.saveFolder(NoteFolder(name = "RECORD", parentId = folder.id)) }
        assertEquals(setOf(folder, subfolder), repo.folders().toSet())
        repo.trashFolder(folder.id, 1)
        assertThrows(SQLiteConstraintException::class.java) { repo.saveFolder(NoteFolder(name = "Record")) }
    }
    @Test fun deletingTrashedFoldersPermanentlyRemovesOnlyTheirTrees() {
        val folder = NoteFolder(id = "folder", name = "부모")
        val child = NoteFolder(id = "child", name = "기록", parentId = folder.id)
        val other = NoteFolder(id = "other", name = "둘째")
        val keep = NoteFolder(id = "keep", name = "보존")
        listOf(folder, child, other, keep).forEach(repo::saveFolder)
        val memo = Note(title = "메모", folderId = folder.id)
        val olderTrash = Note(title = "먼저 버린 메모", folderId = child.id).trash(5)
        val otherMemo = Note(title = "다른 폴더 메모", folderId = other.id)
        val saved = Note(title = "보존할 메모", folderId = keep.id)
        val separateTrash = Note(title = "개별 삭제", folderId = keep.id).trash(6)
        val calendarTrash = Note(title = "일정", schedule = NoteSchedule(day)).trash(7)
        listOf(memo, olderTrash, otherMemo, saved, separateTrash, calendarTrash).forEach(repo::save)

        repo.permanentlyDeleteFolder(folder.id)
        assertEquals(memo, repo.get(memo.id))
        repo.trashFolder(child.id, 8)
        repo.trashFolder(folder.id, 9)
        repo.permanentlyDeleteFolder(child.id)
        repo.permanentlyDeleteOrdinary(olderTrash.id)
        assertEquals(olderTrash, repo.get(olderTrash.id))
        repo.permanentlyDeleteFolder(folder.id)
        assertEquals(setOf(other, keep), repo.folders(includeTrash = true).toSet())
        assertNull(repo.get(memo.id))
        assertNull(repo.get(olderTrash.id))

        repo.trashFolder(other.id, 11)
        repo.emptyOrdinaryTrash()
        assertEquals(listOf(keep), repo.folders(includeTrash = true))
        assertEquals(listOf(saved), repo.ordinaryNotes(includeTrash = true))
        assertEquals(calendarTrash, repo.get(calendarTrash.id))
    }
    @Test fun favoritingKeepsModificationTimeAndIsLimitedToActiveOrdinaryMemos() {
        val ordinary = Note(title = "메모", updatedAt = 3)
        val active = Note(title = "다른 메모", updatedAt = 4)
        val trashed = Note(title = "삭제").trash(10)
        val calendar = Note(title = "일정", schedule = NoteSchedule(day))
        listOf(ordinary, active, trashed, calendar).forEach(repo::save)

        repo.setFavorite(ordinary.id, true)
        repo.setFavorite(trashed.id, true)
        repo.setFavorite(calendar.id, true)
        assertEquals(listOf(active, ordinary.copy(isFavorite = true)), repo.ordinaryNotes())
        assertEquals(trashed, repo.get(trashed.id))
        assertEquals(calendar, repo.get(calendar.id))
        repo.setFavorite(ordinary.id, false)
        assertEquals(ordinary, repo.get(ordinary.id))
    }
    @Test fun ordinaryTrashAndWritesStaySeparateFromCalendar() {
        val active = Note(title = "활성")
        val trashed = Note(title = "삭제").trash(10)
        val otherTrash = Note(title = "다른 삭제").trash(11)
        val calendar = Note(title = "일정", schedule = NoteSchedule(day)).trash(12)
        listOf(active, trashed, otherTrash, calendar).forEach(repo::save)
        assertThrows(SQLiteConstraintException::class.java) { repo.save(active.copy(folderId = "missing")) }
        assertThrows(SQLiteConstraintException::class.java) { repo.save(calendar.copy(schedule = null)) }

        repo.permanentlyDeleteOrdinary(active.id)
        repo.permanentlyDeleteOrdinary(calendar.id)
        repo.permanentlyDeleteOrdinary(trashed.id)
        assertNull(repo.get(trashed.id))
        assertEquals(otherTrash, repo.get(otherTrash.id))
        repo.emptyOrdinaryTrash()
        assertNull(repo.get(otherTrash.id))
        assertEquals(active, repo.get(active.id))
        assertEquals(calendar, repo.get(calendar.id))
    }
    @Test fun bulkMoveKeepsMemoIdsContentFavoritesAndTimestamps() {
        val root = NoteFolder(id = "root", name = "작업")
        val destination = NoteFolder(id = "child", name = "초안", parentId = root.id)
        listOf(root, destination).forEach(repo::saveFolder)
        val memo = Note(id = "memo", body = "내용", isFavorite = true, createdAt = 10, updatedAt = 30)
        val other = Note(id = "other", title = "제목", folderId = root.id, createdAt = 5, updatedAt = 20)
        val alreadyThere = Note(id = "there", title = "기존 메모", folderId = destination.id, updatedAt = 15)
        listOf(memo, other, alreadyThere).forEach(repo::save)

        assertTrue(repo.moveOrdinaryNotes(setOf(memo.id, other.id, alreadyThere.id), destination.id))
        repo.close()
        repo = NoteRepository(context)
        assertEquals(listOf(memo.copy(folderId = destination.id), other.copy(folderId = destination.id), alreadyThere),
            repo.ordinaryNotesInFolder(destination.id))
        assertTrue(repo.moveOrdinaryNotes(setOf(memo.id), null))
        assertEquals(listOf(memo), repo.ordinaryNotesInFolder(null))
    }
    @Test fun bulkMoveRejectsUnavailableMemosAndDestinationsWithoutPartialChanges() {
        val destination = NoteFolder(id = "destination", name = "열린 폴더")
        val hidden = NoteFolder(id = "hidden", name = "삭제할 폴더")
        val hiddenChild = NoteFolder(id = "hidden-child", name = "하위 폴더", parentId = hidden.id)
        listOf(destination, hidden, hiddenChild).forEach(repo::saveFolder)
        val memo = Note(id = "memo", title = "메모")
        val deleted = Note(id = "trashed", title = "휴지통").trash(10)
        val hiddenMemo = Note(id = "hidden-memo", title = "숨어 있는 메모", folderId = hiddenChild.id)
        val calendar = Note(id = "calendar", title = "일정", schedule = NoteSchedule(day))
        listOf(memo, deleted, hiddenMemo, calendar).forEach(repo::save)
        repo.trashFolder(hidden.id, 20)

        for (invalid in listOf(deleted.id, hiddenMemo.id, calendar.id, "missing")) {
            assertFalse(repo.moveOrdinaryNotes(setOf(memo.id, invalid), destination.id))
        }
        for (unavailable in listOf(hidden.id, hiddenChild.id, "missing")) {
            assertFalse(repo.moveOrdinaryNotes(setOf(memo.id), unavailable))
        }
        assertFalse(repo.moveOrdinaryNotes(emptySet(), destination.id))
        assertEquals(memo, repo.get(memo.id))
        assertEquals(deleted, repo.get(deleted.id))
        assertEquals(hiddenMemo, repo.get(hiddenMemo.id))
        assertEquals(calendar, repo.get(calendar.id))
        assertTrue(repo.ordinaryNotesInFolder(destination.id).isEmpty())
    }
    @Test fun bulkMoveRollsBackEarlierBatchesWhenALaterSelectionIsMissing() {
        val folder = NoteFolder(name = "폴더")
        repo.saveFolder(folder)
        val ids = (1..501).map { "memo-$it" }.toSet()
        val db = repo.writableDatabase
        db.beginTransaction()
        try {
            ids.forEach { repo.save(Note(id = it, title = it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        assertFalse(repo.moveOrdinaryNotes(ids + "missing", folder.id))
        assertTrue(repo.ordinaryNotesInFolder(folder.id).isEmpty())
        assertEquals(ids, repo.ordinaryNotesInFolder(null).map { it.id }.toSet())
        assertTrue(repo.moveOrdinaryNotes(ids, folder.id))
        assertEquals(ids, repo.ordinaryNotesInFolder(folder.id).map { it.id }.toSet())
    }
    @Test fun movingAFolderKeepsItsTreeAndRejectsCyclesAndInactiveFolders() {
        val source = NoteFolder(id = "source", name = "Record")
        val child = NoteFolder(id = "child", name = "하위 폴더", parentId = source.id)
        val destination = NoteFolder(id = "destination", name = "작업")
        val nestedDestination = NoteFolder(id = "nested", name = "초안", parentId = destination.id)
        val reserved = NoteFolder(id = "reserved", name = "record", parentId = destination.id, deletedAt = 10)
        val second = NoteFolder(id = "second", name = "RECORD (2)", parentId = destination.id)
        listOf(source, child, destination, nestedDestination, reserved, second).forEach(repo::saveFolder)
        val memo = Note(id = "memo", title = "메모", folderId = child.id)
        repo.save(memo)

        assertFalse(repo.moveFolder(source.id, source.id))
        assertFalse(repo.moveFolder(source.id, child.id))
        assertFalse(repo.moveFolder(source.id, reserved.id))
        assertFalse(repo.moveFolder(source.id, "missing"))
        assertTrue(repo.moveFolder(source.id, nestedDestination.id))
        assertEquals(setOf(source.copy(parentId = nestedDestination.id), child, destination, nestedDestination, second),
            repo.folders().toSet())
        assertEquals(memo, repo.get(memo.id))

        repo.trashFolder(destination.id, 20)
        assertFalse(repo.moveFolder(source.id, null))
        repo.restoreFolder(destination.id)
        assertTrue(repo.moveFolder(source.id, null))
        assertTrue(repo.moveFolder(source.id, null))
        assertEquals(setOf(source, child, destination, nestedDestination, reserved, second),
            repo.folders(includeTrash = true).toSet())
        assertTrue(repo.moveFolder(source.id, destination.id))
        assertEquals(setOf(source.copy(name = "Record (3)", parentId = destination.id),
            child, destination, nestedDestination, reserved, second), repo.folders(includeTrash = true).toSet())
        assertEquals(memo, repo.get(memo.id))
    }
    @Test fun automaticFolderSuffixKeepsUnicodeWholeAndReservesTheRootCalendarName() {
        val parent = NoteFolder(id = "parent", name = "하위 분류")
        val stem = "가".repeat(19)
        val name = "${stem}😀메모"
        val source = NoteFolder(id = "source", name = name, parentId = parent.id)
        val existing = NoteFolder(id = "existing", name = name)
        val calendar = NoteFolder(id = "calendar", name = "캘린더 메모", parentId = parent.id)
        listOf(parent, source, existing, calendar).forEach(repo::saveFolder)

        assertTrue(repo.moveFolder(source.id, null))
        assertTrue(repo.moveFolder(calendar.id, null))
        assertEquals(setOf(parent, existing, source.copy(name = "$stem (2)", parentId = null),
            calendar.copy(name = "캘린더 메모 (2)", parentId = null)), repo.folders().toSet())
    }
    private fun input(root: View, description: String): EditText? {
        if (root is EditText && root.contentDescription == description) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) input(root.getChildAt(i), description)?.let { return it }
        return null
    }
    @Test fun editorDoesNotCreateBlankNotesAndAutosavesTextAcrossRecreation() {
        val intent = Intent(context, NoteEditorActivity::class.java).putExtra("date", day.toString())
        val controller = Robolectric.buildActivity(NoteEditorActivity::class.java, intent).setup()
        assertTrue(repo.notes().isEmpty())
        val activity = controller.get()
        input(activity.window.decorView, "메모 제목")!!.setText("시험")
        input(activity.window.decorView, "메모 내용")!!.setText("준비물\n계산기")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
        val note = repo.notes().single()
        assertEquals("시험", note.title); assertEquals("준비물\n계산기", note.body)
        controller.recreate()
        assertEquals("시험", input(controller.get().window.decorView, "메모 제목")!!.text.toString())
        assertEquals(note, repo.get(note.id))
        controller.pause().stop().destroy()
    }
    @Test fun leavingEditorFlushesPendingTextWithoutWaitingForDebounce() {
        val intent = Intent(context, NoteEditorActivity::class.java).putExtra("date", day.toString())
        val controller = Robolectric.buildActivity(NoteEditorActivity::class.java, intent).setup()
        input(controller.get().window.decorView, "메모 제목")!!.setText("빠른 입력")
        controller.pause()
        assertEquals("빠른 입력", repo.notes().single().title)
        controller.stop().destroy()
    }
    @Test fun calendarTabAndDayDialogOpenWithExistingChecklistScreen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        fun find(root: View, predicate: (View) -> Boolean): View? {
            if (predicate(root)) return root
            if (root is ViewGroup) for (i in 0 until root.childCount) find(root.getChildAt(i), predicate)?.let { return it }
            return null
        }
        val root = controller.get().window.decorView
        val tab = find(root) { it is android.widget.TextView && it.text.toString() == "캘린더" }
        assertNotNull(tab); tab!!.performClick()
        repeat(3) {
            root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(740, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 360, 740)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertNotNull(find(root) { it is android.widget.TextView && it.text.toString() == "오늘" })
        val today = LocalDate.now()
        val label = "${today.year}년 ${NoteUi(controller.get()).date(today)}"
        val cell = find(root) { it.contentDescription?.toString() == label }
        assertNotNull(cell); cell!!.performClick()
        assertNotNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
        controller.pause().stop().destroy()
    }

}
