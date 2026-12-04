package com.adastra.focuswallpaper

import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h740dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChecklistAndHeaderTest {
    private fun find(view: View, predicate: (View)->Boolean): View? {
        if(predicate(view))return view
        if(view is ViewGroup)for(i in 0 until view.childCount)find(view.getChildAt(i),predicate)?.let {return it}
        return null
    }
    private fun tag(view: View,name: String)=find(view){it.tag==name}!!
    private fun measure(view: View) {repeat(3){view.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(740,View.MeasureSpec.EXACTLY));view.layout(0,0,360,740);shadowOf(Looper.getMainLooper()).idle()}}
    private fun labels(root: View): List<String> {
        return listOf("tasks:pinned-card", "tasks:main-card").flatMap { cardTag ->
            val card = find(root) { it.tag == cardTag } as? ViewGroup ?: return@flatMap emptyList()
            (0 until card.childCount).mapNotNull { ((card.getChildAt(it) as? ViewGroup)?.getChildAt(1) as? TextView)?.text?.toString() }
        }
    }
    private fun preview(view: View,name: String) {
        val bitmap=android.graphics.Bitmap.createBitmap(360,740,android.graphics.Bitmap.Config.ARGB_8888);view.draw(android.graphics.Canvas(bitmap))
        val file=File("build/reports/ui/$name.png");file.parentFile!!.mkdirs();file.outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
    }
    @Test fun multilineCheckboxAlignsWithFirstTitleLineAndPinStaysBesideDelete() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val store = Store(activity)
        store.saveTasks(listOf(Task("other", "다른 할 일"), Task("multi", "첫 줄\n둘째 줄\n셋째 줄\n넷째 줄")))
        val root = activity.window.decorView
        tag(root, "nav:calendar").performClick()
        tag(root, "nav:tasks").performClick()
        measure(root)
        val title = tag(root, "tasks:title:multi") as TextView
        val checkbox = tag(root, "tasks:check:multi")
        val firstLineCenter = title.top + title.totalPaddingTop + title.layout.getLineBottom(0) / 2
        assertEquals(0f, (checkbox.top + checkbox.height / 2 - firstLineCenter).toFloat(), 1f)
        assertTrue(title.height > checkbox.height)
        val pin = tag(root, "tasks:pin:multi")
        val taskRow = pin.parent as ViewGroup
        assertEquals("×", (taskRow.getChildAt(taskRow.indexOfChild(pin) + 1) as TextView).text.toString())
        assertNull(find(root) { it.tag == "tasks:pinned-card" })
        pin.performClick()
        measure(root)
        assertTrue(store.tasks().first { it.id == "multi" }.isPinned)
        assertEquals(listOf(title.text.toString(), "다른 할 일"), labels(root))
        val pinnedCard = tag(root, "tasks:pinned-card")
        assertEquals(android.graphics.Color.WHITE, (pinnedCard.background as GradientDrawable).color!!.defaultColor)
        assertTrue(pinnedCard.bottom < tag(root, "tasks:main-card").top)
        tag(root, "tasks:pin:other").performClick()
        assertEquals(listOf("다른 할 일", title.text.toString()), labels(root))
        assertEquals("일반 할 일이 없습니다", ((tag(root, "tasks:main-card") as ViewGroup).getChildAt(0) as TextView).text.toString())
        tag(root, "tasks:pin:other").performClick()
        tag(root, "tasks:pin:multi").performClick()
        assertFalse(store.tasks().first { it.id == "multi" }.isPinned)
        assertNull(find(root) { it.tag == "tasks:pinned-card" })
        controller.pause().stop().destroy()
    }

    @Test fun listStripAndEditorSupplyNewTaskTemplate() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val store = Store(activity)
        store.saveCategories(store.categories() + TaskCategory("work", "공부"))
        val root = activity.window.decorView
        tag(root, "nav:calendar").performClick()
        tag(root, "nav:tasks").performClick()
        tag(root, "tasks:category:work").performClick()
        assertEquals("work", store.category)
        assertTrue(tag(root, "tasks:category:work").isSelected)
        tag(root, "tasks:category:work").performLongClick()
        tag(ShadowAlertDialog.getLatestAlertDialog().window!!.decorView, "tasks:list-edit").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val editor = ShadowAlertDialog.getLatestAlertDialog()
        (tag(editor.window!!.decorView, "tasks:list-template") as EditText).setText("복습\n정리")
        editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("복습\n정리", store.categories().single { it.id == "work" }.template)
        find(root) { it is TextView && it.text == "+ 할 일 추가" }!!.performClick()
        val draft = ShadowAlertDialog.getLatestAlertDialog()
        val field = find(draft.window!!.decorView) { it is EditText && it.contentDescription == "할 일 내용" } as EditText
        assertEquals("복습\n정리", field.text.toString())
        draft.dismiss()
        assertTrue(store.tasks().isEmpty())
        controller.pause().stop().destroy()
    }

    @Test fun presetButtonAddsAndRenamesOnLongPressAndCyclesIndependentChecklistsOnTap() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val store = Store(activity)
        val root = activity.window.decorView
        val work = TaskCategory("work", "업무")
        val task = Task("todo", "기존 할 일", categoryId = work.id)
        store.saveCategories(store.categories() + work)
        store.saveTasks(listOf(task))
        store.category = work.id
        store.selected = task.id
        tag(root, "nav:calendar").performClick()
        tag(root, "nav:tasks").performClick()

        fun editPreset(menuIndex: Int, text: String) {
            tag(root, "tasks:preset-cycle").performLongClick()
            ShadowAlertDialog.getLatestAlertDialog().listView.performItemClick(null, menuIndex, menuIndex.toLong())
            shadowOf(Looper.getMainLooper()).idle()
            val editor = ShadowAlertDialog.getLatestAlertDialog()
            (tag(editor.window!!.decorView, "tasks:preset-title") as EditText).setText(text)
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
        }

        editPreset(1, "일상")
        assertEquals("일상", (tag(root, "page:heading") as TextView).text.toString())
        editPreset(0, "공부")
        val study = store.activeChecklistPreset()
        assertEquals("공부", (tag(root, "page:heading") as TextView).text.toString())
        assertEquals(listOf(study.defaultCategoryId), store.checklistCategories().map { it.id })
        assertNull(find(root) { it.tag == "tasks:title:todo" || it.tag == "tasks:category:work" })
        assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing)

        tag(root, "tasks:preset-cycle").performClick()
        assertEquals("일상", (tag(root, "page:heading") as TextView).text.toString())
        assertEquals(work.id, store.category)
        assertEquals(listOf(task.text), labels(root))
        assertEquals(task.id, store.selected)
        tag(root, "tasks:preset-cycle").performClick()
        assertEquals(study.defaultCategoryId, store.category)
        controller.recreate()
        assertEquals(study.id, Store(controller.get()).activeChecklistPreset().id)
        controller.pause().stop().destroy()
    }

    @Test fun movingDefaultListKeepsItsTasksAndRecreatesSourceDefault() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val store = Store(activity)
        val source = store.activeChecklistPreset()
        val list = store.checklistCategories().single().copy(template = "새 할 일")
        store.saveCategories(listOf(list))
        val task = Task("moving", "옮길 일", categoryId = list.id, isPinned = true, stopwatchMs = 55)
        store.saveTasks(listOf(task))
        assertTrue(store.addChecklistPreset("업무"))
        val target = store.activeChecklistPreset()
        assertTrue(store.selectChecklistPreset(source.id))
        val root = activity.window.decorView
        tag(root, "nav:calendar").performClick()
        tag(root, "nav:tasks").performClick()
        tag(root, "tasks:category:${list.id}").performLongClick()
        tag(ShadowAlertDialog.getLatestAlertDialog().window!!.decorView, "tasks:list-move").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val picker = ShadowAlertDialog.getLatestAlertDialog()
        val move = picker.getButton(AlertDialog.BUTTON_POSITIVE)
        assertFalse(move.isEnabled)
        picker.listView.performItemClick(null, 0, 0)
        move.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(source.id, store.activeChecklistPreset().id)
        val replacement = store.checklistCategories().single()
        assertNotEquals(list.id, replacement.id)
        assertEquals("할 일", replacement.name)
        assertEquals("", replacement.template)
        assertEquals(replacement.id, store.category)
        assertEquals(replacement.id, store.activeChecklistPreset().defaultCategoryId)
        assertEquals(listOf(task), store.tasks())
        assertNull(find(root) { it.tag == "tasks:title:moving" })
        tag(root, "tasks:preset-cycle").performClick()
        assertEquals(target.defaultCategoryId, store.category)
        assertEquals(list.copy(name = "할 일 (2)", presetId = target.id), store.checklistCategories().last())
        tag(root, "tasks:category:${list.id}").performClick()
        assertEquals(listOf(task.text), labels(root))
        controller.pause().stop().destroy()
    }

    @Test fun deletingDefaultListMakesTheFirstRemainingListDefaultAndKeepsTasks() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val store = Store(activity)
        val replacement = TaskCategory("work", "업무", "업무 템플릿")
        val later = TaskCategory("home", "집")
        store.saveCategories(store.categories() + replacement + later)
        val task = Task("kept", "남길 할 일", done = true, stopwatch = true, stopwatchMs = 55, isPinned = true)
        val trashed = Task("trashed", "삭제했던 할 일", deletedAt = 10)
        store.saveTasks(listOf(task, trashed))
        val root = activity.window.decorView
        tag(root, "nav:calendar").performClick()
        tag(root, "nav:tasks").performClick()

        fun deleteDialog(): AlertDialog {
            tag(root, "tasks:category:$DEFAULT_CATEGORY").performLongClick()
            tag(ShadowAlertDialog.getLatestAlertDialog().window!!.decorView, "tasks:list-delete").performClick()
            return ShadowAlertDialog.getLatestAlertDialog()
        }

        val confirm = deleteDialog()
        assertTrue(confirm.findViewById<TextView>(android.R.id.message).text.contains("새 기본 목록은 ‘업무’입니다"))
        confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertEquals(DEFAULT_CATEGORY, store.activeChecklistPreset().defaultCategoryId)
        deleteDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(replacement.id, store.activeChecklistPreset().defaultCategoryId)
        assertEquals(replacement.id, store.activeChecklistPreset().lastCategoryId)
        assertEquals(replacement.id, store.category)
        assertEquals(listOf(replacement, later), store.checklistCategories())
        assertEquals(listOf(task.copy(categoryId = replacement.id), trashed.copy(categoryId = replacement.id)), store.tasks())
        assertNull(find(root) { it.tag == "tasks:category:$DEFAULT_CATEGORY" })
        assertEquals(listOf(task.text), labels(root))
        controller.pause().stop().destroy()
    }

    @Test fun taskEditorStoresTheRoutineAndNextLaunchClearsAnOverdueCheck() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val store = Store(activity)
        val task = Task("routine", "반복하는 일", done = true, isPinned = true, stopwatch = true, stopwatchMs = 55)
        store.saveTasks(listOf(task))
        val root = activity.window.decorView
        tag(root, "nav:calendar").performClick()
        tag(root, "nav:tasks").performClick()
        tag(root, "tasks:title:routine").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val editor = ShadowAlertDialog.getLatestAlertDialog()
        val dialogRoot = editor.window!!.decorView
        tag(dialogRoot, "tasks:routine-toggle").performClick()
        (tag(dialogRoot, "tasks:routine-period") as Spinner).setSelection(RoutinePeriod.MONTHLY.ordinal)
        shadowOf(Looper.getMainLooper()).idle()
        (tag(dialogRoot, "tasks:routine-monthly") as EditText).setText("31")
        tag(dialogRoot, "tasks:routine-skip-month").performClick()
        editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val saved = store.tasks().single()
        val today = LocalDate.now()
        val expected = TaskRoutine(RoutinePeriod.MONTHLY, 31, today, skipShortMonths = true)
        assertEquals(expected, saved.routine)
        assertEquals(expected.nextAfter(today), saved.routineResetOn)
        store.saveTasks(listOf(saved.copy(routineResetOn = today.minusDays(1))))
        controller.recreate()
        assertEquals(saved.copy(done = false, completedAt = 0, routineResetOn = null), store.tasks().single())
        controller.pause().stop().destroy()
    }
    @Test fun checkboxMovesToEndReturnsToItsPositionAndSwitchCanDisableIt() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup();val activity=controller.get();val store=Store(activity)
        store.saveTasks(listOf(Task("a","A"),Task("b","B"),Task("c","C")))
        val root=activity.window.decorView;tag(root,"nav:settings").performClick();tag(root,"nav:tasks").performClick();measure(root)
        fun check(title:String){(find(root){it is CheckBox && it.contentDescription=="$title 완료 여부"} as CheckBox).performClick();measure(root)}
        check("C");check("B");assertEquals(listOf("A","C","B"),labels(root))
        assertEquals(listOf("a","b","c"),Store(activity).tasks().map {it.id})
        preview(root,"checklist-completed-bottom")
        check("B");assertEquals(listOf("A","B","C"),labels(root))
        tag(root,"nav:settings").performClick();tag(root,"settings:other-toggle").performClick()
        val toggle=tag(root,"settings:completed-last") as Switch;assertTrue(toggle.isChecked);toggle.performClick();assertFalse(Store(activity).completedTasksLast)
        tag(root,"nav:tasks").performClick();check("A");assertEquals(listOf("A","B","C"),labels(root))
        controller.pause().stop().destroy()
    }
    @Test fun addButtonsHaveSameRoundedSquareGeometryAndStillOpenTheirEditors() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup();val activity=controller.get();val root=activity.window.decorView;measure(root)
        val taskAdd=tag(root,"tasks:category-add");assertEquals(taskAdd.width,taskAdd.height);assertTrue(taskAdd.width in 36..44)
        val taskShape=(taskAdd.background as RippleDrawable).getDrawable(0) as GradientDrawable;assertTrue(taskShape.cornerRadius>0)
        val size=taskAdd.width;taskAdd.performClick();shadowOf(Looper.getMainLooper()).idle();assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        ShadowAlertDialog.getLatestAlertDialog().dismiss();shadowOf(Looper.getMainLooper()).idle()
        tag(root,"nav:calendar").performClick();measure(root)
        val calendarAdd=tag(root,"calendar:category-add");assertEquals(size,calendarAdd.width);assertEquals(size,calendarAdd.height)
        val calendarShape=(calendarAdd.background as RippleDrawable).getDrawable(0) as GradientDrawable;assertEquals(taskShape.cornerRadius,calendarShape.cornerRadius,0f)
        calendarAdd.performClick();shadowOf(Looper.getMainLooper()).idle();assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        ShadowAlertDialog.getLatestAlertDialog().dismiss();shadowOf(Looper.getMainLooper()).idle();controller.pause().stop().destroy()
    }
    @Test fun todayIsFilledSquareAndSearchHasSpacingAndRightInset() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup();val root=controller.get().window.decorView
        tag(root,"nav:calendar").performClick();measure(root)
        val today=tag(root,"calendar:today");val search=tag(root,"calendar:search");val header=tag(root,"calendar:header")
        assertEquals(today.width,today.height)
        val shape=(today.background as RippleDrawable).getDrawable(0) as GradientDrawable
        assertEquals(NoteUi(controller.get()).soft,shape.color!!.defaultColor)
        assertEquals(8,search.left-today.right);assertTrue(header.width-search.right>=10)
        val location=IntArray(2);search.getLocationOnScreen(location);assertTrue(360-location[0]-search.width>=26)
        today.performClick();shadowOf(Looper.getMainLooper()).idle();measure(root)
        assertEquals(java.time.YearMonth.now(),(find(root){it is CalendarMonthView} as CalendarMonthView).shownMonth)
        preview(root,"calendar-header-buttons")
        search.performClick();shadowOf(Looper.getMainLooper()).idle();assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
        ShadowAlertDialog.getLatestAlertDialog().dismiss();shadowOf(Looper.getMainLooper()).idle();controller.pause().stop().destroy()
    }
}
