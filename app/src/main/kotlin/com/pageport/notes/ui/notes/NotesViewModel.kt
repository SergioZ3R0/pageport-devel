package com.pageport.notes.ui.notes

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pageport.notes.AppContainer
import com.pageport.notes.BuildConfig
import com.pageport.notes.PageportApp
import com.pageport.notes.R
import com.pageport.notes.core.AvailableUpdate
import com.pageport.notes.core.LocalFolder
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.ProfileInfo
import com.pageport.notes.core.UpdateCheck
import com.pageport.notes.core.UpdateChecker
import com.pageport.notes.data.AppLanguage
import com.pageport.notes.data.DiagLog
import com.pageport.notes.data.NotesRepository
import com.pageport.notes.data.auth.GoogleAuthManager
import com.pageport.notes.data.sync.SyncScheduler
import com.pageport.notes.data.sync.SyncState
import com.pageport.notes.data.update.ApkUpdater
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NotesUiState(
  val loaded: Boolean = false,
  /** Folder currently shown, "" is the root of Pageport. */
  val currentFolder: String = "",
  /** Notes directly inside [currentFolder]. */
  val notes: List<LocalNote> = emptyList(),
  /** Names of the immediate subfolders of [currentFolder]. */
  val folders: List<String> = emptyList(),
  /** Every folder path that exists (for the "move to folder" dialog). */
  val allFolders: List<String> = emptyList(),
  val connected: Boolean = false,
  val accountEmail: String? = null,
  val syncState: SyncState = SyncState.Idle,
  val lastSyncAt: Long = 0L,
  val activeProfile: ProfileInfo = ProfileInfo(ProfileInfo.DEFAULT_PROFILE_ID, ProfileInfo.DEFAULT_PROFILE_NAME),
  val profiles: List<ProfileInfo> = emptyList(),
  val hasOAuthClient: Boolean = false,
)

data class UpdateInstallState(
  val downloading: Boolean = false,
  val progress: Int? = null,
  val error: String? = null,
)

sealed interface NotesEvent {
  data object OpenSetup : NotesEvent

  /** The active profile changed or was deleted: recreate the Activity with the new container. */
  data object RestartActivity : NotesEvent

  data class ShowMessage(val message: String) : NotesEvent
}

private data class AccountUi(val connected: Boolean, val email: String?, val hasOAuthClient: Boolean)

private data class FolderSlice(
  val loaded: Boolean,
  val notes: List<LocalNote>,
  val folders: List<LocalFolder>,
  val current: String,
)

class NotesViewModel(private val container: AppContainer) : ViewModel() {

  private val repository = container.notesRepository
  private val settings = container.settings
  private val authManager = container.authManager
  private val syncManager = container.syncManager
  private val context = container.appContext
  private val app = container.appContext as PageportApp
  private val profileStore = container.profileStore

  private val loaded = MutableStateFlow(false)
  private val currentFolder = MutableStateFlow("")
  private val account = MutableStateFlow(accountUi())

  private fun accountUi(): AccountUi =
    AccountUi(
      connected = settings.driveConnected,
      email = settings.accountEmail,
      hasOAuthClient = !settings.oauthClientId.isNullOrBlank() && !settings.oauthClientSecret.isNullOrBlank(),
    )
  private val _events = MutableSharedFlow<NotesEvent>(extraBufferCapacity = 8)
  val events: SharedFlow<NotesEvent> = _events

  private val _updateInfo = MutableStateFlow<AvailableUpdate?>(null)
  /** Newer GitHub release to prompt about (null when none or dismissed). */
  val updateInfo: StateFlow<AvailableUpdate?> = _updateInfo
  private val _updateInstall = MutableStateFlow(UpdateInstallState())
  val updateInstall: StateFlow<UpdateInstallState> = _updateInstall
  private var updateChecking = false

  private val sliceFlow =
    combine(loaded, repository.allNotes, repository.folders, currentFolder) { isLoaded, all, folders, folder ->
      FolderSlice(isLoaded, all, folders, folder)
    }
  private val profileFlow =
    combine(profileStore.profiles, profileStore.activeIdFlow) { profiles, activeId ->
      profiles.firstOrNull { it.id == activeId } ?: profiles.first()
    }

  val uiState: StateFlow<NotesUiState> =
    combine(
      combine(sliceFlow, syncManager.state, account) { slice, sync, acc -> Triple(slice, sync, acc) },
      profileFlow,
    ) { triple, profile ->
      val slice = triple.first
      val sync = triple.second
      val acc = triple.third
        val folder = slice.current
        val allFolderSet = LinkedHashSet<String>()
        for (note in slice.notes) {
          if (!note.deleted) allFolderSet.addAll(ancestorsOf(note.folder))
        }
        for (folder in slice.folders) {
          if (!folder.deleted) allFolderSet.addAll(ancestorsOf(folder.path))
        }
        val allFolders = allFolderSet.sortedBy { it.lowercase() }
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val notesHere = slice.notes.filter { !it.deleted && it.folder == folder }.sortedByDescending { it.updatedAt }
        val subfolders =
          allFolders
            .filter { it.length > prefix.length && it.startsWith(prefix) }
            .map { it.substring(prefix.length) }
            .filter { !it.contains('/') }
        NotesUiState(
          loaded = slice.loaded,
          currentFolder = folder,
          notes = notesHere,
          folders = subfolders,
          allFolders = allFolders,
          connected = acc.connected,
          accountEmail = acc.email,
          syncState = sync,
          lastSyncAt = settings.lastSyncAt,
          activeProfile = profile,
          profiles = profileStore.profiles.value,
          hasOAuthClient = acc.hasOAuthClient,
        )
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotesUiState())

  init {
    viewModelScope.launch {
      repository.load()
      loaded.value = true
      if (settings.driveConnected) {
        SyncScheduler.ensurePeriodic(container.appContext, container.profileId)
        syncManager.sync()
        account.value = accountUi()
      }
    }
    if (!app.autoUpdateChecked) {
      app.autoUpdateChecked = true
      checkForUpdates(manual = false)
    }
  }

  // ---- Updates ------------------------------------------------------------------------------

  /** Checks GitHub releases; silent on automatic failures, manual checks always report back. */
  fun checkForUpdates(manual: Boolean = false) {
    if (updateChecking) return
    updateChecking = true
    viewModelScope.launch {
      val check =
        runCatching { app.updateChecker.check(BuildConfig.VERSION_NAME) }.getOrElse { UpdateCheck(failed = true) }
      updateChecking = false
      val newer = check.availableUpdate(BuildConfig.VERSION_NAME)
      if (newer != null) {
        val skipped = profileStore.skippedUpdateVersion
        if (manual || UpdateChecker.shouldOfferUpdate(newer.version, BuildConfig.VERSION_NAME, skipped)) {
          _updateInstall.value = UpdateInstallState()
          _updateInfo.value = newer
        }
      } else if (manual) {
        val message =
          if (check.failed) context.getString(R.string.update_check_failed)
          else context.getString(R.string.update_up_to_date)
        _events.tryEmit(NotesEvent.ShowMessage(message))
      }
    }
  }

  /** Downloads the matching release APK and opens the Android package installer. */
  fun installUpdate() {
    val update = _updateInfo.value ?: return
    if (_updateInstall.value.downloading) return
    val app = container.appContext.applicationContext as Application
    val asset = UpdateChecker.apkAsset(update, devel = BuildConfig.APPLICATION_ID.endsWith(".devel"))
    if (asset == null) {
      _updateInstall.value = UpdateInstallState(error = context.getString(R.string.update_no_apk))
      return
    }
    if (!ApkUpdater.canInstall(app)) {
      _updateInstall.value = UpdateInstallState(error = context.getString(R.string.update_allow_install))
      runCatching { ApkUpdater.openInstallPermissionSettings(app) }
        .onFailure { _updateInstall.value = UpdateInstallState(error = it.message ?: it.javaClass.simpleName) }
      return
    }
    viewModelScope.launch {
      _updateInstall.value = UpdateInstallState(downloading = true, progress = null)
      runCatching {
          ApkUpdater.download(app, asset.downloadUrl) { percent ->
            _updateInstall.value = UpdateInstallState(downloading = true, progress = percent)
          }
        }
        .onSuccess { apk ->
          _updateInstall.value = UpdateInstallState()
          runCatching { ApkUpdater.install(app, apk) }
            .onSuccess { _updateInfo.value = null }
            .onFailure { error ->
              _updateInstall.value = UpdateInstallState(error = error.message ?: error.javaClass.simpleName)
            }
        }
        .onFailure { error ->
          _updateInstall.value =
            UpdateInstallState(
              error = context.getString(R.string.update_install_error, error.message ?: error.javaClass.simpleName)
            )
        }
    }
  }

  /** "Don't show again for this release": hidden until a newer release appears. */
  fun skipUpdateVersion() {
    if (_updateInstall.value.downloading) return
    _updateInfo.value?.let { profileStore.skippedUpdateVersion = it.version }
    _updateInstall.value = UpdateInstallState()
    _updateInfo.value = null
  }

  fun dismissUpdate() {
    if (_updateInstall.value.downloading) return
    _updateInstall.value = UpdateInstallState()
    _updateInfo.value = null
  }

  fun syncNow() {
    viewModelScope.launch { syncManager.sync() }
  }

  /** Called every time the notes list comes back to the foreground (e.g. returning from Drive). */
  fun onResume() {
    account.value = accountUi()
    if (authManager.hasPendingOAuth()) {
      // A sign-in started from the list: the browser granted access, finish the token exchange now.
      viewModelScope.launch {
        when (val outcome = authManager.completePendingSignIn()) {
          is GoogleAuthManager.AuthOutcome.Success -> onConnected()
          is GoogleAuthManager.AuthOutcome.Failure -> _events.tryEmit(NotesEvent.ShowMessage(outcome.message))
          else -> Unit
        }
      }
      return
    }
    if (settings.driveConnected && syncManager.state.value !is SyncState.Syncing) {
      viewModelScope.launch {
        syncManager.sync()
        account.value = accountUi()
      }
    }
  }

  // ---- Folder navigation -----------------------------------------------------------------

  fun openFolder(name: String) {
    val base = currentFolder.value
    currentFolder.value = if (base.isEmpty()) name else "$base/$name"
  }

  fun navigateTo(path: String) {
    currentFolder.value = NotesRepository.normalizeFolder(path)
  }

  fun moveNote(noteId: String, folder: String) {
    viewModelScope.launch {
      repository.moveToFolder(noteId, folder)
      repairCurrentFolder()
      if (settings.driveConnected) SyncScheduler.syncNow(container.appContext, container.profileId)
    }
  }

  /** Creates a folder inside the current folder (use "/" for nested subfolders). */
  fun createFolder(name: String) {
    val base = currentFolder.value
    val target = NotesRepository.normalizeFolder(if (base.isEmpty()) name else "$base/$name")
    if (target.isEmpty()) return
    viewModelScope.launch {
      repository.createFolder(target)
      if (settings.driveConnected) SyncScheduler.syncNow(container.appContext, container.profileId)
    }
  }

  /** Deletes a folder with everything inside it (notes and subfolders go to the Drive trash on sync). */
  fun deleteFolder(path: String) {
    val target = NotesRepository.normalizeFolder(path)
    if (target.isEmpty()) return
    viewModelScope.launch {
      repository.deleteFolder(target)
      repairCurrentFolder()
      if (settings.driveConnected) SyncScheduler.syncNow(container.appContext, container.profileId)
    }
  }

  private fun repairCurrentFolder() {
    val folder = currentFolder.value
    if (folder.isEmpty()) return
    val exists =
      repository.allNotes.value.any { !it.deleted && (it.folder == folder || it.folder.startsWith("$folder/")) } ||
        repository.folders.value.any { !it.deleted && (it.path == folder || it.path.startsWith("$folder/")) }
    if (!exists) currentFolder.value = folder.substringBeforeLast('/', "")
  }

  // ---- Google Drive connection -----------------------------------------------------------

  /**
   * "Connect Google Drive" / "Reconnect".
   * With a configured BYO OAuth client (Desktop app client from the user's own Google Cloud
   * project) this runs the loopback + PKCE sign-in directly. Without it, the user is sent to
   * the Google Cloud setup screen.
   */
  fun connect() {
    val clientId = settings.oauthClientId
    val clientSecret = settings.oauthClientSecret
    if (clientId.isNullOrBlank() || clientSecret.isNullOrBlank()) {
      viewModelScope.launch { _events.emit(NotesEvent.OpenSetup) }
      return
    }
    viewModelScope.launch {
      when (val outcome = authManager.signInWithOAuthClient(clientId, clientSecret)) {
        is GoogleAuthManager.AuthOutcome.Success -> onConnected()
        is GoogleAuthManager.AuthOutcome.AwaitingForeground ->
          _events.emit(NotesEvent.ShowMessage(context.getString(R.string.setup_pending_foreground)))
        is GoogleAuthManager.AuthOutcome.Failure -> _events.emit(NotesEvent.ShowMessage(outcome.message))
        is GoogleAuthManager.AuthOutcome.NeedsResolution -> _events.emit(NotesEvent.OpenSetup)
      }
    }
  }

  private suspend fun onConnected() {
    DiagLog.log("UI", "onConnected: driveConnected=${settings.driveConnected}")
    account.value = accountUi()
    SyncScheduler.ensurePeriodic(container.appContext, container.profileId)
    val result = syncManager.sync()
    // The email is fetched during sync if Google didn't return it with the token.
    account.value = accountUi()
    if (result is SyncState.Error) {
      _events.tryEmit(NotesEvent.ShowMessage(result.message))
    }
  }

  fun delete(noteId: String) {
    viewModelScope.launch {
      repository.delete(noteId)
      repairCurrentFolder()
      if (settings.driveConnected) SyncScheduler.syncNow(container.appContext, container.profileId)
    }
  }

  /** Stored global theme preference: "system" or a ThemeId storage key. */
  val themePreference: StateFlow<String?> = profileStore.themeFlow

  fun setTheme(preference: String) {
    profileStore.themePreference = preference
  }

  /** App language: "system" (default), "en" or "es". Recreates the Activity to relabel the UI. */
  val language: StateFlow<String> = profileStore.languageFlow

  fun setLanguage(tag: String) {
    profileStore.language = tag
    AppLanguage.applyToApplication(context, tag)
    _events.tryEmit(NotesEvent.RestartActivity)
  }

  fun disconnect() {
    authManager.disconnect()
    account.value = accountUi()
    syncManager.reset()
    SyncScheduler.cancelProfile(container.appContext, container.profileId)
    _events.tryEmit(NotesEvent.ShowMessage(context.getString(R.string.msg_disconnected)))
  }

  // ---- Profiles ---------------------------------------------------------------------------

  fun switchProfile(profileId: String) {
    if (profileId == profileStore.activeId) return
    app.switchProfile(profileId)
    _events.tryEmit(NotesEvent.RestartActivity)
  }

  /** Creates a profile (optionally reusing this profile's OAuth client) and switches to it. */
  fun createProfile(rawName: String, reuseOAuthClient: Boolean) {
    val created = app.createProfile(rawName, reuseOAuthClient) ?: return
    app.switchProfile(created.id)
    _events.tryEmit(NotesEvent.RestartActivity)
  }

  fun renameProfile(profileId: String, rawName: String) {
    profileStore.rename(profileId, rawName)
  }

  fun deleteProfile(profileId: String) {
    val wasActive = profileStore.activeId == profileId
    if (!app.deleteProfile(profileId)) return
    if (wasActive) _events.tryEmit(NotesEvent.RestartActivity)
  }

  companion object {
    /** "Work/2026" -> ["Work", "Work/2026"]; "" -> []. */
    fun ancestorsOf(folder: String): List<String> {
      if (folder.isEmpty()) return emptyList()
      val result = ArrayList<String>()
      var acc = ""
      for (part in folder.split('/')) {
        if (part.isEmpty()) continue
        acc = if (acc.isEmpty()) part else "$acc/$part"
        result += acc
      }
      return result
    }
  }
}
