package com.adastra.focuswallpaper

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.adastra.focuswallpaper.temporary.TemporaryReminderSettings
import com.adastra.focuswallpaper.temporary.TemporaryReminders
import java.time.LocalDate

class MainActivity : Activity() {
    private val ink = Color.rgb(32, 39, 35)
    private val accent = Color.rgb(36, 90, 72)
    private val muted = Color.rgb(132, 138, 134)
    private val soft = Color.rgb(234, 239, 235)
    private val canvas = Color.rgb(247, 248, 247)
    private lateinit var store: Store
    private lateinit var noteRepository: NoteRepository
    private lateinit var calendarUi: CalendarUi
    private lateinit var notesUi: NotesUi
    private lateinit var notesSelectionToolbar: LinearLayout
    private var trashKind = "tasks"
    private lateinit var page: LinearLayout
    private lateinit var pageScroll: ScrollView
    private lateinit var pageAddButton: ImageButton
    private lateinit var heading: TextView
    private lateinit var checklistPresetButton: ImageButton
    private lateinit var timerPanel: LinearLayout
    private lateinit var focus: TextView
    private lateinit var clock: TextView
    private lateinit var restart: TextView
    private lateinit var pause: TextView
    private lateinit var navigation: LinearLayout
    private var taskCategoryOffset = 0
    private var taskReorder: TaskDragReorder? = null
    private var calendarViewport = -1
    private var calendarResizePosted = false
    private var screen = "tasks"
    private var otherSettingsExpanded = false
    private val temporaryReminderSettings by lazy { TemporaryReminderSettings(this, ::requestNotifications) }
    private var renderedSelection: String? = null
    private var routineDay: LocalDate? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wallpaperBusy = false
    private val tick = object : Runnable {
        override fun run() {
            if (!store.timer.isStopwatch && store.timer.status == "running" && store.timer.remaining(System.currentTimeMillis()) == 0L) TimerEngine.finish(this@MainActivity)
            val routinesChanged = refreshRoutineChecks()
            if (renderedSelection != store.selected || (routinesChanged && screen == "tasks")) renderPage() else updateFocus()
            handler.postDelayed(this, 500)
        }
    }
    override fun attachBaseContext(base: android.content.Context) {
        val config = android.content.res.Configuration(base.resources.configuration)
        config.fontScale *= AppearancePreferences.fontScale(Store(base).fontStep)
        super.attachBaseContext(base.createConfigurationContext(config))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = canvas; window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        store = Store(this)
        val trashedPresetIds = store.checklistPresets(includeTrash = true).filter { it.deletedAt > 0 }.mapTo(HashSet()) { it.id }
        if (focusInPresets(trashedPresetIds)) TimerEngine.clearFocus(this)
        noteRepository = NoteRepository(this)
        calendarUi = CalendarUi(this, noteRepository) { if (!isDestroyed) renderPage() }
        savedInstanceState?.getString("calendarMonth")?.let { calendarUi.month = java.time.YearMonth.parse(it) }
        savedInstanceState?.getString("calendarDate")?.let { calendarUi.selectedDate = java.time.LocalDate.parse(it) }
        val firstInProcess = (application as? JigeumApplication)?.consumeFirstMainActivity() ?: (savedInstanceState == null)
        val newSession = firstInProcess || savedInstanceState == null
        notesUi = NotesUi(this, noteRepository, store) { resetScroll ->
            if (!isDestroyed) {
                renderPage()
                if (resetScroll) pageScroll.scrollTo(0, 0)
            }
        }.apply {
            browseFolders = if (newSession) store.notesStartView == "folders" else savedInstanceState?.getBoolean("notesBrowseFolders") == true
            if (!newSession) {
                folderId = savedInstanceState?.getString("notesFolderId")
                calendarOpen = savedInstanceState?.getBoolean("notesCalendarOpen") == true
                searchQuery = savedInstanceState?.getString("notesSearchQuery").orEmpty()
                restoreSelection(savedInstanceState?.getBoolean("notesSelecting") == true,
                    savedInstanceState?.getStringArrayList("notesSelectedMemoIds").orEmpty())
            }
        }
        val checklistPreset = store.activeChecklistPreset()
        if (newSession) {
            store.category = StartupSelection.resolve(store.checklistStartMode, checklistPreset.defaultCategoryId,
                store.checklistCategories().map { it.id }, store.category)
            val calendarIds = listOf("") + noteRepository.categories()
                .filterNot { store.hideCalendarUncategorized && it.id == NOTE_UNCATEGORIZED }.map { it.id }
            calendarUi.filter = StartupSelection.resolve(store.calendarStartMode, NOTE_UNCATEGORIZED, calendarIds, store.lastCalendarCategory)
        } else calendarUi.filter = savedInstanceState?.getString("calendarFilter") ?: store.lastCalendarCategory
        trashKind = savedInstanceState?.getString("trashKind") ?: "tasks"
        screen = savedInstanceState?.getString("screen") ?: "tasks"
        otherSettingsExpanded = savedInstanceState?.getBoolean("otherSettingsExpanded") ?: false
        temporaryReminderSettings.expanded = savedInstanceState?.getBoolean("temporaryRemindersExpanded") == true
        if (store.checklistCategories().none { it.id == store.category }) store.category = checklistPreset.defaultCategoryId
        if (active() && store.timer.taskId.isEmpty()) {
            val id = store.tasks().firstOrNull { it.deletedAt == 0L && it.text == store.timer.title }?.id ?: store.selected
            store.timer = store.timer.copy(taskId = id)
        }
        val root = column().apply { setBackgroundColor(canvas) }
        setContentView(root)
        heading = text("", 26f).apply {
            tag = "page:heading"
            setTypeface(null, Typeface.BOLD); setPadding(dp(20), dp(12), dp(20), dp(8))
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        checklistPresetButton = ImageButton(this).apply {
            tag = "tasks:preset-cycle"
            setImageResource(R.drawable.ic_checklist_cycle); setColorFilter(accent)
            setPadding(dp(10), dp(10), dp(10), dp(10)); background = ripple(soft)
            tooltipText = "프리셋 전환 · 길게 눌러 편집"
            setOnClickListener { cycleChecklistPreset() }
            setOnLongClickListener { manageChecklistPreset(); true }
        }
        row(root).apply {
            addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            addView(checklistPresetButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(20) })
        }
        timerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(6), dp(4))
            background = shape(Color.WHITE, 10, Color.rgb(222, 228, 223))
        }
        root.addView(timerPanel, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), 0, dp(16), dp(12))
        })
        focus = text("", 16f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setTypeface(null, Typeface.BOLD) }
        timerPanel.addView(focus, LinearLayout.LayoutParams(0, -2, 1f))
        clock = text("", 20f, accent).apply { typeface = Typeface.MONOSPACE; setPadding(dp(8), 0, dp(6), 0) }
        timerPanel.addView(clock)
        restart = flat("") { TimerEngine.restart(this); updateFocus() }.apply {
            setPadding(dp(13), 0, dp(13), 0); contentDescription = "스탑워치 재시작"
            val icon = getDrawable(R.drawable.ic_restart)!!.mutate().apply { setTint(accent); setBounds(0, 0, dp(18), dp(18)) }
            setCompoundDrawables(icon, null, null, null)
        }
        timerPanel.addView(restart, LinearLayout.LayoutParams(dp(44), dp(44)))
        pause = flat("") { togglePause() }.apply { setPadding(dp(13), 0, dp(13), 0) }
        timerPanel.addView(pause, LinearLayout.LayoutParams(dp(44), dp(44)))
        timerPanel.addView(flat("×") { clearFocus() }.apply { textSize = 24f; contentDescription = "집중 해제" }, LinearLayout.LayoutParams(dp(44), dp(44)))
        notesSelectionToolbar = column().apply { setPadding(dp(16), 0, dp(16), dp(4)); visibility = View.GONE }
        root.addView(notesSelectionToolbar, LinearLayout.LayoutParams(-1, -2))
        page = column().apply { setPadding(dp(16), 0, dp(16), dp(16)) }
        pageScroll = ScrollView(this).apply { isFillViewport = true; addView(page) }
        val contentFrame = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        contentFrame.addView(pageScroll, FrameLayout.LayoutParams(-1, -1))
        pageAddButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_add); setColorFilter(Color.WHITE)
            val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
            val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            background = RippleDrawable(ColorStateList.valueOf(0x33ffffff), circle, mask)
            setPadding(dp(16), dp(16), dp(16), dp(16)); elevation = dp(4).toFloat(); stateListAnimator = null
            setOnClickListener { if (screen == "calendar") calendarUi.addMemo() else if (screen == "notes") notesUi.addMemo() }
        }
        contentFrame.addView(pageAddButton, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(dp(16), dp(16), dp(20), dp(16))
        })
        root.addView(contentFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        pageScroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (screen == "calendar" && bottom > top && bottom - top != calendarViewport && !calendarResizePosted) {
                calendarResizePosted = true
                pageScroll.post {
                    calendarResizePosted = false
                    if (!isDestroyed && screen == "calendar" && pageScroll.height != calendarViewport) renderPage()
                }
            }
        }
        root.addView(View(this).apply { setBackgroundColor(Color.rgb(229, 232, 229)) }, LinearLayout.LayoutParams(-1, dp(1)))
        navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE); minimumHeight = dp(80)
        }
        root.addView(navigation, LinearLayout.LayoutParams(-1, -2))
        buildNavigation()
        renderPage()
    }
    private fun active() = store.timer.status in listOf("running", "paused")
    private fun selected() = store.tasks().firstOrNull { it.id == store.selected && it.deletedAt == 0L }
    private fun updateFocus() {
        val timer = store.timer
        timerPanel.visibility = if (timer.status in listOf("running", "paused", "finished")) View.VISIBLE else View.GONE
        focus.text = timer.title
        clock.text = when {
            timer.isStopwatch -> TimerEngine.formatElapsed(TimerEngine.elapsed(this, timer))
            timer.status == "finished" -> "완료"
            else -> TimerEngine.formatTime(timer.remaining(System.currentTimeMillis()))
        }
        clock.textSize = if (timer.isStopwatch && clock.text.length > 5) 18f else 20f
        restart.visibility = if (timer.isStopwatch && active()) View.VISIBLE else View.GONE
        pause.visibility = if (active()) View.VISIBLE else View.GONE
        val pauseIcon = if (timer.status == "paused") R.drawable.ic_play else R.drawable.ic_pause
        if (pause.tag != pauseIcon) {
            val icon = getDrawable(pauseIcon)!!.mutate().apply { setTint(accent); setBounds(0, 0, dp(18), dp(18)) }
            pause.setCompoundDrawables(icon, null, null, null); pause.tag = pauseIcon
        }
        pause.contentDescription = if (timer.status == "paused") "집중 재개" else "집중 일시정지"
        clock.contentDescription = when (timer.status) {
            "paused" -> "일시정지, ${if (timer.isStopwatch) "경과" else "남은"} 시간 ${clock.text}"
            "finished" -> "집중 시간 완료"
            else -> "${if (timer.isStopwatch) "경과" else "남은"} 시간 ${clock.text}"
        }
    }
    private fun clearFocus() {
        TimerEngine.clearFocus(this) { result ->
            runOnUiThread { if (!isDestroyed && result.isFailure) toast("배경화면 문구를 지우지 못했습니다") }
        }
        renderPage()
    }
    private fun togglePause() {
        if (store.timer.status == "running") TimerEngine.pause(this) else TimerEngine.resume(this)
        updateFocus()
    }
    private fun refreshRoutineChecks(): Boolean {
        val today = LocalDate.now()
        if (routineDay == today) return false
        routineDay = today
        val tasks = store.tasks()
        val lists = store.categories()
        val active = store.checklistPresets(lists).mapTo(HashSet()) { it.id }
        val activeLists = lists.filter { it.presetId in active }.mapTo(HashSet()) { it.id }
        val updated = tasks.map { if (it.categoryId in activeLists) it.resetRoutineIfDue(today) else it }
        if (updated == tasks) return false
        store.saveTasks(updated)
        return true
    }
    private fun renderPage() {
        refreshRoutineChecks()
        taskReorder?.dispose()
        taskReorder = null
        page.removeAllViews()
        heading.textSize = 26f
        heading.setPadding(dp(20), dp(12), dp(20), dp(16))
        calendarViewport = pageScroll.height
        page.setPadding(dp(16), 0, dp(16), dp(if (screen in listOf("calendar", "notes")) 80 else 16))
        heading.text = when (screen) {
            "calendar" -> "캘린더"
            "notes" -> "노트"
            "trash" -> "휴지통"
            "settings" -> "설정"
            else -> store.activeChecklistPreset().title
        }
        checklistPresetButton.visibility = if (screen == "tasks") View.VISIBLE else View.GONE
        when (screen) {
            "calendar" -> calendarUi.render(page, pageScroll.height - page.paddingTop - page.paddingBottom)
            "notes" -> notesUi.render(page)
            "trash" -> renderTrash()
            "settings" -> renderSettings()
            else -> renderTasks()
        }
        if (screen == "notes") notesUi.renderSelectionToolbar(notesSelectionToolbar)
        else notesSelectionToolbar.visibility = View.GONE
        pageAddButton.contentDescription = if (screen == "calendar") "일정 추가" else "메모 추가"
        pageAddButton.tag = if (screen == "calendar") "calendar:add-memo" else "notes:add-memo"
        pageAddButton.visibility = if (screen == "calendar" || (screen == "notes" && notesUi.canAddMemo)) View.VISIBLE else View.GONE
        updateNavigation()
        fitTextControls(page)
        renderedSelection = store.selected
        updateFocus()
    }
    private fun buildNavigation() {
        listOf(
            Triple("tasks", "체크리스트", R.drawable.ic_checklist),
            Triple("calendar", "캘린더", R.drawable.ic_calendar),
            Triple("notes", "노트", R.drawable.ic_note),
            Triple("trash", "휴지통", R.drawable.ic_trash),
            Triple("settings", "설정", R.drawable.ic_settings)
        ).forEach { (id, label, resource) ->
            val item = column().apply {
                tag = "nav:$id"; gravity = Gravity.CENTER; setPadding(dp(4), dp(10), dp(4), dp(6))
                background = ripple(Color.WHITE); isClickable = true; isFocusable = true
                contentDescription = label
                setOnClickListener {
                    if (screen != id) {
                        if (screen == "notes") notesUi.clearSelection()
                        screen = id; renderPage()
                        if (id == "notes") pageScroll.scrollTo(0, 0)
                    }
                }
            }
            item.addView(ImageView(this).apply {
                tag = "nav-icon:$id"; setImageResource(resource)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            item.addView(text(label, 12f).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0)
                setOnClickListener { item.performClick() }
            }, LinearLayout.LayoutParams(-1, -2))
            navigation.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
    private fun updateNavigation() {
        for (i in 0 until navigation.childCount) {
            val item = navigation.getChildAt(i) as LinearLayout
            val chosen = item.tag == "nav:$screen"
            item.isSelected = chosen
            (item.getChildAt(0) as ImageView).setColorFilter(if (chosen) accent else muted)
            (item.getChildAt(1) as TextView).apply {
                setTextColor(if (chosen) accent else muted)
                setTypeface(null, if (chosen) Typeface.BOLD else Typeface.NORMAL)
            }
        }
    }
    private fun renderTasks() {
        val categories = store.checklistCategories()
        checklistPresetButton.contentDescription = "체크리스트 프리셋 전환, 현재 ${heading.text}"
        page.addView(CategoryStrip(this, "tasks", categories.map { it.id to it.name }, store.category,
            taskCategoryOffset, { taskCategoryOffset = it },
            ::switchChecklistList,
            { id -> categories.firstOrNull { it.id == id }?.let { categoryMenu(it) } },
            { editCategory(null) }))
        gap(page, 8)
        val completedLast = store.completedTasksLast
        val tasks = TaskOrder.visible(store.tasks(), store.category, completedLast)
        val (pinned, other) = tasks.partition { it.isPinned }
        val groups = buildList {
            if (pinned.isNotEmpty()) {
                add(card(page).apply { tag = "tasks:pinned-card" } to pinned)
                gap(page, 8)
            }
            val regularCard = card(page).apply { tag = "tasks:main-card" }
            if (other.isEmpty()) {
                val message = if (pinned.isEmpty()) "할 일을 추가해 주세요" else "일반 할 일이 없습니다"
                regularCard.addView(text(message, 14f, muted).apply {
                    setPadding(dp(10), dp(14), dp(10), dp(14))
                })
            }
            add(regularCard to other)
        }
        val categoryId = store.category
        val reorder = TaskDragReorder(groups.map { it.first }, pageScroll) { ids ->
            store.saveTasks(TaskOrder.reorder(store.tasks(), categoryId, ids, completedLast))
        }
        taskReorder = reorder
        groups.forEach { (card, entries) ->
            entries.forEach { task -> taskRow(card, task, reorder, TaskOrder.group(task, completedLast)) }
        }
        gap(page, 12)
        page.addView(flat("+ 할 일 추가", soft, accent) { editTask(null) }, LinearLayout.LayoutParams(-1, dp(46)))
    }
    private fun switchChecklistList(id: String) {
        if (store.checklistCategories().none { it.id == id }) return
        store.category = id
        renderPage()
    }

    private fun cycleChecklistPreset() {
        val presets = store.checklistPresets()
        if (presets.size < 2) { toast("길게 눌러 프리셋을 추가할 수 있습니다"); return }
        val current = presets.indexOfFirst { it.id == store.activeChecklistPreset().id }
        if (store.selectChecklistPreset(presets[(current + 1) % presets.size].id)) openChecklistPreset()
    }

    private fun openChecklistPreset() {
        taskCategoryOffset = 0
        renderPage()
        pageScroll.scrollTo(0, 0)
    }

    private fun manageChecklistPreset() {
        val current = store.activeChecklistPreset()
        val items = if (store.checklistPresets().size > 1) arrayOf("프리셋 추가", "프리셋 제목 편집", "프리셋 삭제")
        else arrayOf("프리셋 추가", "프리셋 제목 편집")
        AlertDialog.Builder(this).setTitle(current.title)
            .setItems(items) { _, index ->
                if (index == 2) confirmTrashPreset(current) else editChecklistPreset(if (index == 0) null else current)
            }.setNegativeButton("닫기", null).show()
    }

    private fun focusInPresets(ids: Set<String>): Boolean {
        if (ids.isEmpty()) return false
        val selected = store.selected
        val timed = store.timer.taskId
        val lists = store.categories().filter { it.presetId in ids }.mapTo(HashSet()) { it.id }
        return store.tasks().any { it.categoryId in lists && (it.id == selected || it.id == timed) }
    }

    private fun confirmTrashPreset(preset: ChecklistPreset) {
        AlertDialog.Builder(this).setTitle("‘${preset.title}’ 프리셋을 휴지통으로 옮길까요?")
            .setMessage("목록과 할 일도 함께 옮깁니다.")
            .setNegativeButton("취소", null).setPositiveButton("이동") { _, _ ->
                if (!store.trashChecklistPreset(preset.id, System.currentTimeMillis())) return@setPositiveButton
                if (focusInPresets(setOf(preset.id))) clearFocus()
                openChecklistPreset()
            }.show()
    }

    private fun editChecklistPreset(original: ChecklistPreset?) {
        val body = column().apply { setPadding(dp(20), dp(4), dp(20), dp(8)) }
        val input = EditText(this).apply {
            tag = "tasks:preset-title"; hint = "프리셋 제목"; isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(24)); setText(original?.title.orEmpty())
        }
        body.addView(input)
        val dialog = AlertDialog.Builder(this).setTitle(if (original == null) "프리셋 추가" else "프리셋 제목 편집")
            .setView(body).setNegativeButton("취소", null).setPositiveButton("저장", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = input.text.toString().trim()
                if (title.isEmpty()) { input.error = "제목을 입력해 주세요"; return@setOnClickListener }
                if (store.checklistPresets(includeTrash = true).any { it.title == title && it.id != original?.id }) {
                    input.error = "이미 있는 제목입니다"; return@setOnClickListener
                }
                val saved = if (original == null) store.addChecklistPreset(title) else store.renameChecklistPreset(original.id, title)
                if (!saved) { toast("프리셋을 저장하지 못했습니다"); return@setOnClickListener }
                dialog.dismiss()
                if (original == null) openChecklistPreset() else renderPage()
            }
        }
        dialog.show()
    }
    private fun taskRow(parent: LinearLayout, task: Task, reorder: TaskDragReorder, group: TaskOrder.Group) {
        val line = row(parent).apply { minimumHeight = dp(48); background = ripple(if (task.id == store.selected) soft else Color.TRANSPARENT) }
        val title = text(task.text, 16f, if (task.done) muted else ink).apply {
            tag = "tasks:title:${task.id}"
            includeFontPadding = false
            gravity = Gravity.TOP
            if (task.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            isFocusable = true; background = null
            setOnClickListener { editTask(task) }
            reorder.attach(task.id, line, this, group)
        }
        val firstLineHeight = title.lineHeight
        val checkHeight = maxOf(dp(48), firstLineHeight + dp(10))
        val topPadding = (checkHeight - firstLineHeight) / 2
        title.setPadding(0, topPadding, dp(6), topPadding)
        val check = CheckBox(this).apply {
            isChecked = task.done; buttonTintList = ColorStateList.valueOf(muted)
            tag = "tasks:check:${task.id}"
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "${task.text} 완료 여부"
        }
        line.addView(check, LinearLayout.LayoutParams(dp(42), checkHeight).apply { gravity = Gravity.TOP })
        line.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { gravity = Gravity.TOP })
        line.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val firstLine = title.layout ?: return@addOnLayoutChangeListener
            val center = title.top + title.totalPaddingTop + (firstLine.getLineTop(0) + firstLine.getLineBottom(0)) / 2
            check.offsetTopAndBottom(center - check.top - check.height / 2)
        }
        if (task.hasClock) line.addView(flat(if (task.stopwatch) "" else task.minutes.toString(), color = muted) {
            store.tasks().firstOrNull { it.id == task.id && it.deletedAt == 0L }?.let { selectTask(it, true) }
        }.apply {
            textSize = 14f; setPadding(0, 0, 0, 0)
            background = RippleDrawable(ColorStateList.valueOf(soft), InsetDrawable(shape(Color.TRANSPARENT, 4, muted), dp(4), dp(10), dp(4), dp(10)), null)
            if (task.stopwatch) {
                val icon = getDrawable(R.drawable.ic_stopwatch)!!.mutate().apply { setTint(muted); setBounds(0, 0, dp(18), dp(18)) }
                setCompoundDrawables(icon, null, null, null); setPadding(dp(15), 0, dp(15), 0)
                contentDescription = "${task.text}, 스탑워치 시작, 저장된 시간 ${TimerEngine.formatElapsed(TimerEngine.taskElapsed(this@MainActivity, task))}"
            } else contentDescription = "${task.text}, ${task.minutes}분 집중 시작"
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        line.addView(flat("", if (task.isPinned) soft else Color.TRANSPARENT) {
            val tasks = store.tasks()
            store.saveTasks(tasks.map { if (it.id == task.id && it.deletedAt == 0L) it.copy(isPinned = !it.isPinned) else it })
            renderPage()
        }.apply {
            tag = "tasks:pin:${task.id}"
            isSelected = task.isPinned
            contentDescription = if (task.isPinned) "${task.text} 고정 해제" else "${task.text} 상단에 고정"
            val icon = getDrawable(R.drawable.ic_pin)!!.mutate().apply {
                setTint(if (task.isPinned) accent else muted)
                setBounds(0, 0, dp(18), dp(18))
            }
            setCompoundDrawables(icon, null, null, null)
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(dp(42), dp(48)))
        line.addView(flat("×", color = muted) { trashTask(task) }.apply {
            textSize = 23f; setPadding(0, 0, 0, 0); contentDescription = "${task.text} 휴지통으로 이동"
        }, LinearLayout.LayoutParams(dp(40), dp(48)))
        check.setOnCheckedChangeListener { _, checked ->
            store.saveTasks(TaskOrder.setCompleted(store.tasks(), task.id, checked, System.currentTimeMillis()))
            renderPage()
        }
    }
    private fun renderTrash() {
        row(page).apply {
            listOf("tasks" to "할 일", "calendar" to "캘린더", "notes" to "노트").forEach { (kind, label) ->
                addView(flat(label, if (kind == trashKind) soft else Color.TRANSPARENT, if (kind == trashKind) ink else muted) {
                    trashKind = kind; renderPage()
                }.apply { tag = "trash:filter:$kind"; isSelected = kind == trashKind }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        gap(page, 8)
        if (trashKind == "calendar") { calendarUi.renderTrash(page); return }
        if (trashKind == "notes") { notesUi.renderTrash(page); return }

        val categories = store.categories()
        val presets = store.checklistPresets(categories, includeTrash = true)
        val deletedPresets = presets.filter { it.deletedAt > 0 }.sortedByDescending { it.deletedAt }
        val deletedIds = deletedPresets.mapTo(HashSet()) { it.id }
        val active = presets.filter { it.deletedAt == 0L }
        val presetNames = if (active.size > 1) active.associate { it.id to it.title } else emptyMap()
        val listsById = categories.associateBy { it.id }
        val allTasks = store.tasks()
        val tasks = allTasks.filter { it.deletedAt > 0 && listsById[it.categoryId]?.presetId !in deletedIds }.sortedByDescending { it.deletedAt }
        val presetEntries = deletedPresets.map { preset ->
            val lists = categories.filter { it.presetId == preset.id }.mapTo(HashSet()) { it.id }
            val count = allTasks.count { it.categoryId in lists }
            TrashEntry(preset.title, "목록 ${lists.size}개 · 할 일 ${count}개",
                restore = {
                    if (store.restoreChecklistPreset(preset.id)) { routineDay = null; renderPage() }
                }, delete = { permanentlyDeletePreset(preset) })
        }
        val taskEntries = tasks.map { task ->
            val list = listsById[task.categoryId]
            val location = listOfNotNull(list?.presetId?.let(presetNames::get), list?.name ?: "할 일").joinToString(" · ")
            TrashEntry(task.text, location,
                restore = {
                    val today = LocalDate.now()
                    val tasksNow = store.tasks().map { if (it.id == task.id) it.restore().resetRoutineIfDue(today) else it }
                    store.saveTasks(tasksNow); renderPage()
                }, delete = { permanentlyDelete(task) })
        }
        TrashUi(this).render(page, taskEntries, presetEntries) { emptyTrash(taskEntries.size, presetEntries.size) }
    }

    private fun trashTask(task: Task, onMoved: () -> Unit = {}) {
        store.saveTasks(store.tasks().map { if (it.id == task.id) it.trash(System.currentTimeMillis()) else it })
        if (store.timer.taskId == task.id || store.selected == task.id) clearFocus()
        renderPage(); onMoved()
    }
    private fun permanentlyDelete(task: Task) {
        AlertDialog.Builder(this).setTitle("영구 삭제할까요?").setMessage(task.text)
            .setNegativeButton("취소", null).setPositiveButton("삭제") { _, _ ->
                store.saveTasks(store.tasks().filterNot { it.id == task.id && it.deletedAt > 0 }); renderPage()
            }.show()
    }
    private fun permanentlyDeletePreset(preset: ChecklistPreset) {
        AlertDialog.Builder(this).setTitle("‘${preset.title}’ 프리셋을 영구 삭제할까요?")
            .setMessage("프리셋의 목록과 할 일이 모두 지워집니다.")
            .setNegativeButton("취소", null).setPositiveButton("삭제") { _, _ ->
                if (store.permanentlyDeleteChecklistPreset(preset.id)) renderPage()
            }.show()
    }

    private fun emptyTrash(taskCount: Int, presetCount: Int) {
        val included = buildList {
            if (taskCount > 0) add("할 일 ${taskCount}개")
            if (presetCount > 0) add("프리셋 ${presetCount}개(그 안의 목록과 할 일 포함)")
        }.joinToString(" · ")
        AlertDialog.Builder(this).setTitle("휴지통을 비울까요?")
            .setMessage("$included 항목을 영구 삭제합니다.")
            .setNegativeButton("취소", null).setPositiveButton("비우기") { _, _ ->
                if (store.emptyTaskTrash()) { renderPage(); toast("휴지통을 비웠습니다") }
            }.show().apply { getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(muted) }
    }
    private fun persist(task: Task) {
        refreshRoutineChecks()
        val currentTimer = store.timer
        if (currentTimer.taskId == task.id && (!task.hasClock || currentTimer.isStopwatch != task.stopwatch)) TimerEngine.stop(this)
        val tasks = store.tasks(); val index = tasks.indexOfFirst { it.id == task.id }
        val old = tasks.getOrNull(index)
        val saved = if (old == null) task else task.copy(
            stopwatchMs = TimerEngine.taskElapsed(this, old), done = old.done, completedAt = old.completedAt,
            isPinned = old.isPinned, routineResetOn = when {
                old.routine == task.routine -> old.routineResetOn
                old.done -> task.routine?.nextAfter(LocalDate.now())
                else -> null
            }
        )
        if (index < 0) tasks.add(saved) else tasks[index] = saved
        store.saveTasks(tasks)
        store.lastStopwatch = saved.stopwatch
        if (!saved.stopwatch) store.lastMinutes = saved.minutes
        if (store.timer.taskId == saved.id && store.timer.title != saved.text) {
            store.timer = store.timer.copy(title = saved.text); TimerEngine.sync(this)
        }
        renderPage()
    }
    private fun selectTask(task: Task, run: Boolean, onApplied: () -> Unit = {}) {
        val startClock = run && task.hasClock
        val replace = active() && (startClock || !task.hasClock || store.timer.taskId != task.id || store.timer.isStopwatch != task.stopwatch)
        val apply = {
            persist(task)
            if (replace && !startClock) TimerEngine.stop(this)
            store.selected = task.id
            if (startClock) TimerEngine.start(this, task)
            TimerEngine.sync(this); renderPage(); onApplied(); applyWallpaper(task.text)
            if (startClock) requestNotifications()
        }
        if (replace) AlertDialog.Builder(this).setTitle("현재 집중을 종료할까요?").setMessage("기존 타이머를 종료하고 집중할 일을 바꿉니다.")
            .setNegativeButton("취소", null).setPositiveButton("변경") { _, _ -> apply() }.show()
        else apply()
    }
    private fun editTask(original: Task?) {
        val defaults = FocusDefaults.resolve(store.defaultFocusMode, store.lastMinutes, store.lastStopwatch)
        val template = store.checklistCategories().firstOrNull { it.id == store.category }?.template.orEmpty()
        val draft = original?.copy() ?: Task(text = template, minutes = defaults.minutes, categoryId = store.category, stopwatch = defaults.stopwatch)
        val body = column().apply { setPadding(dp(20), dp(4), dp(20), dp(6)) }
        val routineEditor = TaskRoutineEditor(this, draft.routine)
        val title = EditText(this).apply {
            setText(draft.text); hint = "어떤 일에 집중할까요?"; textSize = 18f
            filters = arrayOf(InputFilter.LengthFilter(200)); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3; backgroundTintList = ColorStateList.valueOf(accent); contentDescription = "할 일 내용"
        }
        body.addView(title)
        body.addView(routineEditor.body)
        body.addView(text("집중 시간", 13f, muted))
        val minutes = numberInput(draft.minutes)
        var stopwatchMode = draft.stopwatch
        val unassigned = flat("미지정", color = muted) {}.apply { textSize = 12f; isSingleLine = true; setPadding(dp(7), 0, dp(7), 0)
            setAutoSizeTextTypeUniformWithConfiguration(10, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP) }
        val stopwatchChoice = flat("스탑워치", color = muted) {}.apply { textSize = 12f; isSingleLine = true; setPadding(dp(7), 0, dp(7), 0)
            setAutoSizeTextTypeUniformWithConfiguration(10, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP) }
        row(body).apply {
            addView(minutes, LinearLayout.LayoutParams(dp(64), dp(46)))
            addView(text("분", 14f, muted).apply { setPadding(dp(4), 0, dp(4), 0) })
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(unassigned, LinearLayout.LayoutParams(dp(58), dp(34)).apply { marginEnd = dp(4) })
            addView(stopwatchChoice, LinearLayout.LayoutParams(dp(70), dp(34)))
        }
        gap(body, 8)
        row(body).apply {
            store.presets.forEachIndexed { index, n ->
                addView(flat(n.toString(), soft, accent) { minutes.setText(n.toString()) },
                    LinearLayout.LayoutParams(0, dp(38), 1f).apply { if (index < 2) marginEnd = dp(10) })
            }
        }
        val savedStopwatch = text("저장된 시간 · ${TimerEngine.formatElapsed(TimerEngine.taskElapsed(this, draft))}", 12f, muted)
        body.addView(savedStopwatch)
        gap(body, 12)
        body.addView(text("분류", 13f, muted))
        val categories = store.checklistCategories()
        var categoryId = categories.firstOrNull { it.id == draft.categoryId }?.id ?: store.activeChecklistPreset().defaultCategoryId
        val categoryStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val categoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(categoryStrip); contentDescription = "할 일 분류"
        }
        val categoryLabels = mutableListOf<Pair<TaskCategory, TextView>>()
        fun updateCategory() {
            categoryLabels.forEach { (item, label) ->
                val chosen = item.id == categoryId
                label.isSelected = chosen
                label.setTextColor(if (chosen) accent else muted)
                label.setTypeface(null, if (chosen) Typeface.BOLD else Typeface.NORMAL)
                label.contentDescription = item.name + if (chosen) ", 선택됨" else ""
            }
        }
        categories.forEachIndexed { index, item ->
            if (index > 0) categoryStrip.addView(text("/", 14f, muted).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            val label = flat(item.name, color = muted) { categoryId = item.id; updateCategory() }.apply {
                background = ripple(Color.TRANSPARENT); isSingleLine = true
                setPadding(dp(10), dp(8), dp(10), dp(8)); minimumHeight = dp(44)
            }
            categoryLabels.add(item to label)
            categoryStrip.addView(label, LinearLayout.LayoutParams(-2, -2))
        }
        updateCategory()
        body.addView(categoryScroll, LinearLayout.LayoutParams(-1, -2))
        categoryScroll.post { categoryLabels.firstOrNull { it.first.id == categoryId }?.second?.let { categoryScroll.scrollTo((it.left - dp(8)).coerceAtLeast(0), 0) } }
        gap(body, 12)
        val choices = row(body)
        val alreadySelected = store.selected == draft.id
        val choose = flat(if (alreadySelected) "집중 해제" else "집중 선택", Color.rgb(239, 242, 239), Color.rgb(86, 110, 97)) {}
        val start = flat("집중 시작", Color.rgb(220, 232, 223), Color.rgb(54, 87, 68)) {}
        action(choices, choose); action(choices, start)
        fun updateStartButton() {
            val duration = minutes.text.toString().toIntOrNull()
            start.visibility = if (stopwatchMode || (duration != null && duration in 1..180)) View.VISIBLE else View.GONE
            start.text = if (stopwatchMode) "스탑워치 시작" else "집중 시작"
            stopwatchChoice.background = ripple(if (stopwatchMode) soft else Color.TRANSPARENT)
            unassigned.background = ripple(if (!stopwatchMode && duration == 0) soft else Color.TRANSPARENT)
            stopwatchChoice.isSelected = stopwatchMode
            unassigned.isSelected = !stopwatchMode && duration == 0
            minutes.alpha = if (stopwatchMode) .55f else 1f
            savedStopwatch.visibility = if (stopwatchMode) View.VISIBLE else View.GONE
        }
        minutes.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { stopwatchMode = false; updateStartButton() }
        })
        unassigned.setOnClickListener { stopwatchMode = false; minutes.setText("0"); updateStartButton() }
        stopwatchChoice.setOnClickListener { stopwatchMode = true; updateStartButton() }
        updateStartButton()
        val dialogTitle = if (original == null) "새 할 일" else "할 일 편집"
        val titleRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(2))
            addView(text(dialogTitle, 20f).apply { setTypeface(null, Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(routineEditor.toggle)
        }
        val builder = AlertDialog.Builder(this).setTitle(dialogTitle).setCustomTitle(titleRow)
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("닫기", null).setPositiveButton("저장", null)
        if (original != null) builder.setNeutralButton("휴지통", null)
        val dialog = builder.create()
        fun read(): Task? {
            val value = title.text.toString().trim(); val duration = minutes.text.toString().toIntOrNull()
            if (value.isEmpty()) { title.error = "할 일을 입력해 주세요"; return null }
            if (!stopwatchMode && (duration == null || duration !in 0..180)) { minutes.error = "0~180분"; return null }
            val routine = routineEditor.read(LocalDate.now())
            if (routineEditor.toggle.isChecked && routine == null) return null
            return draft.copy(text = value, minutes = (duration ?: draft.minutes).coerceIn(0, 180),
                categoryId = categoryId, stopwatch = stopwatchMode, routine = routine)
        }
        fun close() { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(title.windowToken, 0); dialog.dismiss() }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { read()?.let { persist(it); close() } }
            choose.setOnClickListener {
                if (alreadySelected) { clearFocus(); close() }
                else read()?.let { selectTask(it, false) { close() } }
            }
            start.setOnClickListener { read()?.let { selectTask(it, true) { close() } } }
            if (original != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { trashTask(original) { close() } }
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            title.requestFocus(); title.setSelection(title.text.length)
        }
        fitTextControls(body)
        dialog.show()
    }
    private fun editCategory(original: TaskCategory?) {
        val presetId = store.activeChecklistPreset().id
        val body = column().apply { setPadding(dp(20), dp(4), dp(20), dp(8)) }
        val input = EditText(this).apply {
            tag = "tasks:list-name"; hint = "목록 이름"; isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(24)); setText(original?.name.orEmpty())
        }
        val template = EditText(this).apply {
            tag = "tasks:list-template"; hint = "새 할 일에 넣을 문구"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4; filters = arrayOf(InputFilter.LengthFilter(200)); setText(original?.template.orEmpty())
        }
        body.addView(input)
        body.addView(text("템플릿", 13f, muted))
        body.addView(template)
        val dialog = AlertDialog.Builder(this).setTitle(if (original == null) "목록 추가" else "목록 편집")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("취소", null).setPositiveButton("저장", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) { input.error = "이름을 입력해 주세요"; return@setOnClickListener }
                if (store.checklistCategories().any { it.name == name && it.id != original?.id }) { input.error = "이미 있는 이름입니다"; return@setOnClickListener }
                val templateText = template.text.toString().trim()
                val updated = original?.copy(name = name, template = templateText)
                    ?: TaskCategory(name = name, template = templateText, presetId = presetId)
                store.saveCategories(if (original == null) store.categories() + updated else store.categories().map { if (it.id == original.id) updated else it })
                store.category = updated.id; dialog.dismiss(); renderPage()
            }
        }
        dialog.show()
    }
    private fun categoryMenu(category: TaskCategory) {
        val preset = store.activeChecklistPreset()
        val body = column().apply { setPadding(dp(16), dp(4), dp(16), dp(4)) }
        body.addView(text("목록 순서", 13f, muted))
        categoryOrderControls(body, category.id)
        gap(body, 8)
        val rename = flat("목록 편집", color = ink) {}.apply {
            tag = "tasks:list-edit"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL; minimumHeight = dp(38)
        }
        body.addView(rename, LinearLayout.LayoutParams(-1, -2))
        val move = if (store.checklistPresets().any { it.id != category.presetId }) flat("목록 이동", color = ink) {}.apply {
            tag = "tasks:list-move"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL; minimumHeight = dp(38)
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        } else null
        val delete = flat("목록 삭제", color = muted) {}.apply {
            tag = "tasks:list-delete"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL; minimumHeight = dp(38)
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(this).setTitle(category.name)
            .setView(body).setNegativeButton("닫기", null).create()
        rename.setOnClickListener {
            dialog.dismiss()
            store.categories().firstOrNull { it.id == category.id }?.let { editCategory(it) }
        }
        move?.setOnClickListener { dialog.dismiss(); chooseChecklistCategoryDestination(category, preset.defaultCategoryId == category.id) }
        delete.setOnClickListener {
            dialog.dismiss()
            val destination = preset.defaultAfterRemoving(category.id, store.checklistCategories())
            val message = when {
                destination == null -> "새 기본 목록 ‘할 일’을 만들고 할 일과 휴지통 항목을 옮깁니다."
                category.id == preset.defaultCategoryId -> "새 기본 목록은 ‘${destination.name}’입니다. 이 목록에 할 일과 휴지통 항목을 옮깁니다."
                else -> "할 일과 휴지통 항목을 기본 목록 ‘${destination.name}’에 옮깁니다."
            }
            AlertDialog.Builder(this).setTitle("‘${category.name}’ 목록을 삭제할까요?")
                .setMessage(message)
                .setNegativeButton("취소", null).setPositiveButton("목록 삭제") { _, _ ->
                    if (store.removeCategory(category.id)) renderPage() else toast("목록을 삭제하지 못했습니다")
                }.show()
        }
        fitTextControls(body)
        dialog.show()
    }
    private fun chooseChecklistCategoryDestination(category: TaskCategory, isDefault: Boolean) {
        val destinations = store.checklistPresets().filter { it.id != category.presetId }
        if (destinations.isEmpty()) return
        var selected = -1
        val title = if (isDefault) "기본 목록을 옮길 프리셋" else "‘${category.name}’ 옮길 프리셋"
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(destinations.map { it.title }.toTypedArray(), -1) { picker, index ->
                selected = index
                (picker as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }.setNegativeButton("취소", null).setPositiveButton("이동", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
                isEnabled = false
                setOnClickListener {
                    val target = destinations.getOrNull(selected) ?: return@setOnClickListener
                    val moved = store.moveChecklistCategory(category.id, target.id)
                    if (moved == null) { toast("목록을 옮기지 못했습니다"); return@setOnClickListener }
                    dialog.dismiss()
                    openChecklistPreset()
                    toast("‘${moved.name}’ 목록을 ‘${target.title}’로 옮겼습니다")
                }
            }
        }
        dialog.show()
    }
    private fun renderSettings() {
        defaultFocusSettings()
        fontSettings()
        section("집중 시간 프리셋", { settingsInfo("presets") }) { card ->
            val inputs = store.presets.map { numberInput(it) }
            row(card).apply {
                inputs.forEachIndexed { index, input ->
                    val field = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    field.addView(input.apply { contentDescription = "${index + 1}번 프리셋 시간" }, LinearLayout.LayoutParams(0, dp(44), 1f))
                    field.addView(text("분", 13f, muted).apply { setPadding(dp(4), 0, dp(6), 0) })
                    addView(field, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (index < 2) marginEnd = dp(8) })
                }
            }
            inputs.forEachIndexed { index, input ->
                input.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        val value = s?.toString()?.toIntOrNull()
                        if (value == null || value !in 0..180) {
                            input.error = if (s.isNullOrEmpty()) null else "0~180분"
                            return
                        }
                        input.error = null
                        // Read current saved values so an unfinished field cannot block another one.
                        val presets = store.presets.toMutableList()
                        if (presets[index] != value) {
                            presets[index] = value
                            store.presets = presets
                        }
                    }
                })
            }
        }
        wallpaperSettings()
        section("백업", {
            AlertDialog.Builder(this).setTitle("백업")
                .setMessage("할 일·목록·캘린더·분류·휴지통·설정과 스탑워치 기록을 DB 파일로 저장합니다. 저장 위치를 선택할 수 있습니다. 가져오기는 현재 데이터를 백업 파일의 내용으로 교체하며, 실행 중이던 타이머는 일시정지합니다.")
                .setPositiveButton("닫기", null).show()
        }) { card ->
            row(card).apply {
                addView(flat("내보내기", soft, accent) {
                    if (BackupExporter.isBusy() || BackupImporter.isBusy()) toast("백업 작업 중입니다")
                    else try { startActivityForResult(BackupExporter.createDocumentIntent(), BackupExporter.REQUEST_CODE) }
                    catch (_: ActivityNotFoundException) { toast("파일 저장 화면을 열지 못했습니다") }
                }.apply { contentDescription = "백업 파일로 내보내기" }, LinearLayout.LayoutParams(0, dp(38), 1f))
                addView(View(this@MainActivity).apply { setBackgroundColor(Color.rgb(220, 225, 221)) }, LinearLayout.LayoutParams(dp(1), dp(24)).apply { marginStart = dp(6); marginEnd = dp(6) })
                addView(flat("가져오기", soft, accent) {
                    if (BackupExporter.isBusy() || BackupImporter.isBusy()) toast("백업 작업 중입니다")
                    else try { startActivityForResult(BackupImporter.openDocumentIntent(), BackupImporter.REQUEST_CODE) }
                    catch (_: ActivityNotFoundException) { toast("파일 선택 화면을 열지 못했습니다") }
                }.apply { contentDescription = "백업 파일 가져오기" }, LinearLayout.LayoutParams(0, dp(38), 1f))
            }
        }
        otherSettings()
        temporaryReminderSettings.render(page)
        page.addView(text("지금 하나 ${packageManager.getPackageInfo(packageName, 0).versionName}", 11f, muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
    }
    private fun otherSettings() {
        gap(page, 8)
        val box = card(page).apply { tag = "settings:other-box"; setPadding(dp(10), dp(6), dp(10), dp(6)) }
        val header = flat("") {}.apply {
            tag = "settings:other-toggle"; gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minimumHeight = dp(38); setTextColor(ink)
        }
        box.addView(header, LinearLayout.LayoutParams(-1, -2))
        val details = column().apply { tag = "settings:other-content"; setPadding(0, dp(4), 0, dp(2)) }
        box.addView(details)
        fun updateExpanded() {
            details.visibility = if (otherSettingsExpanded) View.VISIBLE else View.GONE
            header.text = "기타 설정  ${if (otherSettingsExpanded) "▴" else "▾"}"
            header.contentDescription = "기타 설정 ${if (otherSettingsExpanded) "접기" else "펼치기"}"
            header.stateDescriptionCompat(if (otherSettingsExpanded) "펼쳐짐" else "접힘")
        }
        header.setOnClickListener { otherSettingsExpanded = !otherSettingsExpanded; updateExpanded() }
        details.addView(Switch(this).apply {
            tag = "settings:completed-last"; text = "완료한 할 일 아래로"; textSize = 14f; setTextColor(ink)
            minimumHeight = dp(42); setPadding(dp(12), dp(4), dp(12), dp(4))
            thumbTintList = ColorStateList.valueOf(Color.rgb(175, 198, 181))
            isChecked = store.completedTasksLast
            setOnCheckedChangeListener { _, checked -> store.completedTasksLast = checked }
        }, LinearLayout.LayoutParams(-1, -2))
        details.addView(Switch(this).apply {
            tag = "settings:hide-uncategorized"; text = "캘린더 미분류 탭 숨기기"; textSize = 14f; setTextColor(ink)
            minimumHeight = dp(42); setPadding(dp(12), dp(4), dp(12), dp(4))
            thumbTintList = ColorStateList.valueOf(Color.rgb(175, 198, 181))
            isChecked = store.hideCalendarUncategorized
            setOnCheckedChangeListener { _, checked -> store.hideCalendarUncategorized = checked }
        }, LinearLayout.LayoutParams(-1, -2))
        details.addView(text("미분류 일정은 ‘모두’에서 볼 수 있습니다.", 11f, muted).apply { setPadding(dp(12), 0, dp(12), dp(6)) })
        details.addView(Switch(this).apply {
            tag = "settings:calendar-in-notes"; text = "노트에 캘린더 메모 폴더 표시"; textSize = 14f; setTextColor(ink)
            minimumHeight = dp(42); setPadding(dp(12), dp(4), dp(12), dp(4))
            thumbTintList = ColorStateList.valueOf(Color.rgb(175, 198, 181))
            isChecked = store.showCalendarInNotes
            setOnCheckedChangeListener { _, checked -> store.showCalendarInNotes = checked }
        }, LinearLayout.LayoutParams(-1, -2))
        startupSelectionSettings(details, "체크리스트 시작 목록", "checklist", store.checklistStartMode) { store.checklistStartMode = it }
        startupSelectionSettings(details, "캘린더 시작 분류", "calendar", store.calendarStartMode) { store.calendarStartMode = it }
        startupSelectionSettings(details, "노트 시작 화면", "notes", store.notesStartView,
            listOf("recent" to "최근 메모", "folders" to "폴더")) { store.notesStartView = it }
        row(details).apply {
            addView(text("알림", 13f, muted).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(flat("") { settingsInfo("notifications") }.apply {
                contentDescription = "알림 안내"
                val icon = getDrawable(R.drawable.ic_info)!!.mutate().apply { setTint(muted); setBounds(0, 0, dp(18), dp(18)) }
                setPadding(dp(8), 0, dp(8), 0); setCompoundDrawables(icon, null, null, null)
            }, LinearLayout.LayoutParams(dp(34), dp(34)))
        }
        settingRow(details, "앱 알림", if (TimerEngine.notificationsAllowed(this)) "허용됨" else "차단됨") {
            openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        settingRow(details, "정확한 완료 알람", if (TimerEngine.exactAllowed(this)) "허용됨" else "허용 필요") {
            if (Build.VERSION.SDK_INT >= 31) openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        }
        updateExpanded()
    }
    private fun startupSelectionSettings(parent: LinearLayout, title: String, key: String, selectedMode: String,
                                         options: List<Pair<String, String>> = listOf(StartupSelection.DEFAULT to "기본", StartupSelection.FIRST to "맨 왼쪽", StartupSelection.LAST to "이전 선택"),
                                         save: (String) -> Unit) {
        gap(parent, 8)
        parent.addView(text(title, 13f, muted).apply { setPadding(dp(12), 0, dp(12), dp(4)) })
        val choices = row(parent)
        val buttons = mutableListOf<Pair<String, TextView>>()
        options.forEachIndexed { index, (mode, label) ->
            val button = flat(label) {}.apply {
                tag = "settings:$key-start:$mode"; textSize = 13f; minimumHeight = dp(36)
                setPadding(dp(4), dp(4), dp(4), dp(4)); isSelected = mode == selectedMode
                background = ripple(if (isSelected) soft else Color.TRANSPARENT)
                setTextColor(if (isSelected) accent else muted); contentDescription = "$title, $label"
            }
            buttons.add(mode to button)
            button.setOnClickListener {
                save(mode)
                buttons.forEach { (id, view) ->
                    view.isSelected = id == mode; view.background = ripple(if (view.isSelected) soft else Color.TRANSPARENT)
                    view.setTextColor(if (view.isSelected) accent else muted)
                }
            }
            choices.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply { if (index < options.lastIndex) marginEnd = dp(4) })
        }
    }
    private fun categoryOrderControls(parent: LinearLayout, categoryId: String) {
        parent.addView(CategoryOrderControls(this, categoryId, "목록", { store.checklistCategories().map { it.id to it.name } }) { direction ->
            val categories = store.checklistCategories()
            val updated = CategoryOrder.move(categories, categoryId, direction)
            if (updated != categories) {
                val presetId = categories.first().presetId
                val ordered = updated.iterator()
                store.saveCategories(store.categories().map { if (it.presetId == presetId) ordered.next() else it })
                renderPage()
            }
        })
    }
    private fun defaultFocusSettings() {
        section("기본 집중 시간", { settingsInfo("defaultFocus") }) { card ->
            val buttons = mutableListOf<Pair<String, TextView>>()
            row(card).apply {
                listOf(FocusDefaults.UNASSIGNED to "미지정", FocusDefaults.STOPWATCH to "스탑워치", FocusDefaults.LAST to "최근 설정").forEach { (mode, label) ->
                    val button = flat(label) {
                        store.defaultFocusMode = mode
                        buttons.forEach { (id, view) ->
                            view.isSelected = id == mode
                            view.background = ripple(if (id == mode) soft else Color.TRANSPARENT)
                            view.setTextColor(if (id == mode) accent else muted)
                        }
                    }.apply {
                        textSize = 13f; minimumHeight = dp(32); setPadding(dp(4), dp(4), dp(4), dp(4))
                        isSelected = store.defaultFocusMode == mode
                        background = ripple(if (isSelected) soft else Color.TRANSPARENT)
                        setTextColor(if (isSelected) accent else muted)
                    }
                    buttons.add(mode to button)
                    addView(button, LinearLayout.LayoutParams(0, -2, 1f))
                }
            }
        }
    }
    private fun fontSettings() {
        section("글자 크기", { settingsInfo("font") }) { card ->
            val sample = text("ABC abc 123 가나다", 16f).apply { contentDescription = "글자 크기 미리보기" }
            row(card).apply {
                addView(sample, LinearLayout.LayoutParams(0, -2, 1f))
                addView(flat("초기화", color = muted) {
                    if (store.fontStep != AppearancePreferences.DEFAULT_FONT_STEP) {
                        store.fontStep = AppearancePreferences.DEFAULT_FONT_STEP; recreate()
                    }
                }.apply { textSize = 12f }, LinearLayout.LayoutParams(-2, dp(40)))
            }
            val appliedScale = AppearancePreferences.fontScale(store.fontStep)
            val seek = SeekBar(this).apply {
                max = AppearancePreferences.fontSizes.lastIndex; progress = store.fontStep
                progressTintList = ColorStateList.valueOf(Color.rgb(175, 198, 181))
                thumbTintList = ColorStateList.valueOf(Color.rgb(132, 164, 145))
                contentDescription = "글자 크기, 9단계"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    private var tracking = false
                    override fun onStartTrackingTouch(seekBar: SeekBar?) { tracking = true }
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        sample.textSize = 16f * AppearancePreferences.fontScale(progress) / appliedScale
                        seekBar?.stateDescriptionCompat("${progress + 1}단계")
                        if (fromUser && !tracking && store.fontStep != progress) {
                            store.fontStep = progress; recreate()
                        }
                    }
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        tracking = false
                        val step = seekBar?.progress ?: return
                        if (store.fontStep != step) { store.fontStep = step; recreate() }
                    }
                })
            }
            card.addView(seek, LinearLayout.LayoutParams(-1, dp(40)))
            val markers = FrameLayout(this)
            val labels = listOf("12", "16", "20").map { label ->
                text(label, 10f, muted).apply {
                    gravity = Gravity.CENTER; setPadding(0, 0, 0, 0)
                    markers.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT))
                }
            }
            card.addView(markers, LinearLayout.LayoutParams(-1, -2))
            fun alignToTrack() {
                if (sample.paddingLeft != seek.paddingLeft) {
                    sample.setPadding(seek.paddingLeft, sample.paddingTop, sample.paddingRight, sample.paddingBottom)
                }
                val start = (seek.left + seek.paddingLeft - markers.left).toFloat()
                val end = (seek.right - seek.paddingRight - markers.left).toFloat()
                labels.forEachIndexed { index, label ->
                    label.x = start + (end - start) * index / 2f - label.width / 2f
                }
            }
            seek.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignToTrack() }
            markers.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignToTrack() }
        }
    }
    private fun View.stateDescriptionCompat(value: String) {
        if (Build.VERSION.SDK_INT >= 30) stateDescription = value
    }
    private fun wallpaperSettings() {
        section("배경화면", { settingsInfo("wallpaper") }) { card ->
            row(card).apply {
                addView(text("자동 변경", 15f), LinearLayout.LayoutParams(0, -2, 1f))
                addView(Switch(this@MainActivity).apply {
                    isChecked = store.wallpaperEnabled; contentDescription = "배경화면 자동 변경"
                    thumbTintList = ColorStateList.valueOf(Color.rgb(175, 198, 181))
                    setOnCheckedChangeListener { _, checked -> store.wallpaperEnabled = checked }
                }, LinearLayout.LayoutParams(dp(56), dp(40)))
            }
            WallpaperPalette.colors.chunked(5).forEach { colors ->
                row(card).apply {
                    colors.forEach { (name, color) ->
                        val chosen = store.wallpaperColor == color
                        val cell = column().apply {
                            gravity = Gravity.CENTER; setPadding(dp(4), dp(6), dp(4), dp(6))
                            background = ripple(Color.TRANSPARENT)
                            isClickable = true; isFocusable = true; isSelected = chosen
                            contentDescription = "$name 배경색" + if (chosen) ", 선택됨" else ""
                            addView(View(this@MainActivity).apply {
                                background = shape(color, 5, if (chosen) accent else Color.rgb(211, 218, 213)).apply {
                                    if (chosen) setStroke(dp(2), accent)
                                }
                            }, LinearLayout.LayoutParams(-1, dp(30)))
                            setOnClickListener { store.wallpaperColor = color; renderPage() }
                        }
                        addView(cell, LinearLayout.LayoutParams(0, dp(44), 1f))
                    }
                }
            }
        }
    }
    private fun settingsInfo(key: String) {
        val title = when (key) { "presets" -> "집중 시간 프리셋"; "defaultFocus" -> "기본 집중 시간"; "font" -> "글자 크기"; "notifications" -> "알림"; else -> "배경화면" }
        val message = when (key) {
            "defaultFocus" -> "새 할 일에 처음 적용할 집중 방식입니다. 미지정은 타이머 없이, 스탑워치는 경과 시간 측정으로 시작합니다. 최근 설정은 마지막으로 저장·선택·시작한 시간과 방식을 사용합니다. 기존 항목은 바뀌지 않습니다."
            "font" -> "글자 크기는 9단계로 조절합니다. 가운데 단계가 기본 크기입니다. 아래 숫자는 본문 기준 크기이며 제목과 버튼 글자도 비례하여 바뀝니다. 휴대전화의 글자 크기 설정도 함께 적용됩니다. 초기화하면 기본 크기인 16으로 돌아갑니다."
            "presets" -> "할 일 편집창에서 빠르게 선택할 세 가지 시간입니다. 각각 0~180분으로 입력하면 자동으로 저장됩니다. 비어 있거나 범위를 벗어난 입력은 기존 값을 유지합니다. 0분은 타이머를 사용하지 않습니다.\n\n새 할 일의 기본 방식은 기본 집중 시간에서 선택할 수 있습니다. 기존 항목의 시간은 바뀌지 않습니다. 미지정은 타이머 없이 사용하며, 스탑워치는 항목별로 시간을 저장합니다."
            "notifications" -> "앱 알림을 허용하면 진행 시간과 완료 알림을 확인할 수 있습니다. 잠금화면에서도 보려면 휴대전화 설정의 알림 내용 표시를 허용해 주세요.\n\n정확한 완료 알람을 허용하지 않으면 절전 중 알림이 늦을 수 있습니다. 앱을 강제 중지한 뒤에는 다시 열어 주세요."
            else -> "자동 변경을 켜면 집중 선택·시작 시 할 일을 홈과 잠금화면 배경에 적용합니다. 선택한 색은 다음 적용부터 반영됩니다.\n\n자동 변경을 꺼도 아래 미리보기에서 직접 적용할 수 있습니다. 집중 해제 시에는 할 일 문구를 지우고 적용했던 배경색만 남깁니다. 기존 배경 사진을 복원하지는 않습니다."
        }
        AlertDialog.Builder(this).setTitle(title).setMessage(message).apply {
            if (key == "wallpaper") {
                setNegativeButton("닫기", null)
                setPositiveButton("미리보기") { _, _ -> preview() }
            } else setPositiveButton("확인", null)
        }.show()
    }
    private fun settingRow(parent: LinearLayout, title: String, detail: String, action: () -> Unit) {
        parent.addView(flat(if (detail.isEmpty()) title else "$title  ·  $detail", color = ink, action = action).apply { gravity = Gravity.CENTER_VERTICAL or Gravity.START; minimumHeight = dp(42) }, LinearLayout.LayoutParams(-1, -2))
    }
    private fun section(title: String, help: () -> Unit, content: (LinearLayout) -> Unit) {
        if (page.childCount > 0) gap(page, 8)
        row(page).apply {
            addView(text(title, 14f, muted).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, 0, 0) }, LinearLayout.LayoutParams(0, dp(34), 1f))
            addView(flat("") { help() }.apply {
                contentDescription = "$title 안내"
                val icon = getDrawable(R.drawable.ic_info)!!.mutate().apply { setTint(muted); setBounds(0, 0, dp(18), dp(18)) }
                setPadding(dp(8), 0, dp(8), 0); setCompoundDrawables(icon, null, null, null)
            }, LinearLayout.LayoutParams(dp(34), dp(34)))
        }
        content(card(page).apply { setPadding(dp(10), dp(6), dp(10), dp(6)) })
    }
    @Suppress("DEPRECATION") private fun displaySize() = Point().also { windowManager.defaultDisplay.getRealSize(it) }
    private fun applyWallpaper(title: String, automatic: Boolean = true) {
        if (automatic && !store.wallpaperEnabled) return
        val size = displaySize(); val background = store.wallpaperColor; wallpaperBusy = true
        WallpaperRenderer.applyFocus(this, title, size.x, size.y, background, store.selected, automatic) { result ->
            runOnUiThread { if (!isDestroyed) { wallpaperBusy = false; if (result.isFailure) toast("배경화면을 적용하지 못했습니다") } }
        }
    }
    private fun preview() {
        if (wallpaperBusy) return
        val task = selected() ?: run { toast("먼저 집중할 일을 선택해 주세요."); return }
        val size = displaySize(); val width = minOf(size.x, 540); val height = (size.y.toLong() * width / size.x).toInt()
        val bitmap = WallpaperRenderer.render(task.text, width, height, store.wallpaperColor)
        val image = ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }
        AlertDialog.Builder(this).setTitle("홈·잠금화면 미리보기").setView(image).setNegativeButton("취소", null).setPositiveButton("두 화면에 적용") { _, _ -> applyWallpaper(task.text, automatic = false) }.create().apply {
            setOnDismissListener { image.setImageDrawable(null); bitmap.recycle() }; show()
        }
    }
    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        else if (!TimerEngine.notificationsAllowed(this)) toast("설정에서 앱 알림을 허용해 주세요.")
    }
    private fun openSettings(intent: Intent) { try { startActivity(intent) } catch (_: ActivityNotFoundException) { toast("휴대전화의 앱 설정에서 변경해 주세요.") } }
    override fun onResume() {
        super.onResume()
        TimerEngine.sync(this)
        TemporaryReminders(this).sync()
        renderPage()
        calendarUi.refreshDay()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() {
        if (screen == "notes" && notesUi.back()) return
        super.onBackPressed()
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("screen", screen)
        outState.putString("calendarMonth", calendarUi.month.toString()); outState.putString("calendarDate", calendarUi.selectedDate.toString())
        outState.putString("calendarFilter", calendarUi.filter); outState.putString("trashKind", trashKind)
        outState.putBoolean("notesBrowseFolders", notesUi.browseFolders); outState.putString("notesFolderId", notesUi.folderId)
        outState.putBoolean("notesCalendarOpen", notesUi.calendarOpen)
        outState.putString("notesSearchQuery", notesUi.searchQuery)
        outState.putBoolean("notesSelecting", notesUi.selecting); outState.putStringArrayList("notesSelectedMemoIds", notesUi.selectedMemos())
        outState.putBoolean("otherSettingsExpanded", otherSettingsExpanded)
        outState.putBoolean("temporaryRemindersExpanded", temporaryReminderSettings.expanded)
        super.onSaveInstanceState(outState) }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); TimerEngine.sync(this)
        TemporaryReminders(this).sync()
        if (screen == "settings") renderPage()
    }
    // Keep ordinary controls compact, but let text and its containers grow with font size.
    private fun fitTextControls(view: View): Boolean {
        if (view is CalendarMonthView) return false
        var hasText = view is TextView
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                if (fitTextControls(view.getChildAt(index))) hasText = true
            }
        }
        val params = view.layoutParams
        if (hasText && params != null) {
            if (params.height > 0) {
                view.minimumHeight = maxOf(view.minimumHeight, params.height)
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = params
            } else if (view is TextView && view.parent === navigation && params.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                view.minimumHeight = dp(80)
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                view.layoutParams = params
            }
        }
        return hasText
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == BackupImporter.REQUEST_CODE && resultCode == RESULT_OK) {
            data?.data?.let { BackupImporter.select(this, it) { calendarUi.filter = store.lastCalendarCategory; recreate() } } ?: toast("선택한 파일을 확인하지 못했습니다")
        }
        if (requestCode == BackupExporter.REQUEST_CODE && resultCode == RESULT_OK) {
            data?.data?.let { BackupExporter.export(this, it) } ?: toast("파일 저장 위치를 확인하지 못했습니다")
        }
    }
    override fun onDestroy() { if (::calendarUi.isInitialized) calendarUi.dispose(); if (::noteRepository.isInitialized) noteRepository.close(); super.onDestroy() }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row(parent: LinearLayout) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; parent.addView(this) }
    private fun card(parent: LinearLayout) = column().apply { background = shape(Color.WHITE, 8); setPadding(dp(4), dp(4), dp(4), dp(4)); parent.addView(this) }
    private fun shape(fill: Int, radius: Int = 6, stroke: Int? = null) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat(); stroke?.let { setStroke(dp(1), it) } }
    private fun ripple(fill: Int) = RippleDrawable(ColorStateList.valueOf(Color.argb(28, 36, 90, 72)), shape(fill), shape(Color.WHITE))
    // TextViews with a ripple have no native Button elevation, insets, or state animator.
    private fun flat(label: String, fill: Int = Color.TRANSPARENT, color: Int = accent, action: () -> Unit) = TextView(this).apply {
        text = label; textSize = 14f; gravity = Gravity.CENTER; setTextColor(color)
        setPadding(dp(12), dp(4), dp(12), dp(4)); background = ripple(fill)
        isClickable = true; isFocusable = true; setAccessibilityDelegate(object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info); info.className = android.widget.Button::class.java.name
            }
        })
        elevation = 0f; stateListAnimator = null; setOnClickListener { action() }
    }
    private fun text(value: String, size: Float = 16f, color: Int = ink) = TextView(this).apply { text = value; textSize = size; setTextColor(color); setPadding(0, dp(3), 0, dp(3)) }
    private fun numberInput(value: Int) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER; setText(value.toString()); textSize = 16f
        filters = arrayOf(InputFilter.LengthFilter(3)); backgroundTintList = ColorStateList.valueOf(accent); contentDescription = "집중 시간 (분)"
    }
    private fun action(parent: LinearLayout, view: View) { view.minimumHeight = dp(44); parent.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }) }
    private fun gap(parent: LinearLayout, height: Int) { parent.addView(View(this), LinearLayout.LayoutParams(1, dp(height))) }
    private fun toast(message: String) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
}

