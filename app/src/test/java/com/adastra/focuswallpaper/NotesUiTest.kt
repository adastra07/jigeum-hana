package com.adastra.focuswallpaper

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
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
}
