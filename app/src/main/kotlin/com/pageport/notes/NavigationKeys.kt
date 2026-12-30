package com.pageport.notes

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object NotesList : NavKey

/** [folder] is only used for brand-new notes (it is the folder shown in the list when created). */
@Serializable data class Editor(val noteId: String, val folder: String = "") : NavKey

/** Google Cloud (bring-your-own OAuth client) setup / connection screen. */
@Serializable data object Setup : NavKey

/** Task board (notes with a status in their front matter, grouped in columns). */
@Serializable data object TasksBoard : NavKey
