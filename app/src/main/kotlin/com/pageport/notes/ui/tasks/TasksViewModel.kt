package com.pageport.notes.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pageport.notes.AppContainer
import com.pageport.notes.core.LocalNote
import com.pageport.notes.data.sync.SyncScheduler
import com.pageport.notes.data.sync.SyncState
import java.util.UUID
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** State holder for the task board of the active profile. */
class TasksViewModel(private val container: AppContainer) : ViewModel() {
  private val repository = container.notesRepository
  private val settings = container.settings
  private val syncManager = container.syncManager
  private val context = container.appContext

  private val profileStore = container.profileStore

  val notes: StateFlow<List<LocalNote>> = repository.allNotes
  val syncState: StateFlow<SyncState> = syncManager.state
  private val _readOnly = kotlinx.coroutines.flow.MutableStateFlow(profileStore.taskBoardReadOnly)
  /** Read-only lock shared by every device/profile setting (persisted locally). */
  val readOnly: StateFlow<Boolean> = _readOnly

  fun setReadOnly(value: Boolean) {
    profileStore.taskBoardReadOnly = value
    _readOnly.value = value
  }

  init {
    viewModelScope.launch {
      repository.load()
      if (settings.driveConnected) {
        SyncScheduler.ensurePeriodic(context, container.profileId)
        syncManager.sync()
      }
    }
  }

  /** Moves a task to [status] ("" removes it from the board) and queues an upload. */
  fun setStatus(noteId: String, status: String) {
    viewModelScope.launch {
      repository.setStatus(noteId, status)
      if (settings.driveConnected) SyncScheduler.syncNow(context, container.profileId)
    }
  }

  fun createTask(title: String, status: String) {
    val clean = title.trim()
    if (clean.isEmpty()) return
    viewModelScope.launch {
      repository.createTask(UUID.randomUUID().toString(), clean, status)
      if (settings.driveConnected) SyncScheduler.syncNow(context, container.profileId)
    }
  }

  /** Syncs with Drive (on resume, manual refresh and every minute while the board is visible). */
  fun refreshFromDrive() {
    if (!settings.driveConnected) return
    if (syncManager.state.value is SyncState.Syncing) return
    viewModelScope.launch { syncManager.sync() }
  }
}
