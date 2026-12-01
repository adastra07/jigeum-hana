package com.adastra.focuswallpaper

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

class NotesUi(
    private val activity: Activity,
    private val repo: NoteRepository,
    private val store: Store,
    private val redraw: (Boolean) -> Unit
) {
    private val ui = NoteUi(activity)
    var browseFolders = false
    var folderId: String? = null
    var calendarOpen = false
    val canAddMemo get() = !browseFolders || !calendarOpen

    private fun refresh(resetScroll: Boolean = false) = redraw(resetScroll)

    fun render(parent: LinearLayout) {
        ui.row(parent).apply {
            listOf("recent" to "최근 메모", "folders" to "폴더").forEach { (key, label) ->
                val selected = (key == "folders") == browseFolders
                addView(ui.button(label, if (selected) ui.soft else Color.TRANSPARENT) {
                    if (!selected) {
                        browseFolders = key == "folders"
                        refresh(resetScroll = true)
                    }
                }.apply {
                    tag = "notes:view:$key"
                    isSelected = selected
                    if (selected) setTextColor(ui.accent)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }

        val folders = repo.folders()
        if (folders.none { it.id == folderId }) folderId = null
        if (!store.showCalendarInNotes) calendarOpen = false
        if (!browseFolders) {
            val recent = repo.ordinaryNotes().sortedByDescending { it.isFavorite }
            renderMemos(parent, recent, folders, "메모가 없습니다", recent = true)
        } else if (calendarOpen) {
            renderFolderHeading(parent, "캘린더 메모", { back() })
            renderMemos(parent, repo.notes(), folders, "캘린더 메모가 없습니다")
        } else {
            renderFolder(parent, folders)
        }
    }

    private fun renderFolder(parent: LinearLayout, folders: List<NoteFolder>) {
        val current = folders.firstOrNull { it.id == folderId }
        renderFolderHeading(parent, current?.let { folderPath(it, folders) } ?: "최상위",
            if (current == null) null else ({ back() }), { editFolder(null) })
        val children = folders.filter { it.parentId == folderId }
        if ((current == null && store.showCalendarInNotes) || children.isNotEmpty()) {
            val card = card(parent)
            if (current == null && store.showCalendarInNotes) {
                folderRow(card, "캘린더 메모", R.drawable.ic_calendar, "notes:calendar-folder", {
                    calendarOpen = true
                    refresh(resetScroll = true)
                })
            }
            children.forEach { folder ->
                folderRow(card, folder.name, R.drawable.ic_folder, "notes:folder:${folder.id}", {
                    folderId = folder.id
                    refresh(resetScroll = true)
                }, { folderMenu(folder) })
            }
        }
        val memos = repo.ordinaryNotesInFolder(folderId)
        if (current == null && memos.isNotEmpty()) {
            parent.addView(ui.text("미분류", 13f, ui.muted).apply { setPadding(ui.dp(4), ui.dp(12), ui.dp(4), 0) })
        }
        renderMemos(parent, memos, folders, if (current == null) "미분류 메모가 없습니다" else "이 폴더에 메모가 없습니다")
    }

    private fun renderFolderHeading(parent: LinearLayout, title: String, up: (() -> Unit)?, add: (() -> Unit)? = null) {
        ui.row(parent).apply {
            if (up != null) addView(ui.button("‹", action = up).apply {
                tag = "notes:up"
                contentDescription = "상위 폴더"
                textSize = 24f
                minimumWidth = ui.dp(44)
            })
            addView(ui.text(title, 14f).apply {
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.START
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (add != null) addView(ui.button("+ 폴더", action = add).apply {
                tag = "notes:add-folder"
                contentDescription = "폴더 추가"
            })
        }
    }

    private fun folderRow(parent: LinearLayout, name: String, icon: Int, key: String,
                          open: () -> Unit, menu: (() -> Unit)? = null) {
        ui.row(parent).apply {
            val label = ui.button(name, action = open).apply {
                tag = key
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minimumHeight = ui.dp(48)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                compoundDrawablePadding = ui.dp(8)
                setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0)
                if (menu != null) setOnLongClickListener { menu(); true }
            }
            addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            if (menu != null) addView(ui.button("⋮", action = menu).apply {
                tag = "$key:menu"
                contentDescription = "$name 폴더 관리"
                textSize = 22f
                minimumWidth = ui.dp(44)
            })
        }
    }

    fun back(): Boolean {
        if (!browseFolders) return false
        if (calendarOpen) {
            calendarOpen = false
        } else {
            val current = folderId ?: return false
            folderId = repo.folders().firstOrNull { it.id == current }?.parentId
        }
        refresh(resetScroll = true)
        return true
    }

    fun addMemo() {
        if (!canAddMemo) return
        activity.startActivity(NoteEditorActivity.ordinaryIntent(activity, folderId = if (browseFolders) folderId else null))
    }

    private fun renderMemos(parent: LinearLayout, notes: List<Note>, folders: List<NoteFolder>, empty: String, recent: Boolean = false) {
        if (notes.isEmpty()) {
            parent.addView(ui.text(empty, 15f, ui.muted).apply {
                setPadding(ui.dp(8), ui.dp(18), ui.dp(8), 0)
                tag = "notes:empty"
            })
            return
        }

        val categories = if (calendarOpen && browseFolders) repo.categories().associate { it.id to it.name } else emptyMap()
        val card = card(parent)
        notes.forEachIndexed { index, note ->
            if (index > 0) card.addView(View(activity).apply { setBackgroundColor(ui.soft) },
                LinearLayout.LayoutParams(-1, ui.dp(1)).apply { marginStart = ui.dp(12); marginEnd = ui.dp(12) })
            ui.row(card).apply {
                tag = "notes:row:${note.id}"
                val detail = note.schedule?.let { "${categories[note.categoryId] ?: "미분류"} · ${ui.scheduleLabel(it)}" }
                    ?: if (recent && note.folderId != null) folderName(note, folders) else null
                addView(memoContent(note, detail), LinearLayout.LayoutParams(0, -2, 1f))
                if (note.schedule == null) addView(ui.button(if (note.isFavorite) "★" else "☆") {
                    repo.setFavorite(note.id, !note.isFavorite)
                    refresh()
                }.apply {
                    tag = "notes:favorite:${note.id}"
                    minimumWidth = ui.dp(44)
                    minimumHeight = ui.dp(44)
                    textSize = 20f
                    isSelected = note.isFavorite
                    setTextColor(if (note.isFavorite) ui.accent else ui.muted)
                    contentDescription = "${note.displayTitle} 즐겨찾기 ${if (note.isFavorite) "해제" else "추가"}"
                })
            }
        }
    }

    private fun card(parent: LinearLayout) = ui.column().apply {
        background = ui.shape(Color.WHITE, 8)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
    }

    private fun memoContent(note: Note, detail: String?) = ui.column().apply {
        tag = "notes:memo:${note.id}"
        minimumHeight = ui.dp(56)
        setPadding(ui.dp(12), ui.dp(8), ui.dp(8), ui.dp(8))
        background = RippleDrawable(ColorStateList.valueOf(0x22245a48), null, ui.shape(Color.WHITE, 8))
        isFocusable = true
        setOnClickListener {
            val intent = if (note.schedule == null) NoteEditorActivity.ordinaryIntent(activity, noteId = note.id)
            else Intent(activity, NoteEditorActivity::class.java).putExtra("noteId", note.id)
            activity.startActivity(intent)
        }
        addView(ui.text(note.displayTitle, 16f).apply {
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (note.title.isNotBlank() && note.body.isNotBlank()) {
            addView(ui.text(note.body.trim().take(160), 13f, ui.muted).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        if (detail != null) addView(ui.text(detail, 12f, ui.muted).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
    }

    private fun folderMenu(folder: NoteFolder) {
        AlertDialog.Builder(activity).setTitle(folder.name)
            .setItems(arrayOf("이름 변경", "폴더 삭제")) { _, index ->
                if (index == 0) editFolder(folder) else confirmRemoveFolder(folder)
            }
            .setNegativeButton("닫기", null).show()
    }

    private fun editFolder(original: NoteFolder?) {
        val parentId = if (original == null) folderId else original.parentId
        val input = EditText(activity).apply {
            hint = "폴더 이름"
            setText(original?.name.orEmpty())
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(24))
            setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(12))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (original == null) "폴더 추가" else "폴더 이름 변경")
            .setView(input).setNegativeButton("취소", null).setPositiveButton("저장", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isBlank()) {
                    input.error = "폴더 이름을 입력해 주세요"
                    return@setOnClickListener
                }
                val occupied = repo.folders(includeTrash = true).any {
                    it.parentId == parentId && it.id != original?.id && it.name.equals(name, ignoreCase = true)
                }
                if (occupied || (parentId == null && name == "캘린더 메모")) {
                    input.error = "같은 위치에서 이미 쓰는 이름입니다"
                    return@setOnClickListener
                }
                repo.saveFolder(original?.copy(name = name) ?: NoteFolder(name = name, parentId = parentId))
                dialog.dismiss()
                refresh()
            }
        }
        dialog.show()
    }

    private fun confirmRemoveFolder(folder: NoteFolder) {
        AlertDialog.Builder(activity).setTitle("‘${folder.name}’ 폴더를 휴지통으로 옮길까요?")
            .setMessage("포함된 메모와 하위 폴더도 함께 옮깁니다.")
            .setNegativeButton("취소", null).setPositiveButton("이동") { _, _ ->
                repo.trashFolder(folder.id, System.currentTimeMillis())
                if (folderId == folder.id) folderId = folder.parentId
                refresh()
                Toast.makeText(activity, "노트 휴지통으로 옮겼습니다", Toast.LENGTH_SHORT).show()
            }.show()
    }

    fun renderTrash(parent: LinearLayout) {
        val folders = repo.folders(includeTrash = true)
        val activeIds = repo.folders().mapTo(mutableSetOf()) { it.id }
        val folderEntries = folders.filter { it.deletedAt > 0 && (it.parentId == null || it.parentId in activeIds) }.map { folder ->
            folder.deletedAt to TrashEntry(folder.name, "폴더 · ${folderPath(folder, folders)}",
                restore = { repo.restoreFolder(folder.id); refresh() },
                delete = { confirmPermanentDelete("‘${folder.name}’ 폴더와 안의 메모·하위 폴더가 모두 삭제됩니다.") {
                    repo.permanentlyDeleteFolder(folder.id)
                } })
        }
        val noteEntries = repo.ordinaryNotes(includeTrash = true).filter {
            it.deletedAt > 0 && (it.folderId == null || it.folderId in activeIds)
        }.map { note ->
            note.deletedAt to TrashEntry(note.displayTitle, "메모 · ${folderName(note, folders)}",
                restore = {
                    repo.get(note.id)?.takeIf { it.schedule == null && it.deletedAt > 0 }?.let { repo.save(it.restore()) }
                    refresh()
                },
                delete = { confirmPermanentDelete(note.displayTitle) { repo.permanentlyDeleteOrdinary(note.id) } })
        }
        val entries = (folderEntries + noteEntries).sortedByDescending { it.first }.map { it.second }
        TrashUi(activity).render(parent, entries) {
            AlertDialog.Builder(activity).setTitle("휴지통을 비울까요?")
                .setMessage("노트 휴지통의 메모와 폴더가 영구 삭제됩니다. 폴더 안의 내용도 함께 삭제됩니다.")
                .setNegativeButton("취소", null).setPositiveButton("비우기") { _, _ ->
                    repo.emptyOrdinaryTrash()
                    refresh()
                    Toast.makeText(activity, "휴지통을 비웠습니다", Toast.LENGTH_SHORT).show()
                }.show().apply { getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(ui.muted) }
        }
    }

    private fun confirmPermanentDelete(message: String, delete: () -> Unit) {
        AlertDialog.Builder(activity).setTitle("영구 삭제할까요?").setMessage(message)
            .setNegativeButton("취소", null).setPositiveButton("삭제") { _, _ ->
                delete()
                refresh()
            }.show()
    }

    private fun folderName(note: Note, folders: List<NoteFolder>): String {
        return folders.firstOrNull { it.id == note.folderId }?.let { folderPath(it, folders) } ?: "미분류"
    }
}
