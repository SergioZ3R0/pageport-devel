package com.pageport.notes.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.pageport.notes.core.AvailableUpdate
import com.pageport.notes.core.LinkKind
import com.pageport.notes.core.LocalFolder
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.Markdown
import com.pageport.notes.core.NoteFormat
import com.pageport.notes.core.PageportLog
import com.pageport.notes.core.ProfileInfo
import com.pageport.notes.core.TaskStatus
import com.pageport.notes.core.UpdateCheck
import com.pageport.notes.core.UpdateChecker
import com.pageport.notes.core.toDocument
import java.nio.file.Paths
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** UI state holder for one profile of the desktop client (Compose snapshot state + coroutines). */
class DesktopController(
  private val container: DesktopContainer,
  val env: DesktopEnvironment,
  private val onExit: () -> Unit = {},
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  // ---- Connection ---------------------------------------------------------------------------
  var connected by mutableStateOf(container.settings.driveConnected && container.auth.usesByo())
  var email by mutableStateOf(container.settings.accountEmail)
  var showSetup by mutableStateOf(!connected)

  var setupClientId by mutableStateOf(container.settings.oauthClientId.orEmpty())
  var setupClientSecret by mutableStateOf(container.settings.oauthClientSecret.orEmpty())
  var setupBusy by mutableStateOf(false)
  var setupMessage by mutableStateOf<String?>(null)
  var setupError by mutableStateOf(false)

  // ---- Data -------------------------------------------------------------------------------
  var allNotes by mutableStateOf<List<LocalNote>>(emptyList())
  var folders by mutableStateOf<List<LocalFolder>>(emptyList())
  var syncState by mutableStateOf<DesktopSyncState>(DesktopSyncState.Idle)

  // ---- Theme (global, shared by all profiles) ---------------------------------------------
  var themePreference by mutableStateOf(env.global.themePreference)
  var showThemeDialog by mutableStateOf(false)

  // ---- Profiles ---------------------------------------------------------------------------
  val profiles: List<ProfileInfo> get() = env.profiles
  val activeProfile: ProfileInfo get() = env.activeProfile
  var showProfilesDialog by mutableStateOf(false)

  // ---- Tabs / editor ----------------------------------------------------------------------
  var openTabs by mutableStateOf<List<String>>(emptyList())
  var activeNoteId by mutableStateOf<String?>(null)
  var editorTitle by mutableStateOf("")
  var editorBody by mutableStateOf("")
  var editorFolder by mutableStateOf("")
  var editorTags by mutableStateOf(emptyList<String>())
  var tagsText by mutableStateOf("")
  var editorStatus by mutableStateOf("")
  var showPreview by mutableStateOf(false)
  var showTaskBoard by mutableStateOf(false)
  var showOutline by mutableStateOf(true)
  var outlineScrollRequest by mutableStateOf(0)
  var outlineScrollIndex by mutableStateOf(0)

  // ---- Sidebar / tree ---------------------------------------------------------------------
  var sidebarVisible by mutableStateOf(true)
  var sidebarWidth by mutableStateOf(280f)
  var selectedFolder by mutableStateOf("")
  var expandedFolders by mutableStateOf(setOf<String>())
  var searchQuery by mutableStateOf("")
  var searchFocusRequest by mutableStateOf(0)

  // ---- Dialogs ----------------------------------------------------------------------------
  var showNewFolderDialog by mutableStateOf(false)
  var noteToMove by mutableStateOf<LocalNote?>(null)
  var noteToDelete by mutableStateOf<LocalNote?>(null)
  var folderToDelete by mutableStateOf<String?>(null)

  // ---- Multi-selection + bulk delete (sidebar "Select" mode) ------------------------------
  data class TreeSelection(val noteIds: Set<String> = emptySet(), val folderPaths: Set<String> = emptySet()) {
    val count: Int get() = noteIds.size + folderPaths.size
    val isEmpty: Boolean get() = noteIds.isEmpty() && folderPaths.isEmpty()
  }

  var selectionMode by mutableStateOf(false)
  var selection by mutableStateOf(TreeSelection())
  var showBulkDeleteDialog by mutableStateOf(false)

  // ---- Undo last delete + update prompts --------------------------------------------------
  data class DeletedBatch(val notes: List<LocalNote>, val folders: List<LocalFolder>, val label: String)

  var lastDeleted by mutableStateOf<DeletedBatch?>(null)
  var availableUpdate by mutableStateOf<AvailableUpdate?>(null)
  var updateMessage by mutableStateOf<String?>(null)
  var updateDownloading by mutableStateOf(false)
  var updateProgress by mutableStateOf<Int?>(null)
  var updateError by mutableStateOf<String?>(null)
  private var updateChecking = false
  var showLogsDialog by mutableStateOf(false)
  var showHelpDialog by mutableStateOf(false)
  private var lastBridgeDiag: String? = null

  val selectionNoteCount: Int get() = selection.noteIds.size
  val selectionFolderCount: Int get() = selection.folderPaths.size

  fun toggleSelectionMode() {
    selectionMode = !selectionMode
    selection = TreeSelection()
    showBulkDeleteDialog = false
    dragState = null
    dropTargetFolder = null
    if (selectionMode) searchQuery = ""
  }

  fun clearSelection() {
    selection = TreeSelection()
  }

  fun isNoteSelected(noteId: String): Boolean = noteId in selection.noteIds

  fun isFolderSelected(path: String): Boolean = path in selection.folderPaths

  fun toggleNoteSelected(noteId: String) {
    selection =
      if (noteId in selection.noteIds) selection.copy(noteIds = selection.noteIds - noteId)
      else selection.copy(noteIds = selection.noteIds + noteId)
  }

  fun toggleFolderSelected(path: String) {
    val normalized = DesktopStore.normalizeFolder(path)
    if (normalized.isEmpty()) return
    selection =
      if (normalized in selection.folderPaths) selection.copy(folderPaths = selection.folderPaths - normalized)
      else selection.copy(folderPaths = selection.folderPaths + normalized)
  }

  /** Folder rows (existing or placeholder) to restore for [folders] and their descendants. */
  private fun captureFolders(folders: List<String>): List<LocalFolder> {
    val rows = container.store.readFolders().associateBy { it.path }
    val result = LinkedHashMap<String, LocalFolder>()
    for (folder in folders) {
      val target = rows[folder]?.takeIf { !it.deleted } ?: LocalFolder(folder, synced = false)
      result[folder] = target
      for (row in rows.values) {
        if (!row.deleted && row.path.startsWith("$folder/") && row.path !in result) result[row.path] = row
      }
    }
    return result.values.toList()
  }

  private fun batchLabel(noteCount: Int, folderCount: Int): String {
    val parts = ArrayList<String>()
    if (noteCount > 0) parts += "$noteCount note" + if (noteCount == 1) "" else "s"
    if (folderCount > 0) parts += "$folderCount folder" + if (folderCount == 1) "" else "s"
    return "Deleted " + if (parts.isEmpty()) "item" else parts.joinToString(" and ")
  }

  /** Deletes every selected note and folder (folders with all their contents). */
  fun deleteSelection() {
    showBulkDeleteDialog = false
    if (selection.isEmpty) return
    val noteIds = selection.noteIds
    val folders = selection.folderPaths
    selectionMode = false
    selection = TreeSelection()
    scope.launch {
      val batch =
        withContext(Dispatchers.IO) {
          // Drop folders nested inside another selected folder (the parent already covers them).
          val keptFolders = ArrayList<String>()
          for (folder in folders.sortedBy { it.length }) {
            if (keptFolders.none { folder == it || folder.startsWith("$it/") }) keptFolders += folder
          }
          val live = container.store.readAll().filter { !it.deleted }
          val affectedNotes = LinkedHashMap<String, LocalNote>()
          for (folder in keptFolders) {
            for (note in live) {
              if (note.folder == folder || note.folder.startsWith("$folder/")) affectedNotes[note.id] = note
            }
          }
          for (id in noteIds) live.firstOrNull { it.id == id }?.let { affectedNotes[it.id] = it }
          val foldersSnapshot = captureFolders(keptFolders)
          for (folder in keptFolders) container.store.deleteFolderWithContents(folder)
          for (id in noteIds) {
            val note = container.store.find(id) ?: continue
            if (note.deleted) continue
            if (keptFolders.any { note.folder == it || note.folder.startsWith("$it/") }) continue
            container.store.delete(id)
          }
          DeletedBatch(affectedNotes.values.toList(), foldersSnapshot, batchLabel(affectedNotes.size, keptFolders.size))
        }
      if (batch.notes.isNotEmpty() || batch.folders.isNotEmpty()) lastDeleted = batch
      refresh()
      if (connected) syncAndRefresh()
    }
  }

  /** Brings back the last deleted notes/folders (and re-uploads/re-creates them if sync already ran). */
  fun undoDelete() {
    val batch = lastDeleted ?: return
    lastDeleted = null
    scope.launch {
      withContext(Dispatchers.IO) {
        for (folder in batch.folders.sortedBy { it.path.length }) {
          // Restoring as unsynced lets SyncEngine confirm the folder in Drive or create it again.
          container.store.upsertFolder(folder.copy(synced = false, deleted = false, movedFrom = null))
        }
        for (note in batch.notes) {
          val current = container.store.find(note.id)
          val stillTombstone = current != null && current.deleted
          val restored =
            if (stillTombstone) {
              // Deletion was not pushed yet: revive the same note (keeps its Drive file identity).
              note.copy(deleted = false, dirty = true)
            } else {
              // Sync already trashed the Drive file and removed the tombstone: upload it again.
              note.copy(
                deleted = false,
                dirty = true,
                driveFileId = null,
                remoteModifiedAt = null,
                syncedHash = null,
                remoteTextHash = null,
              )
            }
          container.store.upsert(restored)
        }
      }
      refresh()
      if (connected) syncAndRefresh()
    }
  }

  // ---- Updates ------------------------------------------------------------------------------

  /** Checks GitHub releases. Silent on automatic failures; manual checks always report a result. */
  fun checkForUpdates(manual: Boolean = false) {
    if (updateChecking) return
    updateChecking = true
    scope.launch {
      val check =
        runCatching { withContext(Dispatchers.IO) { env.updates.check(APP_VERSION) } }
          .getOrElse { UpdateCheck(failed = true) }
      updateChecking = false
      val newer = check.availableUpdate(APP_VERSION)
      if (newer != null) {
        if (manual || UpdateChecker.shouldOfferUpdate(newer.version, APP_VERSION, env.global.skippedUpdateVersion)) {
          updateMessage = null
          updateDownloading = false
          updateProgress = null
          updateError = null
          availableUpdate = newer
        }
      } else if (manual) {
        updateMessage =
          if (check.failed) "Could not check for updates (offline or server unavailable)."
          else "You are on the latest version (Pageport $APP_VERSION)."
      }
    }
  }

  /** Downloads the matching desktop package and runs the platform update helper. */
  fun installUpdate() {
    val update = availableUpdate ?: return
    if (updateDownloading) return
    val location = DesktopUpdater.currentLocation()
    if (location == null) {
      updateError = "Self-update is only available in packaged builds."
      return
    }
    val target =
      DesktopUpdater.selectTarget(
        update,
        installed = DesktopUpdater.isInstalledLocation(location.appDir),
      )
    if (target == null) {
      updateError = "No compatible update package was found for this system."
      return
    }
    scope.launch {
      updateDownloading = true
      updateProgress = null
      updateError = null
      try {
        val file =
          DesktopUpdater.download(target.asset) { percent ->
            scope.launch { updateProgress = percent }
          }
        if (!DesktopUpdater.launchInstaller(location, target, file)) {
          throw IllegalStateException("Could not start the update helper")
        }
        updateDownloading = false
        availableUpdate = null
        onExit()
      } catch (e: Exception) {
        updateDownloading = false
        updateError = "Update failed: ${e.message ?: e.javaClass.simpleName}"
      }
    }
  }

  fun openExternalUrl(url: String) {
    scope.launch { runCatching { DesktopBrowserLauncher().open(url) } }
  }

  /** "Don't show again for this release": hidden until a newer release appears. */
  fun skipUpdateVersion() {
    if (updateDownloading) return
    availableUpdate?.let { env.global.skippedUpdateVersion = it.version }
    updateError = null
    updateProgress = null
    availableUpdate = null
  }

  fun dismissUpdate() {
    if (updateDownloading) return
    updateError = null
    updateProgress = null
    availableUpdate = null
  }

  fun dismissUpdateMessage() {
    updateMessage = null
  }

  // ---- Local mirror (two-way folder bridge) and one-time folder import --------------------
  var localFolder by mutableStateOf(container.settings.localFolder)
  var showFolderDialog by mutableStateOf(false)
  var folderStatus by mutableStateOf<String?>(null)
  var showImportDialog by mutableStateOf(false)
  var importBusy by mutableStateOf(false)
  var importMessage by mutableStateOf<String?>(null)
  private var bridgeBusy = false

  init {
    if (!env.autoUpdateChecked) {
      env.autoUpdateChecked = true
      checkForUpdates(manual = false)
    }
    scope.launch { container.syncManager.state.collect { syncState = it } }
    scope.launch {
      refresh()
      if (connected) {
        container.syncManager.sync()
        refresh()
        email = container.settings.accountEmail
      }
      // Periodic sync while the app stays open.
      while (isActive) {
        delay(5 * 60_000L)
        if (connected) {
          container.syncManager.sync()
          refresh()
          email = container.settings.accountEmail
        }
      }
    }
    // Local mirror: poll every few seconds while a folder is configured.
    scope.launch {
      while (isActive) {
        delay(2_500L)
        if (localFolder != null && !bridgeBusy) runBridgeSync()
      }
    }
  }

  // ---- Local mirror (two-way folder bridge) --------------------------------------------------

  private suspend fun runBridgeSync(): BridgeReport? {
    val folder = localFolder ?: return null
    if (bridgeBusy) return null
    bridgeBusy = true
    return try {
      val target = LocalFolderBridge.normalizeTarget(container.settings.localFolderTarget)
      val report =
        withContext(Dispatchers.IO) {
          container.bridge.sync(Paths.get(folder), rootFolder = target)
        }
      // Log whenever the bridge picture changes (not on every 2.5 s poll).
      val diag =
        "folder='$folder' resolved='${report.resolvedFolder}' target='$target' created=${report.createdDirectory} " +
          "scanned=${report.scanned} unreadable=${report.unreadable} imported=${report.imported} " +
          "exported=${report.exported} removed=${report.removed} normalized=${report.normalized}"
      if (diag != lastBridgeDiag) {
        lastBridgeDiag = diag
        PageportLog.log("Bridge", "status: $diag")
      }
      if (report.hasChanges) {
        refresh()
        if (report.imported > 0) {
          val parts = ArrayList<String>()
          parts += "${report.imported} imported"
          if (report.exported > 0) parts += "${report.exported} exported"
          folderStatus = "Local mirror: " + parts.joinToString(", ")
          if (connected) {
            container.syncManager.sync()
            refresh()
            email = container.settings.accountEmail
          }
        } else {
          folderStatus = "Local mirror: ${report.exported} exported" + if (report.removed > 0) ", ${report.removed} removed" else ""
          refresh()
        }
      } else {
        val idle =
          when {
            report.scanned == 0 && report.createdDirectory -> "Local mirror: folder didn't exist (created empty); check the path"
            report.scanned == 0 -> "Local mirror: no .md files found"
            report.unreadable > 0 -> "Local mirror: ${report.unreadable} unreadable .md file(s)"
            else -> "Local mirror active · ${report.scanned} .md file(s)"
          }
        if (folderStatus == null || folderStatus?.startsWith("Local mirror active") == true || report.scanned == 0 || report.unreadable > 0) {
          folderStatus = idle
        }
        if (report.createdDirectory && report.scanned == 0 && folderStatus != idle) folderStatus = idle
      }
      report
    } catch (e: Exception) {
      PageportLog.log("Bridge", "local mirror sync failed for '$folder' (target='${container.settings.localFolderTarget}'): ${e.javaClass.simpleName}: ${e.message}")
      folderStatus = "Local mirror error: ${e.message ?: e.javaClass.simpleName}"
      null
    } finally {
      bridgeBusy = false
    }
  }

  /** Pageport folder the local mirror maps to ("" = the Pageport root). */
  val localFolderTarget: String
    get() = container.settings.localFolderTarget

  fun configureLocalFolder(path: String?, target: String = "") {
    val raw = path?.trim()?.takeIf { it.isNotEmpty() }
    // Expand ~, $HOME, quotes and relative paths into a real absolute path before saving.
    val cleaned = raw?.let { value -> runCatching { LocalFolderBridge.resolveFolderPath(value).toString() }.getOrElse { value } }
    container.settings.localFolder = cleaned
    container.settings.localFolderTarget = if (cleaned == null) "" else LocalFolderBridge.normalizeTarget(target)
    localFolder = cleaned
    lastBridgeDiag = null
    PageportLog.log("Bridge", "configured local mirror: raw='${path.orEmpty()}' saved='${cleaned.orEmpty()}' target='${container.settings.localFolderTarget}'")
    folderStatus = if (cleaned == null) "Local mirror disabled" else null
    if (cleaned != null) {
      scope.launch { runBridgeSync() }
    }
  }

  fun syncLocalFolderNow() {
    scope.launch { runBridgeSync() }
  }

  fun openImportFolderDialog() {
    importMessage = null
    showImportDialog = true
  }

  fun importLocalFolder(path: String, target: String = "") {
    val raw = path.trim().takeIf { it.isNotEmpty() } ?: return
    if (importBusy) return
    scope.launch {
      importBusy = true
      importMessage = null
      try {
        val resolved = runCatching { LocalFolderBridge.resolveFolderPath(raw) }.getOrElse { Paths.get(raw).toAbsolutePath().normalize() }
        val normalizedTarget = LocalFolderBridge.normalizeTarget(target)
        val report =
          withContext(Dispatchers.IO) {
            if (!java.nio.file.Files.isDirectory(resolved)) {
              null
            } else {
              container.bridge.importFolder(resolved, rootFolder = normalizedTarget)
            }
          }
        if (report == null) {
          importMessage = "Folder not found: $resolved"
          return@launch
        }
        val parts = ArrayList<String>()
        if (report.imported > 0) parts += "${report.imported} new note(s)"
        if (report.updated > 0) parts += "${report.updated} updated"
        if (report.skipped > 0) parts += "${report.skipped} already up to date"
        if (report.unreadable > 0) parts += "${report.unreadable} unreadable"
        importMessage =
          if (report.scanned == 0) {
            "No .md files found in ${report.resolvedFolder}"
          } else {
            "Imported ${report.scanned} .md file(s)" +
              (if (parts.isNotEmpty()) ": " + parts.joinToString(", ") else "") +
              ". Source files were not modified."
          }
        if (report.changed > 0) {
          refresh()
          if (connected) {
            container.syncManager.sync()
            refresh()
            email = container.settings.accountEmail
          }
        }
      } catch (e: Exception) {
        PageportLog.log("Import", "folder import failed for '$raw': ${e.javaClass.simpleName}: ${e.message}")
        importMessage = "Import failed: ${e.message ?: e.javaClass.simpleName}"
      } finally {
        importBusy = false
      }
    }
  }

  // ---- Derived views ------------------------------------------------------------------------

  val allFolderPaths: List<String>
    get() {
      val set = LinkedHashSet<String>()
      for (note in allNotes) if (!note.deleted && note.folder.isNotEmpty()) set.addAll(DesktopStore.ancestorsOf(note.folder))
      for (folder in folders) if (!folder.deleted) set.addAll(DesktopStore.ancestorsOf(folder.path))
      return set.sortedBy { it.lowercase() }
    }

  /** All folders that have notes directly inside [folder]. */
  val allFoldersWithNotes: Map<String, List<LocalNote>>
    get() = allNotes.filter { !it.deleted }.groupBy { it.folder }

  fun notesInFolder(folder: String): List<LocalNote> =
    allNotes.filter { !it.deleted && it.folder == folder }.sortedByDescending { it.updatedAt }

  val searchResults: List<LocalNote>
    get() {
      val raw = searchQuery.trim()
      if (raw.isEmpty()) return emptyList()
      val tagFilters = Regex("tag:(\\S+)").findAll(raw).map { it.groupValues[1].lowercase() }.toList()
      val text = raw.replace(Regex("tag:\\S+"), "").trim()
      return allNotes
        .filter { note ->
          !note.deleted &&
            tagFilters.all { filter -> note.tags.any { it == filter } } &&
            (text.isEmpty() || note.title.contains(text, true) || note.body.contains(text, true) || note.tags.any { it.contains(text, true) })
        }
        .sortedByDescending { it.updatedAt }
    }

  /** One-line excerpt around the current search text for the result list. */
  fun snippetFor(note: LocalNote): String {
    val text = searchQuery.replace(Regex("tag:\\S+"), "").trim()
    if (text.isEmpty()) {
      return note.body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(100).orEmpty()
    }
    val line = note.body.lineSequence().firstOrNull { it.contains(text, ignoreCase = true) }
      ?: note.title
    val index = line.indexOf(text, ignoreCase = true).coerceAtLeast(0)
    val start = (index - 24).coerceAtLeast(0)
    val end = (index + text.length + 48).coerceAtMost(line.length)
    return (if (start > 0) "…" else "") + line.substring(start, end).trim() + (if (end < line.length) "…" else "")
  }

  suspend fun refresh() {
    val notes = withContext(Dispatchers.IO) { container.store.readAll() }
    val folderRows = withContext(Dispatchers.IO) { container.store.readFolders() }
    val oldLive = allNotes.filter { !it.deleted }.mapTo(mutableSetOf()) { it.id }
    val newLive = notes.filter { !it.deleted }.mapTo(mutableSetOf()) { it.id }
    allNotes = notes
    folders = folderRows
    // Close tabs of notes that disappeared (deleted locally/remotely).
    val removed = oldLive - newLive
    if (removed.isNotEmpty()) {
      openTabs = openTabs.filter { it !in removed }
      val active = activeNoteId
      if (active != null && active in removed) {
        val next = openTabs.firstOrNull()
        if (next != null) loadIntoEditor(next, notes) else clearEditor()
      }
    }
    // Keep folder selection / expansion consistent.
    val existing = allFolderPaths.toSet()
    if (selectedFolder.isNotEmpty() && selectedFolder !in existing) selectedFolder = selectedFolder.substringBeforeLast('/', "")
    val staleExpanded = expandedFolders.filter { it in existing }.toSet()
    if (staleExpanded.size != expandedFolders.size) expandedFolders = staleExpanded
    // Drop selected items that no longer exist (deleted here, synced from another device…).
    if (!selection.isEmpty) {
      val selectedNotes = selection.noteIds.filter { it in newLive }.toSet()
      val selectedFolders = selection.folderPaths.filter { it in existing }.toSet()
      if (selectedNotes != selection.noteIds || selectedFolders != selection.folderPaths) {
        selection = TreeSelection(selectedNotes, selectedFolders)
      }
    }
  }

  private fun syncAndRefresh() {
    scope.launch {
      container.syncManager.sync()
      refresh()
      email = container.settings.accountEmail
    }
  }

  // ---- Setup / auth ------------------------------------------------------------------------

  fun signIn() {
    if (setupBusy) return
    setupBusy = true
    setupMessage = null
    setupError = false
    val clientId = setupClientId
    val clientSecret = setupClientSecret
    scope.launch {
      val result = container.auth.signIn(clientId, clientSecret)
      setupBusy = false
      if (result.ok) {
        connected = true
        setupClientId = container.settings.oauthClientId.orEmpty()
        setupClientSecret = container.settings.oauthClientSecret.orEmpty()
        setupMessage = null
        setupError = false
        container.syncManager.sync()
        refresh()
        email = container.settings.accountEmail
        showSetup = false
      } else {
        setupMessage = result.message ?: "Sign-in failed"
        setupError = true
      }
    }
  }

  fun openSetup() {
    setupClientId = container.settings.oauthClientId.orEmpty()
    setupClientSecret = container.settings.oauthClientSecret.orEmpty()
    setupMessage = null
    setupError = false
    showSetup = true
  }

  fun closeSetup() {
    if (connected) showSetup = false
  }

  fun disconnect() {
    container.auth.disconnect()
    connected = false
    email = null
    setupMessage = "Disconnected. Your notes are still on this computer."
    setupError = false
    showSetup = true
  }

  fun refreshNow() = syncAndRefresh()

  // ---- Theme ------------------------------------------------------------------------------

  fun setTheme(preference: String) {
    env.global.themePreference = preference
    themePreference = preference
  }

  // ---- Profiles ---------------------------------------------------------------------------

  val hasOAuthClient: Boolean
    get() = !container.settings.oauthClientId.isNullOrBlank() && !container.settings.oauthClientSecret.isNullOrBlank()

  fun switchProfile(id: String) {
    env.switchProfile(id)
  }

  /** Creates a profile (optionally copying the current OAuth client, never the token) and switches to it. */
  fun createProfile(rawName: String, reuseOAuthClient: Boolean) {
    val id = if (reuseOAuthClient) container.settings.oauthClientId else null
    val secret = if (reuseOAuthClient) container.settings.oauthClientSecret else null
    val created = env.createProfile(rawName, id, secret) ?: return
    env.switchProfile(created.id)
  }

  fun renameProfile(id: String, rawName: String) {
    env.renameProfile(id, rawName)
  }

  fun deleteProfile(id: String) {
    env.deleteProfile(id)
  }

  // ---- Sidebar / tree ---------------------------------------------------------------------

  fun selectFolder(path: String) {
    selectedFolder = path
  }

  fun toggleFolder(path: String) {
    expandedFolders = if (path in expandedFolders) expandedFolders - path else expandedFolders + path
  }

  fun expandFolder(path: String) {
    if (path.isNotEmpty() && path !in expandedFolders) expandedFolders = expandedFolders + path
  }

  fun toggleSidebar() {
    sidebarVisible = !sidebarVisible
  }

  fun requestSearchFocus() {
    sidebarVisible = true
    searchFocusRequest += 1
  }

  fun createFolder(name: String) {
    val target = DesktopStore.normalizeFolder(if (selectedFolder.isEmpty()) name else "${selectedFolder}/$name")
    if (target.isEmpty()) return
    scope.launch {
      withContext(Dispatchers.IO) { container.store.createFolder(target) }
      refresh()
      selectedFolder = target
      expandFolder(target)
      expandedFolders = expandedFolders + DesktopStore.ancestorsOf(target)
      if (connected) syncAndRefresh()
    }
  }

  fun deleteFolder(path: String) {
    val target = DesktopStore.normalizeFolder(path)
    if (target.isEmpty()) return
    scope.launch {
      val batch =
        withContext(Dispatchers.IO) {
          val prefix = "$target/"
          val notes =
            container.store.readAll().filter { !it.deleted && (it.folder == target || it.folder.startsWith(prefix)) }
          val folders = captureFolders(listOf(target))
          container.store.deleteFolderWithContents(target)
          DeletedBatch(notes, folders, batchLabel(notes.size, 1))
        }
      lastDeleted = batch
      if (selectedFolder == target || selectedFolder.startsWith("$target/")) {
        selectedFolder = target.substringBeforeLast('/', "")
      }
      refresh()
      if (connected) syncAndRefresh()
    }
  }

  // ---- Tabs / notes -----------------------------------------------------------------------

  private fun clearEditor() {
    activeNoteId = null
    editorTitle = ""
    editorBody = ""
    editorFolder = ""
    editorTags = emptyList()
    tagsText = ""
    editorStatus = ""
  }

  private fun loadIntoEditor(id: String, notes: List<LocalNote> = allNotes) {
    val note = notes.firstOrNull { it.id == id } ?: return
    activeNoteId = id
    editorTitle = note.title
    editorBody = note.body
    editorFolder = note.folder
    editorTags = note.tags
    tagsText = note.tags.joinToString(", ")
    editorStatus = note.status
    expandFolder(note.folder)
  }

  fun togglePreview() {
    showTaskBoard = false
    showPreview = !showPreview
  }

  fun toggleTaskBoard() {
    showTaskBoard = !showTaskBoard
    if (showTaskBoard) {
      dragState = null
      dropTargetFolder = null
    } else {
      cancelTaskDrag()
    }
  }

  fun toggleOutline() {
    showOutline = !showOutline
  }

  /** Outline click: switch to the rendered preview and scroll to that heading's block. */
  fun jumpToHeading(blockIndex: Int) {
    showPreview = true
    outlineScrollIndex = blockIndex
    outlineScrollRequest += 1
  }

  fun openNote(note: LocalNote) {
    if (note.id !in openTabs) openTabs = openTabs + note.id
    showTaskBoard = false
    cancelTaskDrag()
    loadIntoEditor(note.id)
    searchQuery = ""
  }

  fun activateTab(id: String) {
    if (id == activeNoteId) {
      showTaskBoard = false
      return
    }
    if (allNotes.any { it.id == id && !it.deleted }) {
      showTaskBoard = false
      loadIntoEditor(id)
    }
  }

  fun closeTab(id: String) {
    val index = openTabs.indexOf(id)
    if (index < 0) return
    val remaining = openTabs.filter { it != id }
    openTabs = remaining
    if (activeNoteId == id) {
      val next = remaining.getOrNull(index.coerceAtMost(remaining.size - 1))
      if (next != null) loadIntoEditor(next) else clearEditor()
    }
  }

  fun newNote() {
    val id = UUID.randomUUID().toString()
    openTabs = openTabs + id
    activeNoteId = id
    editorTitle = ""
    editorBody = ""
    editorFolder = selectedFolder
    editorTags = emptyList()
    tagsText = ""
    editorStatus = ""
    showPreview = false
    showTaskBoard = false
    searchQuery = ""
  }

  fun onTagsChange(value: String) {
    tagsText = value
    editorTags = NoteFormat.parseTagsText(value)
    persistDraft()
  }

  fun onStatusChange(value: String) {
    editorStatus = TaskStatus.normalize(value)
    persistDraft()
  }

  /** Tasks for the board: live notes with a non-empty task status. */
  val allTasks: List<LocalNote>
    get() = allNotes.filter { !it.deleted && it.status.isNotEmpty() }

  /** Moves a task to [status] ("" removes it from the board) and queues a Drive sync. */
  fun setTaskStatus(note: LocalNote, status: String) {
    val normalized = TaskStatus.normalize(status)
    scope.launch {
      withContext(Dispatchers.IO) { container.store.setStatus(note.id, normalized) }
      if (activeNoteId == note.id) editorStatus = normalized
      refresh()
      if (connected) syncAndRefresh()
    }
  }

  // ---- Task board drag & drop (drag a card onto another status column) ----------------------

  data class TaskDragState(val noteId: String, val title: String, val fromStatus: String, val position: Offset)

  var taskDrag by mutableStateOf<TaskDragState?>(null)
  var taskDropTarget by mutableStateOf<String?>(null)
  private val taskColumnBounds = mutableMapOf<String, Rect>()

  fun registerTaskColumnBounds(status: String, bounds: Rect) {
    taskColumnBounds[status] = bounds
  }

  fun startTaskDrag(note: LocalNote, position: Offset) {
    taskDrag = TaskDragState(note.id, note.title.ifBlank { "Untitled" }, note.status, position)
    taskDropTarget = null
  }

  fun updateTaskDrag(position: Offset) {
    val current = taskDrag ?: return
    taskDrag = current.copy(position = position)
    taskDropTarget =
      taskColumnBounds.entries
        .firstOrNull { (status, bounds) -> status != current.fromStatus && bounds.contains(position) }
        ?.key
  }

  fun endTaskDrag() {
    val drag = taskDrag
    val target = taskDropTarget
    taskDrag = null
    taskDropTarget = null
    if (drag == null || target == null) return
    val note = allNotes.firstOrNull { it.id == drag.noteId && !it.deleted } ?: return
    if (note.status == target) return
    setTaskStatus(note, target)
  }

  fun cancelTaskDrag() {
    taskDrag = null
    taskDropTarget = null
  }

  fun createTask(title: String, status: String) {
    val clean = title.trim()
    if (clean.isEmpty()) return
    val id = UUID.randomUUID().toString()
    val normalized = TaskStatus.normalize(status).ifEmpty { TaskStatus.TODO }
    scope.launch {
      withContext(Dispatchers.IO) { container.store.saveDraft(id, clean, "", selectedFolder, status = normalized) }
      refresh()
      if (connected) syncAndRefresh()
    }
  }

  fun onTitleChange(value: String) {
    editorTitle = value
    persistDraft()
  }

  fun onBodyChange(value: String) {
    editorBody = value
    persistDraft()
  }

  private fun persistDraft() {
    val id = activeNoteId ?: return
    val title = editorTitle
    val body = editorBody
    val folder = editorFolder
    val tags = editorTags
    val status = editorStatus
    scope.launch {
      withContext(Dispatchers.IO) { container.store.saveDraft(id, title, body, folder, tags = tags, status = status) }
      refresh()
      // A brand-new note that was just saved now appears in the tree.
      if (title.isNotBlank() || body.isNotBlank()) {
        val saved = allNotes.firstOrNull { it.id == id }
        if (saved != null && saved.folder.isNotEmpty()) expandFolder(saved.folder)
      }
    }
  }

  fun deleteNote(note: LocalNote) {
    scope.launch {
      withContext(Dispatchers.IO) { container.store.delete(note.id) }
      lastDeleted = DeletedBatch(listOf(note), emptyList(), batchLabel(1, 0))
      refresh()
      if (connected) syncAndRefresh()
    }
  }

  fun moveNote(note: LocalNote, folder: String) {
    val target = DesktopStore.normalizeFolder(folder)
    scope.launch {
      withContext(Dispatchers.IO) { container.store.moveToFolder(note.id, target) }
      expandFolder(target)
      refresh()
      if (activeNoteId == note.id) editorFolder = target
      if (connected) syncAndRefresh()
    }
  }

  // ---- Links / backlinks --------------------------------------------------------------------

  /** Handles a click on a link in the preview: opens URLs, wiki links and relative `.md` notes. */
  fun openLink(kind: LinkKind, target: String, from: LocalNote?) {
    when (kind) {
      LinkKind.URL -> {
        if (target.startsWith("#")) return
        val url =
          if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) target
          else "https://$target"
        scope.launch { runCatching { DesktopBrowserLauncher().open(url) } }
      }
      LinkKind.WIKI -> {
        val title = target.substringBefore('|').trim()
        if (title.isEmpty()) return
        val existing = allNotes.firstOrNull { !it.deleted && it.title.equals(title, ignoreCase = true) }
        if (existing != null) {
          openNote(existing)
          return
        }
        // Create the linked note in the same folder as the note containing the link.
        val id = UUID.randomUUID().toString()
        val folder = from?.folder ?: selectedFolder
        scope.launch {
          withContext(Dispatchers.IO) { container.store.saveDraft(id, title, "", folder) }
          refresh()
          allNotes.firstOrNull { it.id == id }?.let { created -> openNote(created) }
          if (connected) syncAndRefresh()
        }
      }
      LinkKind.NOTE -> {
        resolveNoteLink(target, from)?.let { openNote(it) }
      }
    }
  }

  fun resolveNoteLink(target: String, from: LocalNote?): LocalNote? {
    val resolved = resolveRelativePath(from?.folder.orEmpty(), target.substringBefore('#').trim())
    val fileName = resolved.substringAfterLast('/')
    val folder = resolved.substringBeforeLast('/', "")
    val live = allNotes.filter { !it.deleted }
    return live.firstOrNull { note ->
      note.folder == folder &&
        (NoteFormat.fileName(note.toDocument()) == fileName ||
          "${NoteFormat.slug(note.title)}.md" == fileName ||
          "${note.title}.md" == fileName)
    } ?: live.firstOrNull { note ->
      NoteFormat.fileName(note.toDocument()) == fileName ||
        "${NoteFormat.slug(note.title)}.md" == fileName ||
        note.title.equals(resolved.removeSuffix(".md"), ignoreCase = true)
    }
  }

  /** Resolves `target` relative to [baseFolder]; both are paths relative to the Pageport root. */
  fun resolveRelativePath(baseFolder: String, target: String): String {
    val parts = ArrayList<String>()
    if (baseFolder.isNotEmpty() && !target.startsWith("/")) {
      baseFolder.split('/').filter { it.isNotEmpty() }.forEach { parts += it }
    }
    for (segment in target.split('/')) {
      when (segment) {
        "", "." -> Unit
        ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
        else -> parts += segment
      }
    }
    return parts.joinToString("/")
  }

  /** Notes that link to the active note (via `[[Title]]` or a relative `.md` link). */
  val backlinks: List<LocalNote>
    get() {
      val current = allNotes.firstOrNull { it.id == activeNoteId && !it.deleted } ?: return emptyList()
      val targetFileName = NoteFormat.fileName(current.toDocument())
      return allNotes.filter { note ->
        if (note.id == current.id || note.deleted) return@filter false
        Markdown.linksIn(note.body).any { link ->
          when (link.kind) {
            LinkKind.WIKI -> current.title.equals(link.target.substringBefore('|').trim(), ignoreCase = true)
            LinkKind.NOTE -> {
              val resolved = resolveRelativePath(note.folder, link.target.substringBefore('#').trim())
              resolved == targetFileName ||
                resolved.substringAfterLast('/') == targetFileName ||
                resolved.removeSuffix(".md").equals(current.title, ignoreCase = true)
            }
            LinkKind.URL -> false
          }
        }
      }
    }

  // ---- Drag & drop (drag a note or a folder onto a folder row) ------------------------------

  enum class DragKind { NOTE, FOLDER }

  /** Something being dragged: note id or folder path, display title and pointer position in root coordinates. */
  data class DragState(val kind: DragKind, val id: String, val title: String, val position: Offset)

  var dragState by mutableStateOf<DragState?>(null)
  var dropTargetFolder by mutableStateOf<String?>(null)
  private val folderDropBounds = mutableMapOf<String, Rect>()

  /** Folder rows report their bounds in root coordinates so drops can be hit-tested. */
  fun registerFolderBounds(path: String, bounds: Rect) {
    folderDropBounds[path] = bounds
  }

  private fun folderIsVisible(path: String): Boolean =
    path.isEmpty() || DesktopStore.ancestorsOf(path).all { it in expandedFolders }

  fun startNoteDrag(note: LocalNote, position: Offset) {
    dragState = DragState(DragKind.NOTE, note.id, note.title.ifBlank { "Untitled" }, position)
    dropTargetFolder = null
  }

  fun startFolderDrag(path: String, position: Offset) {
    val normalized = DesktopStore.normalizeFolder(path)
    if (normalized.isEmpty()) return
    dragState = DragState(DragKind.FOLDER, normalized, normalized.substringAfterLast('/'), position)
    dropTargetFolder = null
  }

  fun updateDrag(position: Offset) {
    val current = dragState ?: return
    dragState = current.copy(position = position)
    val sourceFolder = allNotes.firstOrNull { it.id == current.id }?.folder
    val sourceParent = current.id.substringBeforeLast('/', "")
    dropTargetFolder =
      folderDropBounds.entries
        .firstOrNull { (path, bounds) ->
          val valid =
            when (current.kind) {
              // A note cannot be dropped on the folder it already lives in.
              DragKind.NOTE -> path != sourceFolder
              // A folder cannot be dropped on itself, inside itself or on its current parent.
              DragKind.FOLDER ->
                path != current.id && !path.startsWith("${current.id}/") && path != sourceParent
            }
          valid && folderIsVisible(path) && bounds.contains(position)
        }
        ?.key
  }

  fun endDrag() {
    val drag = dragState
    val target = dropTargetFolder
    dragState = null
    dropTargetFolder = null
    if (drag == null || target == null) return
    when (drag.kind) {
      DragKind.NOTE -> {
        val note = allNotes.firstOrNull { it.id == drag.id && !it.deleted } ?: return
        if (note.folder == target) return
        expandFolder(target)
        moveNote(note, target)
      }
      DragKind.FOLDER -> {
        expandFolder(target)
        moveFolder(drag.id, target)
      }
    }
  }

  fun cancelDrag() {
    dragState = null
    dropTargetFolder = null
  }

  /** Moves/renames a folder (and everything inside) under [newParent] ("" = Pageport root). */
  fun moveFolder(folderPath: String, newParent: String) {
    val old = DesktopStore.normalizeFolder(folderPath)
    if (old.isEmpty()) return
    val parent = DesktopStore.normalizeFolder(newParent)
    if (parent == old || parent.startsWith("$old/")) return
    val newPath = if (parent.isEmpty()) old.substringAfterLast('/') else "$parent/${old.substringAfterLast('/')}"
    if (newPath == old) return
    scope.launch {
      val moved = withContext(Dispatchers.IO) { container.store.moveFolder(old, parent) }
      if (!moved) return@launch
      fun remap(p: String): String =
        when {
          p == old -> newPath
          p.startsWith("$old/") -> newPath + p.removePrefix(old)
          else -> p
        }
      expandedFolders = expandedFolders.map { remap(it) }.toSet() + DesktopStore.ancestorsOf(newPath)
      if (parent.isNotEmpty()) expandedFolders = expandedFolders + parent
      selectedFolder = remap(selectedFolder)
      refresh()
      allNotes.firstOrNull { it.id == activeNoteId }?.let { editorFolder = it.folder }
      if (connected) syncAndRefresh()
    }
  }

  fun dispose() {
    scope.cancel()
  }
}
