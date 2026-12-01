package com.adastra.focuswallpaper

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OrdinaryNoteEditorTest {
    private lateinit var context: Context
    private lateinit var repo: NoteRepository

    @Before fun openDatabase() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase("notes.db")
        repo = NoteRepository(context)
    }

    @After fun closeDatabase() {
        repo.close()
        context.deleteDatabase("notes.db")
    }

    private fun find(root: View, predicate: (View) -> Boolean): View? {
        if (predicate(root)) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) find(root.getChildAt(i), predicate)?.let { return it }
        }
        return null
    }

    private fun control(root: View, description: String): View =
        requireNotNull(find(root) { it.contentDescription == description })

    @Test fun bodyOnlyMemoAutosavesInFolderAndReopensWithoutCalendarControls() {
        val parent = NoteFolder(id = "research", name = "조사")
        val folder = NoteFolder(id = "ideas", name = "생각", parentId = parent.id)
        repo.saveFolder(parent)
        repo.saveFolder(folder)
        repo.saveFolder(NoteFolder(id = "home-ideas", name = "생각"))
        val intent = NoteEditorActivity.ordinaryIntent(context, folderId = folder.id)
        val controller = Robolectric.buildActivity(NoteEditorActivity::class.java, intent).setup()
        val root = controller.get().window.decorView
        assertTrue(repo.ordinaryNotes().isEmpty())
        assertNull(find(root) { it.contentDescription?.startsWith("날짜·시간·기간") == true })
        assertNull(find(root) { it.contentDescription == "이 분류 전체의 색상 변경" })
        control(root, "메모 폴더, 조사 › 생각").performClick()
        val picker = ShadowAlertDialog.getLatestAlertDialog()
        val list = picker.listView
        val labels = (0 until list.count).map { list.getItemAtPosition(it).toString() }
        assertTrue("생각" in labels)
        assertEquals("조사 › 생각", labels[list.checkedItemPosition])
        picker.dismiss()

        (control(root, "메모 내용") as EditText).setText("잊지 않고 적어둘 내용")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))
        val memo = repo.ordinaryNotes().single()
        assertEquals(folder.id, memo.folderId)
        assertEquals("잊지 않고 적어둘 내용", memo.displayTitle)
        assertNull(memo.schedule)
        assertTrue(repo.notes().isEmpty())

        controller.recreate()
        val recreated = controller.get().window.decorView
        control(recreated, "메모 폴더, 조사 › 생각")
        assertEquals(memo.body, (control(recreated, "메모 내용") as EditText).text.toString())
        assertEquals(memo, repo.ordinaryNotes().single())
        controller.pause().stop().destroy()
    }

    @Test fun movingToUnfiledAndTrashingKeepsEditsMadeBeforeAutosave() {
        val folder = NoteFolder(id = "ideas", name = "생각")
        repo.saveFolder(folder)
        val memo = Note(title = "임시 메모", folderId = folder.id)
        repo.save(memo)
        val intent = NoteEditorActivity.ordinaryIntent(context, noteId = memo.id)
        val controller = Robolectric.buildActivity(NoteEditorActivity::class.java, intent).setup()
        val root = controller.get().window.decorView
        control(root, "메모 폴더, 생각").performClick()
        val picker = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(picker.listView.performItemClick(null, 0, 0L))
        control(root, "메모 폴더, 미분류")
        repo.setFavorite(memo.id, true)
        (control(root, "메모 내용") as EditText).setText("방금 입력한 내용")
        control(root, "메모를 휴지통으로 이동").performClick()

        assertTrue(repo.ordinaryNotes().isEmpty())
        val trashed = repo.ordinaryNotes(includeTrash = true).single()
        assertEquals(memo.id, trashed.id)
        assertEquals("방금 입력한 내용", trashed.body)
        assertNull(trashed.folderId)
        assertTrue(trashed.isFavorite)
        assertTrue(trashed.deletedAt > 0)
        controller.pause().stop().destroy()
    }

    @Test fun pendingEditsCannotMoveMemoOutOfTrashedAncestor() {
        val parent = NoteFolder(id = "work", name = "작업")
        val child = NoteFolder(id = "drafts", name = "초안", parentId = parent.id)
        repo.saveFolder(parent)
        repo.saveFolder(child)
        val memo = Note(title = "복원할 메모", folderId = child.id, isFavorite = true)
        repo.save(memo)
        val intent = NoteEditorActivity.ordinaryIntent(context, noteId = memo.id)
        val controller = Robolectric.buildActivity(NoteEditorActivity::class.java, intent).setup()
        val root = controller.get().window.decorView
        control(root, "메모 폴더, 작업 › 초안").performClick()
        assertTrue(ShadowAlertDialog.getLatestAlertDialog().listView.performItemClick(null, 0, 0L))
        repo.trashFolder(parent.id, 25L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350))

        assertTrue(controller.get().isFinishing)
        assertEquals(memo, repo.get(memo.id))
        assertTrue(repo.ordinaryNotes().isEmpty())
        repo.restoreFolder(parent.id)
        assertEquals(memo, repo.ordinaryNotes().single())
        controller.pause().stop().destroy()
    }
}
