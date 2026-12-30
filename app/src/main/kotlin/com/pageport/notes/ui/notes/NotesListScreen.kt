package com.pageport.notes.ui.notes

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pageport.notes.BuildConfig
import com.pageport.notes.R
import com.pageport.notes.core.AvailableUpdate
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.ProfileInfo
import com.pageport.notes.core.SyncSummary
import com.pageport.notes.data.AppLanguage
import com.pageport.notes.data.DiagLog
import com.pageport.notes.data.NotesRepository
import com.pageport.notes.data.sync.SyncState
import com.pageport.notes.ui.theme.ThemeDialog
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesListScreen(
  viewModel: NotesViewModel,
  onOpenNote: (String) -> Unit,
  onCreateNote: (folder: String) -> Unit,
  onOpenSetup: () -> Unit,
  onOpenTasks: () -> Unit,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  // Refresh from Drive whenever we come back to the foreground (e.g. from the Drive web editor).
  LifecycleResumeEffect(Unit) {
    viewModel.onResume()
    onPauseOrDispose {}
  }

  LaunchedEffect(Unit) {
    viewModel.events.collect { event ->
      when (event) {
        is NotesEvent.OpenSetup -> onOpenSetup()
        is NotesEvent.RestartActivity -> (context as? Activity)?.recreate()
        is NotesEvent.ShowMessage -> Toast.makeText(context, event.message, Toast.LENGTH_LONG).show()
      }
    }
  }

  var pendingDelete by remember { mutableStateOf<LocalNote?>(null) }
  var noteToMove by remember { mutableStateOf<LocalNote?>(null) }
  var showDiagnostics by remember { mutableStateOf(false) }
  var showNewFolder by remember { mutableStateOf(false) }
  var fabMenuOpen by remember { mutableStateOf(false) }
  var pendingFolderDelete by remember { mutableStateOf<String?>(null) }
  var showThemeDialog by remember { mutableStateOf(false) }
  var showProfilesDialog by remember { mutableStateOf(false) }
  var showLanguageDialog by remember { mutableStateOf(false) }
  val themePreference by viewModel.themePreference.collectAsStateWithLifecycle()
  val language by viewModel.language.collectAsStateWithLifecycle()
  val updateInfo by viewModel.updateInfo.collectAsStateWithLifecycle()
  val updateInstall by viewModel.updateInstall.collectAsStateWithLifecycle()

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          val title =
            if (state.activeProfile.isDefault) stringResource(R.string.app_name)
            else "${stringResource(R.string.app_name)} · ${state.activeProfile.name}"
          Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
          ),
        actions = {
          TextButton(onClick = onOpenTasks) { Text(stringResource(R.string.tasks_title)) }
          if (state.connected) {
            if (state.syncState is SyncState.Syncing) {
              Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
              }
            } else {
              IconButton(onClick = viewModel::syncNow) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.sync_now))
              }
            }
          }
          AccountMenu(
            state = state,
            onDisconnect = viewModel::disconnect,
            onShowDiagnostics = { showDiagnostics = true },
            onOpenSetup = onOpenSetup,
            onOpenTheme = { showThemeDialog = true },
            onOpenProfiles = { showProfilesDialog = true },
            onOpenLanguage = { showLanguageDialog = true },
            onCheckUpdates = { viewModel.checkForUpdates(manual = true) },
          )
        },
      )
    },
    floatingActionButton = {
      Box(contentAlignment = Alignment.BottomEnd) {
        FloatingActionButton(onClick = { fabMenuOpen = !fabMenuOpen }) {
          Icon(
            imageVector = if (fabMenuOpen) Icons.Default.Close else Icons.Default.Add,
            contentDescription = stringResource(if (fabMenuOpen) R.string.cancel else R.string.add),
          )
        }
        DropdownMenu(expanded = fabMenuOpen, onDismissRequest = { fabMenuOpen = false }) {
          DropdownMenuItem(
            text = { Text(stringResource(R.string.new_note)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_file), contentDescription = null) },
            onClick = {
              fabMenuOpen = false
              onCreateNote(state.currentFolder)
            },
          )
          DropdownMenuItem(
            text = { Text(stringResource(R.string.new_folder)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_folder), contentDescription = null) },
            onClick = {
              fabMenuOpen = false
              showNewFolder = true
            },
          )
        }
      }
    },
  ) { innerPadding ->
    Column(Modifier.padding(innerPadding).fillMaxSize()) {
      SyncBanner(state = state, onConnect = viewModel::connect, onRetry = viewModel::syncNow)

      if (state.currentFolder.isNotEmpty()) {
        Breadcrumbs(currentFolder = state.currentFolder, onNavigate = viewModel::navigateTo)
      }

      if (!state.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      } else if (state.notes.isEmpty() && state.folders.isEmpty()) {
        EmptyState(inFolder = state.currentFolder.isNotEmpty(), modifier = Modifier.weight(1f))
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (state.folders.isNotEmpty()) {
            item(key = "folders") {
              Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                state.folders.forEach { name ->
                  FolderRow(
                    name = name,
                    onClick = { viewModel.openFolder(name) },
                    onDelete = {
                      pendingFolderDelete = if (state.currentFolder.isEmpty()) name else "${state.currentFolder}/$name"
                    },
                  )
                }
              }
            }
          }
          items(state.notes, key = { it.id }) { note ->
            NoteCard(
              note = note,
              onClick = { onOpenNote(note.id) },
              onMove = { noteToMove = note },
              onDelete = { pendingDelete = note },
            )
          }
        }
      }
    }
  }

  pendingDelete?.let { note ->
    AlertDialog(
      onDismissRequest = { pendingDelete = null },
      title = { Text(stringResource(R.string.delete_dialog_title)) },
      text = {
        Text(
          stringResource(
            R.string.delete_dialog_message,
            note.title.ifBlank { stringResource(R.string.untitled) },
          )
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.delete(note.id)
            pendingDelete = null
          }
        ) {
          Text(stringResource(R.string.delete))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) }
      },
    )
  }

  pendingFolderDelete?.let { path ->
    AlertDialog(
      onDismissRequest = { pendingFolderDelete = null },
      title = { Text(stringResource(R.string.delete_folder_dialog_title)) },
      text = { Text(stringResource(R.string.delete_folder_dialog_message, path.substringAfterLast('/'))) },
      confirmButton = {
        TextButton(
          onClick = {
            viewModel.deleteFolder(path)
            pendingFolderDelete = null
          }
        ) {
          Text(stringResource(R.string.delete))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingFolderDelete = null }) { Text(stringResource(R.string.cancel)) }
      },
    )
  }

  noteToMove?.let { note ->
    MoveNoteDialog(
      note = note,
      folders = state.allFolders,
      onDismiss = { noteToMove = null },
      onMove = { folder ->
        viewModel.moveNote(note.id, folder)
        noteToMove = null
      },
    )
  }

  if (showNewFolder) {
    NewFolderDialog(
      onDismiss = { showNewFolder = false },
      onCreate = { name ->
        viewModel.createFolder(name)
        showNewFolder = false
      },
    )
  }

  if (showThemeDialog) {
    ThemeDialog(
      currentPreference = themePreference,
      onSelect = { viewModel.setTheme(it) },
      onDismiss = { showThemeDialog = false },
    )
  }

  if (showLanguageDialog) {
    LanguageDialog(
      current = language,
      onDismiss = { showLanguageDialog = false },
      onSelect = { tag ->
        showLanguageDialog = false
        viewModel.setLanguage(tag)
      },
    )
  }

  if (showProfilesDialog) {
    ProfilesDialog(
      profiles = state.profiles,
      activeProfile = state.activeProfile,
      hasOAuthClient = state.hasOAuthClient,
      onDismiss = { showProfilesDialog = false },
      onSwitch = { id ->
        showProfilesDialog = false
        viewModel.switchProfile(id)
      },
      onCreate = { name, reuse ->
        showProfilesDialog = false
        viewModel.createProfile(name, reuse)
      },
      onRename = { id, name -> viewModel.renameProfile(id, name) },
      onDelete = { id -> viewModel.deleteProfile(id) },
    )
  }

  updateInfo?.let { update ->
    UpdateAvailableDialog(
      update = update,
      currentVersion = BuildConfig.VERSION_NAME,
      installState = updateInstall,
      onInstall = viewModel::installUpdate,
      onSkipVersion = viewModel::skipUpdateVersion,
      onLater = viewModel::dismissUpdate,
    )
  }

  if (showDiagnostics) {
    AlertDialog(
      onDismissRequest = { showDiagnostics = false },
      title = { Text(stringResource(R.string.diagnostics)) },
      text = {
        SelectionContainer {
          Text(
            text = DiagLog.dump().ifEmpty { stringResource(R.string.diagnostics_empty) },
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
          )
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
              ClipData.newPlainText(context.getString(R.string.diagnostics_clip_label), DiagLog.dump())
            )
            Toast.makeText(context, context.getString(R.string.diagnostics_copied), Toast.LENGTH_SHORT).show()
          }
        ) {
          Text(stringResource(R.string.copy))
        }
      },
      dismissButton = {
        TextButton(onClick = { showDiagnostics = false }) { Text(stringResource(R.string.close)) }
      },
    )
  }
}

@Composable
private fun NewFolderDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
  var name by remember { mutableStateOf("") }
  val normalized = NotesRepository.normalizeFolder(name)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.new_folder)) },
    text = {
      OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.folder_name_hint)) },
      )
    },
    confirmButton = {
      TextButton(onClick = { onCreate(normalized) }, enabled = normalized.isNotEmpty()) {
        Text(stringResource(R.string.create))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
    },
  )
}

@Composable
private fun Breadcrumbs(currentFolder: String, onNavigate: (String) -> Unit) {
  val parts = remember(currentFolder) { currentFolder.split('/').filter { it.isNotEmpty() } }
  Row(
    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = stringResource(R.string.root_folder),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier
        .clip(RoundedCornerShape(6.dp))
        .clickable { onNavigate("") }
        .padding(horizontal = 4.dp, vertical = 6.dp),
    )
    var path = ""
    for (part in parts) {
      path = if (path.isEmpty()) part else "$path/$part"
      val target = path
      Text(
        text = "›",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 2.dp),
      )
      Text(
        text = part,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .clickable { onNavigate(target) }
          .padding(horizontal = 4.dp, vertical = 6.dp),
      )
    }
  }
}

@Composable
private fun FolderRow(name: String, onClick: () -> Unit, onDelete: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onClick)
      .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      painter = painterResource(R.drawable.ic_folder),
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.width(14.dp))
    Text(
      text = name,
      style = MaterialTheme.typography.titleSmall,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDelete) {
      Icon(
        imageVector = Icons.Default.Delete,
        contentDescription = stringResource(R.string.delete_folder),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Icon(
      imageVector = Icons.Default.KeyboardArrowRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun MoveNoteDialog(
  note: LocalNote,
  folders: List<String>,
  onDismiss: () -> Unit,
  onMove: (String) -> Unit,
) {
  var newFolder by remember { mutableStateOf("") }
  val normalized = NotesRepository.normalizeFolder(newFolder)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.move_dialog_title)) },
    text = {
      Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
        Text(
          text = note.title.ifBlank { stringResource(R.string.untitled) },
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        FolderChoice(
          label = stringResource(R.string.folder_root_option),
          selected = note.folder.isEmpty(),
          onClick = { onMove("") },
        )
        folders.forEach { folder ->
          FolderChoice(label = folder, selected = note.folder == folder, onClick = { onMove(folder) })
        }
        Spacer(Modifier.height(12.dp))
        HorizontalDivider()
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.new_folder), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
          value = newFolder,
          onValueChange = { newFolder = it },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
          placeholder = { Text(stringResource(R.string.new_folder_hint)) },
        )
        Spacer(Modifier.height(8.dp))
        Button(
          onClick = { onMove(normalized) },
          enabled = normalized.isNotEmpty(),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(stringResource(R.string.create_and_move))
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
    },
  )
}

@Composable
private fun FolderChoice(label: String, selected: Boolean, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .padding(vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = selected, onClick = null)
    Text(text = label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}

@Composable
private fun AccountMenu(
  state: NotesUiState,
  onDisconnect: () -> Unit,
  onShowDiagnostics: () -> Unit,
  onOpenSetup: () -> Unit,
  onOpenTheme: () -> Unit,
  onOpenProfiles: () -> Unit,
  onOpenLanguage: () -> Unit,
  onCheckUpdates: () -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { expanded = true }) {
      Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options))
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      if (state.connected) {
        DropdownMenuItem(
          text = { Text(state.accountEmail ?: stringResource(R.string.account_google_connected)) },
          onClick = {},
          enabled = false,
        )
        DropdownMenuItem(
          text = { Text(stringResource(R.string.disconnect_drive)) },
          onClick = {
            expanded = false
            onDisconnect()
          },
        )
      } else {
        DropdownMenuItem(
          text = { Text(stringResource(R.string.local_only_hint)) },
          onClick = {},
          enabled = false,
        )
      }
      DropdownMenuItem(
        text = { Text(stringResource(R.string.profiles_menu)) },
        onClick = {
          expanded = false
          onOpenProfiles()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.theme_menu)) },
        onClick = {
          expanded = false
          onOpenTheme()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.language_menu)) },
        onClick = {
          expanded = false
          onOpenLanguage()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.setup_menu)) },
        onClick = {
          expanded = false
          onOpenSetup()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.view_diagnostics)) },
        onClick = {
          expanded = false
          onShowDiagnostics()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.update_check)) },
        onClick = {
          expanded = false
          onCheckUpdates()
        },
      )
      DropdownMenuItem(
        text = { Text(stringResource(R.string.version_label, BuildConfig.VERSION_NAME)) },
        onClick = {},
        enabled = false,
      )
    }
  }
}

@Composable
private fun LanguageDialog(current: String, onDismiss: () -> Unit, onSelect: (String) -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.language_dialog_title)) },
    text = {
      Column {
        listOf(
          AppLanguage.SYSTEM to stringResource(R.string.language_system),
          AppLanguage.ENGLISH to stringResource(R.string.language_english),
          AppLanguage.SPANISH to stringResource(R.string.language_spanish),
        ).forEach { (tag, label) ->
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onSelect(tag) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(selected = current == tag, onClick = null)
            Text(label, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
  )
}

@Composable
private fun UpdateAvailableDialog(
  update: AvailableUpdate,
  currentVersion: String,
  installState: UpdateInstallState,
  onInstall: () -> Unit,
  onSkipVersion: () -> Unit,
  onLater: () -> Unit,
) {
  val downloading = installState.downloading
  AlertDialog(
    onDismissRequest = { if (!downloading) onLater() },
    title = { Text(stringResource(R.string.update_dialog_title, update.version)) },
    text = {
      Column(
        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(stringResource(R.string.update_dialog_message, currentVersion, update.version))
        update.releaseName?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        Text(
          stringResource(R.string.update_dialog_hint),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (downloading) {
          LinearProgressIndicator(
            progress = { (installState.progress ?: 0) / 100f },
            modifier = Modifier.fillMaxWidth(),
          )
          Text(
            stringResource(R.string.update_downloading, installState.progress ?: 0),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        installState.error?.let { error ->
          Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
      }
    },
    confirmButton = {
      Button(onClick = onInstall, enabled = !downloading) {
        if (downloading) {
          CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
          Text(stringResource(R.string.update_install_now))
        }
      }
    },
    dismissButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onSkipVersion, enabled = !downloading) { Text(stringResource(R.string.update_skip)) }
        TextButton(onClick = onLater, enabled = !downloading) { Text(stringResource(R.string.update_later)) }
      }
    },
  )
}

@Composable
private fun ProfilesDialog(
  profiles: List<ProfileInfo>,
  activeProfile: ProfileInfo,
  hasOAuthClient: Boolean,
  onDismiss: () -> Unit,
  onSwitch: (String) -> Unit,
  onCreate: (String, Boolean) -> Unit,
  onRename: (String, String) -> Unit,
  onDelete: (String) -> Unit,
) {
  var newName by remember { mutableStateOf("") }
  var reuseClient by remember { mutableStateOf(true) }
  var renamingId by remember { mutableStateOf<String?>(null) }
  var renameText by remember { mutableStateOf("") }
  var deletingId by remember { mutableStateOf<String?>(null) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.profiles_dialog_title)) },
    text = {
      Column(
        Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          stringResource(R.string.profiles_intro),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        profiles.forEach { profile ->
          val isActive = profile.id == activeProfile.id
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            else MaterialTheme.colorScheme.surfaceVariant,
          ) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              if (renamingId == profile.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                  )
                  TextButton(
                    onClick = {
                      onRename(profile.id, renameText)
                      renamingId = null
                    },
                    enabled = renameText.isNotBlank(),
                  ) { Text(stringResource(R.string.profile_save)) }
                  TextButton(onClick = { renamingId = null }) { Text(stringResource(R.string.cancel)) }
                }
              } else {
                Column(Modifier.fillMaxWidth()) {
                  Text(profile.name, style = MaterialTheme.typography.titleSmall)
                  Text(
                    when {
                      isActive -> stringResource(R.string.profile_active)
                      profile.isDefault -> stringResource(R.string.profile_default)
                      else -> stringResource(R.string.profile_separate)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Row(
                  Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.End,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  if (!isActive) {
                    TextButton(onClick = { onSwitch(profile.id) }) { Text(stringResource(R.string.profile_switch)) }
                  }
                  TextButton(onClick = {
                    renamingId = profile.id
                    renameText = profile.name
                    deletingId = null
                  }) { Text(stringResource(R.string.profile_rename)) }
                  if (!profile.isDefault) {
                    TextButton(onClick = {
                      deletingId = if (deletingId == profile.id) null else profile.id
                      renamingId = null
                    }) { Text(stringResource(R.string.profile_delete)) }
                  }
                }
              }
              if (deletingId == profile.id) {
                Text(
                  stringResource(R.string.profile_delete_confirm, profile.name),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                  TextButton(onClick = {
                    onDelete(profile.id)
                    deletingId = null
                  }) { Text(stringResource(R.string.profile_delete_confirm_button)) }
                  TextButton(onClick = { deletingId = null }) { Text(stringResource(R.string.cancel)) }
                }
              }
            }
          }
        }
        HorizontalDivider()
        Text(stringResource(R.string.profile_new), style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
          value = newName,
          onValueChange = { newName = it },
          singleLine = true,
          placeholder = { Text(stringResource(R.string.profile_name_hint)) },
          modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(
            checked = reuseClient && hasOAuthClient,
            onCheckedChange = { reuseClient = it },
            enabled = hasOAuthClient,
          )
          Text(
            stringResource(R.string.profile_reuse_oauth, activeProfile.name),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
          )
        }
        Button(
          onClick = {
            onCreate(newName, reuseClient && hasOAuthClient)
            newName = ""
          },
          enabled = newName.isNotBlank(),
          modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.profile_create)) }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
    },
  )
}

@Composable
private fun SyncBanner(state: NotesUiState, onConnect: () -> Unit, onRetry: () -> Unit) {
  val sync = state.syncState
  val text: String
  val actionLabel: String?
  val action: (() -> Unit)?
  when {
    !state.connected -> {
      text = stringResource(R.string.banner_local_only)
      actionLabel = stringResource(R.string.connect_drive)
      action = onConnect
    }
    sync is SyncState.Syncing -> {
      text = stringResource(R.string.banner_syncing)
      actionLabel = null
      action = null
    }
    sync is SyncState.NeedsAuth -> {
      text = stringResource(R.string.banner_needs_auth)
      actionLabel = stringResource(R.string.reconnect)
      action = onConnect
    }
    sync is SyncState.Error -> {
      text = sync.message
      actionLabel = stringResource(R.string.retry)
      action = onRetry
    }
    sync is SyncState.Success -> {
      text = syncSummaryText(sync.summary, sync.at)
      actionLabel = null
      action = null
    }
    else -> {
      text =
        if (state.lastSyncAt > 0) stringResource(R.string.last_sync, formatTime(state.lastSyncAt))
        else stringResource(R.string.connected_as, state.accountEmail ?: stringResource(R.string.your_google_account))
      actionLabel = null
      action = null
    }
  }

  Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
      )
      if (actionLabel != null && action != null) {
        TextButton(onClick = action) { Text(actionLabel) }
      }
    }
  }
}

@Composable
private fun EmptyState(inFolder: Boolean, modifier: Modifier = Modifier) {
  Column(
    modifier = modifier.fillMaxSize().padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      text = stringResource(if (inFolder) R.string.empty_folder else R.string.empty_title),
      style = MaterialTheme.typography.titleMedium,
    )
    if (!inFolder) {
      Spacer(Modifier.height(8.dp))
      Text(
        text = stringResource(R.string.empty_message),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    }
  }
}

@Composable
private fun NoteCard(note: LocalNote, onClick: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit) {
  var menuOpen by remember { mutableStateOf(false) }
  ElevatedCard(Modifier.fillMaxWidth()) {
    Column(
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(start = 16.dp, top = 8.dp, bottom = 12.dp, end = 4.dp)
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = note.title.ifBlank { stringResource(R.string.untitled) },
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Box {
          IconButton(onClick = { menuOpen = true }) {
            Icon(
              Icons.Default.MoreVert,
              contentDescription = stringResource(R.string.more_options),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.move_to_folder)) },
              onClick = {
                menuOpen = false
                onMove()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.delete_note)) },
              onClick = {
                menuOpen = false
                onDelete()
              },
            )
          }
        }
      }
      if (note.body.isNotBlank()) {
        Text(
          text = note.body.trim(),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(end = 12.dp),
        )
      }
      Spacer(Modifier.height(6.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = formatDateTime(note.updatedAt),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (note.dirty) {
          Spacer(Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.unsynced_changes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary,
          )
        }
      }
    }
  }
}

@Composable
private fun syncSummaryText(summary: SyncSummary, at: Long): String {
  val parts = buildList {
    if (summary.uploaded > 0) add(pluralStringResource(R.plurals.banner_uploaded, summary.uploaded, summary.uploaded))
    if (summary.downloaded > 0) add(pluralStringResource(R.plurals.banner_downloaded, summary.downloaded, summary.downloaded))
    val deleted = summary.deletedRemotely + summary.deletedLocally
    if (deleted > 0) add(pluralStringResource(R.plurals.banner_deleted, deleted, deleted))
    if (summary.conflicts > 0) add(pluralStringResource(R.plurals.banner_conflicts, summary.conflicts, summary.conflicts))
  }
  val base =
    if (parts.isEmpty()) stringResource(R.string.banner_all_synced)
    else stringResource(R.string.banner_synced, parts.joinToString(", "))
  return "$base · ${formatTime(at)}"
}

private fun formatTime(millis: Long): String =
  DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(Date(millis))

private fun formatDateTime(millis: Long): String =
  DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault()).format(Date(millis))
