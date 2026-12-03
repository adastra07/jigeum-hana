package com.adastra.focuswallpaper

import android.app.Activity
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import java.time.LocalDate

internal class TaskRoutineEditor(private val activity: Activity, private val original: TaskRoutine?) {
    private val ui = NoteUi(activity)
    val toggle = Switch(activity).apply {
        tag = "tasks:routine-toggle"
        text = "루틴화"
        isChecked = original != null
        minimumHeight = ui.dp(44)
    }
    private val period = Spinner(activity).apply {
        tag = "tasks:routine-period"
        contentDescription = "반복 방식"
        minimumHeight = ui.dp(44)
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, listOf("일 간격", "매월", "매주"))
        setSelection(original?.period?.ordinal ?: 0)
    }
    private val interval = number("일 간격", RoutinePeriod.INTERVAL, 4)
    private val monthDay = number("매월 반복 날짜", RoutinePeriod.MONTHLY, 2)
    private val skip = Switch(activity).apply {
        tag = "tasks:routine-skip-month"
        text = "날짜 없는 달은 건너뛰기"
        minimumHeight = ui.dp(44)
        isChecked = original?.skipShortMonths == true
    }
    private val weekdays = listOf("월", "화", "수", "목", "금", "토", "일").mapIndexed { index, day ->
        CheckBox(activity).apply {
            text = day
            tag = "tasks:routine-weekday:$index"
            contentDescription = "${day}요일"
            minimumHeight = ui.dp(44)
            val mask = if (original?.period == RoutinePeriod.WEEKLY) original.value else 1 shl (LocalDate.now().dayOfWeek.value - 1)
            isChecked = mask and (1 shl index) != 0
        }
    }
    val body = ui.column().apply {
        addView(period)
        val intervalRow = ui.row(this).apply {
            addView(interval, LinearLayout.LayoutParams(ui.dp(72), -2))
            addView(ui.text("일마다"))
        }
        val monthly = ui.column().apply {
            ui.row(this).apply {
                addView(monthDay, LinearLayout.LayoutParams(ui.dp(72), -2))
                addView(ui.text("일에 체크 해제"))
            }
            addView(skip)
        }
        addView(monthly)
        val weekly = ui.column().apply {
            weekdays.chunked(4).forEach { group -> ui.row(this).apply { group.forEach { addView(it) } } }
        }
        addView(weekly)
        fun refresh() {
            visibility = if (toggle.isChecked) View.VISIBLE else View.GONE
            listOf(intervalRow, monthly, weekly).forEachIndexed { index, view ->
                view.visibility = if (index == period.selectedItemPosition.coerceAtLeast(0)) View.VISIBLE else View.GONE
            }
        }
        toggle.setOnCheckedChangeListener { _, _ -> refresh() }
        period.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refresh()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        refresh()
    }

    private fun number(label: String, mode: RoutinePeriod, digits: Int) = EditText(activity).apply {
        tag = "tasks:routine-${mode.key}"
        contentDescription = label
        inputType = InputType.TYPE_CLASS_NUMBER
        filters = arrayOf(InputFilter.LengthFilter(digits))
        setText(original?.takeIf { it.period == mode }?.value?.toString() ?: "1")
        minimumHeight = ui.dp(44)
    }

    fun read(today: LocalDate): TaskRoutine? {
        if (!toggle.isChecked) return null
        val mode = RoutinePeriod.entries[period.selectedItemPosition.coerceAtLeast(0)]
        val value = when (mode) {
            RoutinePeriod.INTERVAL -> readNumber(interval, TaskRoutine.MAX_INTERVAL) ?: return null
            RoutinePeriod.MONTHLY -> readNumber(monthDay, 31) ?: return null
            RoutinePeriod.WEEKLY -> weekdays.foldIndexed(0) { index, mask, day ->
                if (day.isChecked) mask or (1 shl index) else mask
            }.also {
                if (it == 0) { Toast.makeText(activity, "요일을 하나 이상 골라 주세요", Toast.LENGTH_SHORT).show(); return null }
            }
        }
        val skipShortMonths = mode == RoutinePeriod.MONTHLY && skip.isChecked
        return original?.takeIf { it.period == mode && it.value == value && it.skipShortMonths == skipShortMonths }
            ?: TaskRoutine(mode, value, today, skipShortMonths)
    }

    private fun readNumber(input: EditText, max: Int): Int? =
        input.text.toString().toIntOrNull()?.takeIf { it in 1..max }.also {
            if (it == null) input.error = "1~${max}일"
        }
}
