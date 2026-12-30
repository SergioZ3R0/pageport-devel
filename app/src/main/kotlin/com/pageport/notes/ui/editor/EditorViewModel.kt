package com.pageport.notes.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pageport.notes.AppContainer
import com.pageport.notes.data.DiagLog
import com.pageport.notes.data.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

data class EditorUiState(
  val loading: Boolean = true,
  val title: String = "",
  val body: String = "",
  val saved: Boolean = true,
  val folder: String = "",
  val preview: Boolean = false,
  /** Task board status ("todo", "in-progress", "on-hold", "done") or "" for a regular note. */
  val status: String = "",
)

class EditorViewModel(
  private val container: AppContainer,
  private val noteId: String,
  /** Folder for a brand-new note; ignored if the note already exists (it keeps its folder). */
  private val initialFolder: String = "",
) : ViewModel() {

  private val repository = container.notesRepository
  private val settings = container.settings
  private val _uiState = MutableStateFlow(EditorUiState())
  val uiState: StateFlow<EditorUiState> = _uiState

  // Text as loaded from the database; used to tell whether the user actually edited something.
  private var loadedTitle: String = ""
  private var loadedBody: String = ""
  private var loadedStatus: String = ""

  // Last snapshot queued for saving; used to ignore openings/closings without edits.
  private var lastQueuedTitle: String? = null
  private var lastQueuedBody: String? = null
  private var lastQueuedStatus: String? = null

  init {
    viewModelScope.launch {
      val existing = repository.find(noteId)
      val title = existing?.title.orEmpty()
      val body = existing?.body.orEmpty()
      val status = existing?.status.orEmpty()
      loadedTitle = title
      loadedBody = body
      loadedStatus = status
      lastQueuedTitle = title
      lastQueuedBody = body
      lastQueuedStatus = status
      _uiState.value =
        EditorUiState(
          loading = false,
          title = title,
          body = body,
          saved = true,
          folder = existing?.folder ?: initialFolder,
          status = status,
        )
    }
  }

  fun togglePreview() {
    _uiState.update { it.copy(preview = !it.preview) }
  }

  fun onTitleChange(value: String) {
    _uiState.update { it.copy(title = value, saved = false) }
    persist()
  }

  fun onBodyChange(value: String) {
    _uiState.update { it.copy(body = value, saved = false) }
    persist()
  }

  /** Changes the task board status; "" turns the note back into a regular note. */
  fun onStatusChange(value: String) {
    val normalized = com.pageport.notes.core.TaskStatus.normalize(value)
    _uiState.update { it.copy(status = normalized, saved = false) }
    persist()
  }

  private fun persist() {
    val snapshot = _uiState.value
    if (snapshot.title == lastQueuedTitle && snapshot.body == lastQueuedBody && snapshot.status == lastQueuedStatus) {
      _uiState.update { it.copy(saved = true) }
      return
    }
    lastQueuedTitle = snapshot.title
    lastQueuedBody = snapshot.body
    lastQueuedStatus = snapshot.status
    viewModelScope.launch {
      repository.saveDraft(noteId, snapshot.title, snapshot.body, folder = initialFolder, status = snapshot.status)
      _uiState.update { current ->
        if (current.title == snapshot.title && current.body == snapshot.body && current.status == snapshot.status) current.copy(saved = true) else current
      }
    }
  }

  private fun hasUserEdits(): Boolean {
    val state = _uiState.value
    return !state.loading && (state.title != loadedTitle || state.body != loadedBody || state.status != loadedStatus)
  }

  /**
   * Called when leaving the editor: writes the latest text synchronously (a local SQLite
   * write that takes a few milliseconds) and schedules a background sync if connected.
   *
   * If the user did not edit anything we must NOT write: a background sync may have pulled a
   * newer version from Drive while the editor was open, and flushing the stale text would
   * overwrite it and produce a bogus conflict.
   */
  fun flush() {
    val state = _uiState.value
    val edits = hasUserEdits()
    DiagLog.log("Editor", "flush note=${noteId.take(8)} userEdits=$edits")
    if (!edits) return
    runBlocking(Dispatchers.IO) { repository.saveDraft(noteId, state.title, state.body, folder = initialFolder, status = state.status) }
    loadedTitle = state.title
    loadedBody = state.body
    loadedStatus = state.status
    if (settings.driveConnected) SyncScheduler.syncNow(container.appContext, container.profileId)
  }

  override fun onCleared() {
    if (hasUserEdits()) {
      val state = _uiState.value
      // Best effort: viewModelScope is already being cancelled here.
      runBlocking(Dispatchers.IO) { repository.saveDraft(noteId, state.title, state.body, folder = initialFolder, status = state.status) }
    }
    super.onCleared()
  }
}
