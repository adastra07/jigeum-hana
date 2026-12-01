package com.adastra.focuswallpaper

fun folderPath(folder: NoteFolder, folders: List<NoteFolder>): String =
    folderPath(folder, folders.associateBy { it.id })

internal fun folderPath(folder: NoteFolder, foldersById: Map<String, NoteFolder>): String =
    generateSequence(folder) { it.parentId?.let(foldersById::get) }
        .toList().asReversed().joinToString(" › ") { it.name }
