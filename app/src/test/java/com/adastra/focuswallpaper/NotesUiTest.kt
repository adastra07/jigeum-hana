package com.adastra.focuswallpaper

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h740dp-mdpi")
class NotesUiTest {
    private fun tagged(root: View, tag: String): View =
        requireNotNull(root.findViewWithTag<View>(tag)) { "Missing control: $tag" }

    private fun withRepository(context: Context, action: (NoteRepository) -> Unit) {
        val repository = NoteRepository(context)
        try { action(repository) } finally { repository.close() }
    }

    private fun rowOrder(root: View, memoId: String): List<String> {
        val parent = tagged(root, "notes:row:$memoId").parent as ViewGroup
        return (0 until parent.childCount).mapNotNull { index ->
            (parent.getChildAt(index).tag as? String)
                ?.takeIf { it.startsWith("notes:row:") }
                ?.removePrefix("notes:row:")
        }
    }

    private fun dialogLabels(dialog: AlertDialog): List<String> =
        (0 until dialog.listView.count).map { dialog.listView.getItemAtPosition(it).toString() }

    private fun chooseDialogItem(dialog: AlertDialog, label: String) {
        val index = dialogLabels(dialog).indexOf(label)
        assertTrue("Missing dialog item: $label", index >= 0)
        assertTrue(dialog.listView.performItemClick(null, index, index.toLong()))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun searchRecent(root: View, query: String, fromKeyboard: Boolean = false) {
        tagged(root, "notes:search").performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        val input = tagged(dialog.window!!.decorView, "notes:search-input") as EditText
        input.setText(query)
        if (fromKeyboard) {
            input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        } else {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
    }

    @Test fun recentSearchMatchesTitlesAndFullBodiesAcrossActiveFolders() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        withRepository(activity) { repo ->
            val folder = NoteFolder(id = "work", name = "프로젝트")
            val trashedFolder = NoteFolder(id = "trashed", name = "이전 프로젝트", deletedAt = 9)
            repo.saveFolder(folder)
            repo.saveFolder(trashedFolder)
            listOf(
                Note(id = "title", title = "Apollo 계획", updatedAt = 30),
                Note(id = "body", title = "회의", body = "앞부분".repeat(80) + " APOLLO", updatedAt = 20,
                    folderId = folder.id, isFavorite = true),
                Note(id = "other", title = "일반 메모", updatedAt = 40),
                Note(id = "removed", title = "Apollo", deletedAt = 5),
                Note(id = "hidden", title = "Apollo", folderId = trashedFolder.id),
                Note(id = "dated", title = "Apollo", schedule = NoteSchedule(LocalDate.of(2026, 12, 1)))
            ).forEach { repo.save(it) }

            tagged(root, "nav:notes").performClick()
            searchRecent(root, "  apollo  ", fromKeyboard = true)
            assertEquals(listOf("body", "title"), rowOrder(root, "body"))
            assertEquals("apollo", (tagged(root, "notes:search-query") as TextView).text.toString())
            tagged(root, "notes:memo:body").performClick()
            assertEquals("body", shadowOf(activity).nextStartedActivity.getStringExtra("noteId"))

            searchRecent(root, "찾을 수 없는 내용")
            assertEquals("검색 결과가 없습니다", (tagged(root, "notes:empty") as TextView).text.toString())
            tagged(root, "notes:search-clear").performClick()
            assertEquals(listOf("body", "other", "title"), rowOrder(root, "other"))
        }
        controller.pause().stop().destroy()
    }

    @Test fun recentSearchStaysOnRecentThroughSelectionAndRecreation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        var root = activity.window.decorView
        Store(activity).showCalendarInNotes = true
        withRepository(activity) { repo ->
            repo.save(Note(id = "match", title = "회의 메모"))
            repo.save(Note(id = "other", title = "독서 기록"))
        }
        tagged(root, "nav:notes").performClick()
        searchRecent(root, "회의")
        controller.recreate()
        root = controller.get().window.decorView
        assertEquals(listOf("match"), rowOrder(root, "match"))

        tagged(root, "notes:select").performClick()
        assertTrue(tagged(root, "notes:checked:match").performClick())
        assertNull(root.findViewWithTag<View>("notes:checked:other"))
        tagged(root, "notes:selection-cancel").performClick()
        assertEquals(listOf("match"), rowOrder(root, "match"))

        tagged(root, "notes:view:folders").performClick()
        assertNull(root.findViewWithTag<View>("notes:search"))
        tagged(root, "notes:calendar-folder").performClick()
        assertNull(root.findViewWithTag<View>("notes:search"))
        tagged(root, "notes:view:recent").performClick()
        assertNull(root.findViewWithTag<View>("notes:search-query"))
        tagged(root, "notes:memo:other")
        controller.pause().stop().destroy()
    }

    @Test fun favoritesStayAboveNewerMemosInRecentAndUnpinningRestoresDateOrder() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val older = Note(id = "older", title = "이전 메모", updatedAt = 100)
        val newer = Note(id = "newer", title = "최근 메모", updatedAt = 200)
        withRepository(activity) { repo ->
            repo.save(older)
            repo.save(newer)
            val root = activity.window.decorView
            tagged(root, "nav:notes").performClick()

            assertTrue(tagged(root, "notes:view:recent").isSelected)
            assertEquals(listOf(newer.id, older.id), rowOrder(root, older.id))
            tagged(root, "notes:favorite:${older.id}").performClick()
            assertEquals(listOf(older.id, newer.id), rowOrder(root, older.id))
            assertTrue(tagged(root, "notes:favorite:${older.id}").isSelected)
            assertEquals(older.copy(isFavorite = true), repo.get(older.id))

            tagged(root, "notes:favorite:${older.id}").performClick()
            assertEquals(listOf(newer.id, older.id), rowOrder(root, older.id))
            assertEquals(older, repo.get(older.id))
        }
        controller.pause().stop().destroy()
    }

    @Test fun calendarFolderIsOffByDefaultAndItsMemoOpensTheOriginalCalendarEntry() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        val schedule = NoteSchedule(LocalDate.of(2026, 12, 1))
        val calendarMemo = Note(id = "dated", title = "캘린더 원본", schedule = schedule)
        withRepository(activity) { repo ->
            repo.save(calendarMemo)
            tagged(root, "nav:notes").performClick()
            assertNull(root.findViewWithTag<View>("notes:memo:${calendarMemo.id}"))
            tagged(root, "notes:view:folders").performClick()
            assertNull(root.findViewWithTag<View>("notes:calendar-folder"))

            tagged(root, "nav:settings").performClick()
            tagged(root, "settings:other-toggle").performClick()
            tagged(root, "settings:calendar-in-notes").performClick()
            assertTrue(Store(activity).showCalendarInNotes)
            tagged(root, "nav:notes").performClick()
            tagged(root, "notes:calendar-folder").performClick()
            assertNull(root.findViewWithTag<View>("notes:favorite:${calendarMemo.id}"))
            tagged(root, "notes:memo:${calendarMemo.id}").performClick()

            val intent = shadowOf(activity).nextStartedActivity
            assertEquals(NoteEditorActivity::class.java.name, intent.component?.className)
            assertEquals(calendarMemo.id, intent.getStringExtra("noteId"))
            assertFalse(intent.getBooleanExtra("ordinaryNote", false))
            assertEquals(listOf(calendarMemo), repo.notes())
            assertTrue(repo.ordinaryNotes().isEmpty())
        }
        controller.pause().stop().destroy()
    }

    @Test fun notesStartInRecentByDefaultAndUseTheSavedFolderViewOnRelaunch() {
        var controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        var root = controller.get().window.decorView
        tagged(root, "nav:notes").performClick()
        assertTrue(tagged(root, "notes:view:recent").isSelected)

        tagged(root, "nav:settings").performClick()
        tagged(root, "settings:other-toggle").performClick()
        tagged(root, "settings:notes-start:folders").performClick()
        controller.pause().stop().destroy()

        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        root = controller.get().window.decorView
        tagged(root, "nav:notes").performClick()
        assertTrue(tagged(root, "notes:view:folders").isSelected)
        tagged(root, "notes:add-folder")

        tagged(root, "notes:view:recent").performClick()
        tagged(root, "nav:calendar").performClick()
        tagged(root, "nav:notes").performClick()
        assertTrue(tagged(root, "notes:view:recent").isSelected)
        controller.pause().stop().destroy()
    }

    @Test fun folderTrashRestoresTheSameHierarchyAndMemo() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        val folder = NoteFolder(id = "parent", name = "프로젝트")
        val child = NoteFolder(id = "child", name = "회의", parentId = folder.id)
        val memo = Note(id = "memo", title = "회의 메모", folderId = child.id)
        withRepository(activity) { repo ->
            repo.saveFolder(folder)
            repo.saveFolder(child)
            repo.save(memo)

            tagged(root, "nav:notes").performClick()
            tagged(root, "notes:view:folders").performClick()
            tagged(root, "notes:folder:${folder.id}").performClick()
            tagged(root, "notes:folder:${child.id}").performClick()
            tagged(root, "notes:memo:${memo.id}")
            tagged(root, "notes:add-memo").performClick()
            val draftIntent = shadowOf(activity).nextStartedActivity
            assertEquals(child.id, draftIntent.getStringExtra("folderId"))

            tagged(root, "notes:up").performClick()
            tagged(root, "notes:up").performClick()
            tagged(root, "notes:folder:${folder.id}:menu").performClick()
            ShadowAlertDialog.getLatestAlertDialog().listView.performItemClick(null, 1, 1)
            shadowOf(Looper.getMainLooper()).idle()
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(root.findViewWithTag<View>("notes:folder:${folder.id}"))

            tagged(root, "nav:trash").performClick()
            tagged(root, "trash:filter:notes").performClick()
            assertEquals(folder.name, (tagged(root, "trash:title:0") as TextView).text.toString())
            assertNull(root.findViewWithTag<View>("trash:title:1"))
            tagged(root, "trash:restore:0").performClick()
            assertEquals(listOf(memo), repo.ordinaryNotesInFolder(child.id))

            tagged(root, "nav:notes").performClick()
            tagged(root, "notes:folder:${folder.id}").performClick()
            tagged(root, "notes:folder:${child.id}").performClick()
            tagged(root, "notes:memo:${memo.id}")
        }
        controller.pause().stop().destroy()
    }

    @Test fun selectionButtonAndLongPressEnableMovingTwoMemosWithoutChangingTheirRecords() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        val source = NoteFolder(id = "source", name = "작업")
        val archive = NoteFolder(id = "archive", name = "보관")
        val destination = NoteFolder(id = "destination", name = "완료", parentId = archive.id)
        val first = Note(id = "first", title = "첫 메모", body = "첫 내용", folderId = source.id, updatedAt = 100, isFavorite = true)
        val second = Note(id = "second", title = "둘째 메모", body = "둘째 내용", updatedAt = 200)
        val untouched = Note(id = "untouched", title = "유지할 메모", folderId = source.id, updatedAt = 300)
        withRepository(activity) { repo ->
            listOf(source, archive, destination).forEach(repo::saveFolder)
            listOf(first, second, untouched).forEach(repo::save)
            tagged(root, "nav:notes").performClick()
            val before = rowOrder(root, first.id)

            tagged(root, "notes:select").performClick()
            assertFalse(tagged(root, "notes:selection-move").isEnabled)
            assertFalse((tagged(root, "notes:checked:${first.id}") as CheckBox).isChecked)
            tagged(root, "notes:selection-cancel").performClick()
            assertNull(root.findViewWithTag<View>("notes:checked:${first.id}"))

            assertTrue(tagged(root, "notes:memo:${first.id}").performLongClick())
            assertTrue((tagged(root, "notes:checked:${first.id}") as CheckBox).isChecked)
            tagged(root, "notes:checked:${second.id}").performClick()
            assertTrue((tagged(root, "notes:checked:${second.id}") as CheckBox).isChecked)
            tagged(root, "notes:selection-move").performClick()
            val picker = ShadowAlertDialog.getLatestAlertDialog()
            chooseDialogItem(picker, "보관 › 완료")
            picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(listOf(second.copy(folderId = destination.id), first.copy(folderId = destination.id)),
                repo.ordinaryNotesInFolder(destination.id))
            assertEquals(listOf(untouched), repo.ordinaryNotesInFolder(source.id))
            assertEquals(before, rowOrder(root, first.id))
            assertNull(root.findViewWithTag<View>("notes:checked:${first.id}"))
            tagged(root, "notes:select")
        }
        controller.pause().stop().destroy()
    }

    @Test fun folderMoveExcludesItsOwnSubtreeAndNumbersAConflictingName() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        val source = NoteFolder(id = "source", name = "프로젝트")
        val child = NoteFolder(id = "child", name = "회의", parentId = source.id)
        val destination = NoteFolder(id = "destination", name = "보관")
        val duplicate = NoteFolder(id = "duplicate", name = source.name, parentId = destination.id)
        val numbered = NoteFolder(id = "numbered", name = "${source.name} (2)", parentId = destination.id)
        val memo = Note(id = "memo", title = "회의 결과", folderId = child.id)
        withRepository(activity) { repo ->
            listOf(source, child, destination, duplicate, numbered).forEach(repo::saveFolder)
            repo.save(memo)
            tagged(root, "nav:notes").performClick()
            tagged(root, "notes:view:folders").performClick()
            tagged(root, "notes:folder:${source.id}:menu").performClick()
            chooseDialogItem(ShadowAlertDialog.getLatestAlertDialog(), "폴더 이동")
            val picker = ShadowAlertDialog.getLatestAlertDialog()
            assertFalse("프로젝트" in dialogLabels(picker))
            assertFalse("프로젝트 › 회의" in dialogLabels(picker))
            chooseDialogItem(picker, "보관")
            picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(source.copy(name = "프로젝트 (3)", parentId = destination.id),
                repo.folders().single { it.id == source.id })
            assertEquals(child, repo.folders().single { it.id == child.id })
            assertEquals(listOf(memo), repo.ordinaryNotesInFolder(child.id))
            assertNull(root.findViewWithTag<View>("notes:folder:${source.id}"))
            tagged(root, "notes:folder:${destination.id}").performClick()
            tagged(root, "notes:folder:${source.id}").performClick()
            tagged(root, "notes:folder:${child.id}").performClick()
            tagged(root, "notes:memo:${memo.id}")
        }
        controller.pause().stop().destroy()
    }
}
