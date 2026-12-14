package com.adastra.focuswallpaper.temporary

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import com.adastra.focuswallpaper.NoteUi
import com.adastra.focuswallpaper.TimerEngine
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

internal class TemporaryReminderSettings(
    private val activity: Activity,
    private val requestNotifications: () -> Unit
) {
    private val ui = NoteUi(activity)
    private val reminders = TemporaryReminders(activity)
    var expanded = false

    fun render(parent: LinearLayout) {
        val card = ui.column().apply {
            background = ui.shape(Color.WHITE, 8)
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
        }
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
        val details = ui.column().apply { tag = "temporary:content" }
        val header = ui.button("") {}.apply {
            tag = "temporary:toggle"
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(38)
        }
        fun updateExpanded() {
            header.text = if (expanded) "임시  ▴" else "임시  ▾"
            header.contentDescription = if (expanded) "임시 접기" else "임시 펼치기"
            if (Build.VERSION.SDK_INT >= 30) header.stateDescription = if (expanded) "펼쳐짐" else "접힘"
            details.visibility = if (expanded) View.VISIBLE else View.GONE
        }
        header.setOnClickListener { expanded = !expanded; updateExpanded() }
        card.addView(header, LinearLayout.LayoutParams(-1, -2))
        card.addView(details, LinearLayout.LayoutParams(-1, -2))
        fun fill() {
            details.removeAllViews()
            val saved = reminders.settings()
            val controls = ui.row(details)
            controls.addView(toggle("임시 알림 전체", saved.enabled, "temporary:enabled") { enabled ->
                reminders.setEnabled(enabled)
                if (enabled && !TimerEngine.notificationsAllowed(activity)) requestNotifications()
                fill()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            controls.addView(ui.squareButton("+") { editAlarm(null, ::fill) }.apply {
                tag = "temporary:add"
                contentDescription = "임시 알림 추가"
            })
            if (saved.enabled && !TimerEngine.notificationsAllowed(activity)) {
                details.addView(ui.button("앱 알림 허용") {
                    openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
                })
            } else if (saved.enabled && Build.VERSION.SDK_INT >= 31 && !TimerEngine.exactAllowed(activity)) {
                details.addView(ui.button("정확한 알람 허용 · 현재는 늦을 수 있음") {
                    openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${activity.packageName}")))
                })
            }
            saved.alarms.forEach { alarm ->
                val pattern = when (alarm.mode) {
                    ReminderMode.INTERVAL -> "${alarm.intervalMinutes}분 간격"
                    ReminderMode.CLOCK -> "매시 ${alarm.clockMinute}분"
                }
                val days = DayOfWeek.values().filter { it in alarm.days }.joinToString(" ") { it.shortLabel() }
                val summary = "$days · ${ui.time(alarm.start)}–${ui.time(alarm.end)} · $pattern"
                val key = "temporary:alarm:${alarm.id}"
                val row = ui.row(details)
                val label = ui.button("${alarm.title}\n$summary") { editAlarm(alarm, ::fill) }.apply {
                    tag = "$key:edit"
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    contentDescription = "${alarm.title} 편집, $summary"
                }
                row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(toggle("", alarm.enabled, "$key:enabled") { checked ->
                    reminders.save(alarm.copy(enabled = checked))
                }.apply { contentDescription = "${alarm.title} 사용" }, LinearLayout.LayoutParams(-2, -2))
            }
        }
        fill()
        updateExpanded()
    }

    private fun editAlarm(existing: ReminderAlarm?, refresh: () -> Unit) {
        val original = existing ?: ReminderAlarm(UUID.randomUUID().toString(), title = "")
        val body = ui.column().apply { setPadding(ui.dp(14), ui.dp(4), ui.dp(14), ui.dp(8)) }
        val days = original.days.toMutableSet()
        addWeekdayButtons(body, days)
        val title = EditText(activity).apply {
            hint = "알림 이름"
            contentDescription = "알림 이름"
            tag = "temporary:title"
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(60))
            setText(original.title)
        }
        body.addView(title)
        var start = original.start
        var end = original.end
        fun timeButton(isEnd: Boolean) = ui.button("") {}.apply {
            tag = if (isEnd) "temporary:end" else "temporary:start"
            val label = if (isEnd) "종료" else "시작"
            fun update() { text = "$label ${ui.time(if (isEnd) end else start)}" }
            update()
            setOnClickListener {
                val value = (if (isEnd) end else start) % MINUTES_PER_DAY
                TimePickerDialog(activity, { _, h, m ->
                    val minute = h * 60 + m
                    if (isEnd) end = if (minute == 0) MINUTES_PER_DAY else minute else start = minute
                    update()
                }, value / 60, value % 60, true).show()
            }
        }
        val times = ui.row(body)
        times.addView(timeButton(false), LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(timeButton(true), LinearLayout.LayoutParams(0, -2, 1f))
        val modes = ReminderMode.entries
        val mode = Spinner(activity).apply {
            tag = "temporary:mode"
            contentDescription = "알림 반복 방식"
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, modes.map { it.label })
            setSelection(original.mode.ordinal)
            minimumHeight = ui.dp(44)
        }
        body.addView(mode)
        val interval = minuteInput(original.intervalMinutes, "간격(분)", "temporary:interval")
        val clock = minuteInput(original.clockMinute, "매시 몇 분(0~59)", "temporary:clock-minute")
        body.addView(interval)
        body.addView(clock)
        fun updateMode(selected: Int) {
            interval.visibility = if (modes[selected] == ReminderMode.INTERVAL) View.VISIBLE else View.GONE
            clock.visibility = if (modes[selected] == ReminderMode.CLOCK) View.VISIBLE else View.GONE
        }
        updateMode(original.mode.ordinal)
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = updateMode(position)
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        val sound = toggle("소리", original.sound, "temporary:sound")
        val vibration = toggle("진동", original.vibration, "temporary:vibration")
        val feedback = ui.row(body)
        feedback.addView(sound, LinearLayout.LayoutParams(0, -2, 1f))
        feedback.addView(vibration, LinearLayout.LayoutParams(0, -2, 1f))
        val autoDismiss = toggle("1분 후 알림 자동 닫기", original.autoDismiss, "temporary:auto-dismiss")
        body.addView(autoDismiss, LinearLayout.LayoutParams(-1, -2))
        val error = ui.text("", 13f, 0xffa52a2a.toInt()).apply { visibility = View.GONE }
        body.addView(error)
        val builder = AlertDialog.Builder(activity).setTitle(if (existing == null) "임시 알림 추가" else "임시 알림 편집")
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("취소", null).setPositiveButton("저장", null)
        if (existing != null) builder.setNeutralButton("삭제", null)
        val dialog = builder.create()
        dialog.setOnShowListener {
            if (existing != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(activity).setTitle("‘${existing.title}’ 알림을 삭제할까요?")
                    .setNegativeButton("취소", null).setPositiveButton("삭제") { _, _ ->
                        reminders.remove(existing.id)
                        dialog.dismiss()
                        refresh()
                    }.show()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = title.text.toString().trim()
                if (name.isEmpty()) {
                    title.error = "알림 이름을 입력해 주세요"
                    title.requestFocus()
                    return@setOnClickListener
                }
                val selected = modes[mode.selectedItemPosition]
                val elapsed = interval.text.toString().toIntOrNull()?.takeIf { it in 1 until MINUTES_PER_DAY }
                val minute = clock.text.toString().toIntOrNull()?.takeIf { it in 0..59 }
                val problem = when {
                    days.isEmpty() -> "알림을 받을 요일을 하나 이상 골라 주세요."
                    start >= end -> "같은 요일 안에서 종료 시각을 시작보다 늦게 정해 주세요."
                    selected == ReminderMode.INTERVAL && elapsed == null -> "간격은 1~1439분으로 입력해 주세요."
                    selected == ReminderMode.CLOCK && minute == null -> "매시 알림은 0~59분으로 입력해 주세요."
                    else -> null
                }
                val alarm = original.copy(title = name, days = days.toSet(), mode = selected,
                    intervalMinutes = elapsed ?: original.intervalMinutes, clockMinute = minute ?: original.clockMinute,
                    start = start, end = end, sound = sound.isChecked, vibration = vibration.isChecked,
                    autoDismiss = autoDismiss.isChecked)
                if (problem != null || !alarm.isValid()) {
                    error.text = problem ?: "이 시간대에 알림이 한 번 이상 울리도록 시각이나 분을 조정해 주세요."
                    error.visibility = View.VISIBLE
                    error.post { error.requestRectangleOnScreen(Rect(0, 0, error.width, error.height)) }
                    return@setOnClickListener
                }
                reminders.save(alarm)
                dialog.dismiss()
                refresh()
            }
        }
        dialog.show()
    }

    private fun addWeekdayButtons(parent: LinearLayout, days: MutableSet<DayOfWeek>) {
        val row = ui.row(parent)
        val size = ui.dp(32)
        DayOfWeek.values().forEach { day ->
            val name = day.getDisplayName(TextStyle.FULL, Locale.KOREAN)
            val circle = ui.text(day.shortLabel()).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val button = FrameLayout(activity).apply {
                tag = "temporary:weekday:${day.value}"
                isFocusable = true
                addView(circle, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            }
            fun update() {
                val selected = day in days
                button.isSelected = selected
                button.contentDescription = "$name, ${if (selected) "선택됨" else "선택 안 됨"}"
                circle.setTextColor(if (selected) Color.WHITE else ui.ink)
                circle.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (selected) ui.accent else ui.soft)
                }
            }
            button.setOnClickListener {
                if (!days.add(day)) days.remove(day)
                update()
            }
            update()
            row.addView(button, LinearLayout.LayoutParams(0, ui.dp(48), 1f))
        }
    }

    private fun DayOfWeek.shortLabel() = getDisplayName(TextStyle.NARROW, Locale.KOREAN)

    private fun minuteInput(value: Int, label: String, key: String) = EditText(activity).apply {
        tag = key
        hint = label
        contentDescription = label
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(4))
        isSingleLine = true
        setText(value.toString())
    }

    private fun toggle(label: String, checked: Boolean, key: String, change: ((Boolean) -> Unit)? = null) = Switch(activity).apply {
        tag = key
        text = label
        textSize = 14f
        setTextColor(ui.ink)
        minimumHeight = ui.dp(44)
        setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        isChecked = checked
        if (change != null) setOnCheckedChangeListener { _, value -> change(value) }
    }

    private fun openSettings(intent: Intent) {
        try { activity.startActivity(intent) }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(activity, "휴대전화의 앱 설정에서 변경해 주세요.", Toast.LENGTH_SHORT).show()
        }
    }
}
