package com.pageport.notes.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import com.pageport.notes.core.AvailableUpdate
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.Markdown
import com.pageport.notes.core.SyncSummary
import com.pageport.notes.core.TaskStatus
import com.pageport.notes.core.ThemeCatalog
import com.pageport.notes.core.ThemeId
import com.pageport.notes.core.ThemePalette
import java.awt.Cursor
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private const val SETUP_STEPS =
  "1. Open console.cloud.google.com and create (or pick) a project.\n" +
    "2. Enable the Google Drive API.\n" +
    "3. Configure the OAuth consent screen (External), add your Gmail as a test user, add the scope …/auth/drive.file and publish the app to production when you are ready.\n" +
    "4. Credentials → Create credentials → OAuth client ID → Desktop app. Copy the Client ID and the Client secret."

@Composable
fun DesktopApp(controller: DesktopController) {
  Box(Modifier.fillMaxSize()) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      if (controller.showSetup) SetupPane(controller) else MainShell(controller)
    }
    controller.dragState?.let { drag -> DragGhost(drag) }
    controller.taskDrag?.let { drag -> TaskDragGhost(drag) }
  }
  if (controller.showThemeDialog) {
    DesktopThemeDialog(
      currentPreference = controller.themePreference,
      onSelect = { controller.setTheme(it) },
      onDismiss = { controller.showThemeDialog = false },
    )
  }
  controller.availableUpdate?.let { update ->
    UpdateAvailableDialog(
      update = update,
      downloading = controller.updateDownloading,
      progress = controller.updateProgress,
      error = controller.updateError,
      onInstall = controller::installUpdate,
      onSkip = controller::skipUpdateVersion,
      onLater = controller::dismissUpdate,
    )
  }
  controller.updateMessage?.let { message ->
    AlertDialog(
      onDismissRequest = controller::dismissUpdateMessage,
      title = { Text("Updates") },
      text = { Text(message) },
      confirmButton = { TextButton(onClick = controller::dismissUpdateMessage) { Text("OK") } },
    )
  }
}

@Composable
private fun UpdateAvailableDialog(
  update: AvailableUpdate,
  downloading: Boolean,
  progress: Int?,
  error: String?,
  onInstall: () -> Unit,
  onSkip: () -> Unit,
  onLater: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = { if (!downloading) onLater() },
    title = { Text("Update available: Pageport ${update.version}") },
    text = {
      Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "You have Pageport $APP_VERSION installed. Version ${update.version} is available.",
          style = MaterialTheme.typography.bodyMedium,
        )
        update.releaseName?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        Text(
          "Click Update now to download and install the update automatically. The app will restart when it finishes. If you skip this release you won't be reminded again until a newer version comes out.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (downloading) {
          LinearProgressIndicator(
            progress = { (progress ?: 0) / 100f },
            modifier = Modifier.fillMaxWidth(),
          )
          Text(
            if (progress != null) "Downloading… $progress%" else "Downloading…",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        error?.let {
          Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
      }
    },
    confirmButton = {
      Button(onClick = onInstall, enabled = !downloading) {
        if (downloading) {
          CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
          Text("Update now")
        }
      }
    },
    dismissButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = onSkip, enabled = !downloading) { Text("Skip") }
        TextButton(onClick = onLater, enabled = !downloading) { Text("Later") }
      }
    },
  )
}

// ---- Setup -----------------------------------------------------------------------------------

@Composable
private fun SetupPane(controller: DesktopController) {
  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Google Cloud setup", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = { controller.showThemeDialog = true }) { Text("Theme") }
      }
      Text(
        "Profile: ${controller.activeProfile.name}" + if (controller.activeProfile.isDefault) "" else " (separate Google account, Drive and notes database)",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
      )
      if (controller.connected) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
          Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("Connected as ${controller.email ?: "your Google account"}", style = MaterialTheme.typography.titleSmall)
            Text("Using your own OAuth client", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      Text(
        "Pageport works with your own Google Cloud project. Create an OAuth client of type “Desktop app” in your project and paste its credentials here. They are stored only on this computer.",
        style = MaterialTheme.typography.bodyMedium,
      )
      Text(SETUP_STEPS, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp)
      OutlinedTextField(
        value = controller.setupClientId,
        onValueChange = {
          controller.setupClientId = it
          controller.setupMessage = null
        },
        label = { Text("Client ID") },
        singleLine = true,
        enabled = !controller.setupBusy,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = controller.setupClientSecret,
        onValueChange = {
          controller.setupClientSecret = it
          controller.setupMessage = null
        },
        label = { Text("Client secret") },
        singleLine = true,
        enabled = !controller.setupBusy,
        modifier = Modifier.fillMaxWidth(),
      )
      if (controller.setupBusy) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(10.dp))
          Text("Complete the sign-in in your browser…", style = MaterialTheme.typography.bodyMedium)
        }
      } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(
            onClick = controller::signIn,
            enabled = controller.setupClientId.isNotBlank() && controller.setupClientSecret.isNotBlank(),
          ) {
            Text("Sign in with Google")
          }
          if (controller.connected) {
            OutlinedButton(onClick = controller::closeSetup) { Text("Back to notes") }
          }
        }
      }
      controller.setupMessage?.let { message ->
        Text(
          message,
          style = MaterialTheme.typography.bodyMedium,
          color = if (controller.setupError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
      }
      if (controller.connected) {
        TextButton(onClick = controller::disconnect) { Text("Disconnect from Google Drive") }
      }
    }
  }
}

// ---- Main shell: top bar + sidebar tree + tabs/editor + status bar --------------------------

@Composable
private fun MainShell(c: DesktopController) {
  Column(Modifier.fillMaxSize()) {
    Row(Modifier.weight(1f).fillMaxWidth()) {
      if (c.sidebarVisible) {
        SidebarPane(c, Modifier.width(c.sidebarWidth.dp).fillMaxHeight())
        val density = LocalDensity.current
        Box(
          Modifier
            .width(7.dp)
            .fillMaxHeight()
            .pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
            .draggable(
              orientation = Orientation.Horizontal,
              state = rememberDraggableState { delta -> c.sidebarWidth = (c.sidebarWidth + delta / density.density).coerceIn(200f, 620f) },
            ),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            Modifier
              .width(1.dp)
              .fillMaxHeight()
              .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
          )
        }
      }
      Column(Modifier.weight(1f).fillMaxHeight()) {
        if (c.showTaskBoard) {
          TaskBoardPane(c, Modifier.weight(1f).fillMaxWidth())
        } else {
          TabStrip(c)
          HorizontalDivider()
          Box(Modifier.weight(1f).fillMaxWidth()) {
            if (c.activeNoteId == null) {
              EmptyEditor()
            } else {
              Row(Modifier.fillMaxSize()) {
                if (c.showPreview) {
                  PreviewPane(c, Modifier.weight(1f).fillMaxHeight())
                } else {
                  EditorPane(c, Modifier.weight(1f).fillMaxHeight())
                }
                if (c.showOutline) {
                  Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)))
                  OutlinePanel(c, Modifier.width(250.dp).fillMaxHeight())
                }
              }
            }
          }
        }
      }
    }
    HorizontalDivider()
    StatusBar(c)
  }

  if (c.showFolderDialog) {
    FolderBridgeDialog(c)
  }

  if (c.showImportDialog) {
    ImportFolderDialog(c)
  }

  if (c.showProfilesDialog) {
    ProfilesDialog(c)
  }

  if (c.showLogsDialog) {
    LogsDialog(c)
  }

  if (c.showHelpDialog) {
    HelpDialog(c)
  }

  if (c.showNewFolderDialog) {
    NewFolderDialog(
      onDismiss = { c.showNewFolderDialog = false },
      onCreate = { name ->
        c.createFolder(name)
        c.showNewFolderDialog = false
      },
    )
  }
  c.noteToDelete?.let { note ->
    AlertDialog(
      onDismissRequest = { c.noteToDelete = null },
      title = { Text("Delete note?") },
      text = { Text("“${note.title.ifBlank { "Untitled" }}” will be moved to the Google Drive trash on the next sync.") },
      confirmButton = {
        TextButton(onClick = {
          c.deleteNote(note)
          c.noteToDelete = null
        }) { Text("Delete") }
      },
      dismissButton = { TextButton(onClick = { c.noteToDelete = null }) { Text("Cancel") } },
    )
  }
  c.folderToDelete?.let { path ->
    AlertDialog(
      onDismissRequest = { c.folderToDelete = null },
      title = { Text("Delete folder?") },
      text = { Text("“${path.substringAfterLast('/')}” and everything inside it (notes and subfolders) will be moved to the Google Drive trash on the next sync.") },
      confirmButton = {
        TextButton(onClick = {
          c.deleteFolder(path)
          c.folderToDelete = null
        }) { Text("Delete") }
      },
      dismissButton = { TextButton(onClick = { c.folderToDelete = null }) { Text("Cancel") } },
    )
  }
  c.noteToMove?.let { note ->
    MoveDialog(
      note = note,
      folders = c.allFolderPaths,
      onDismiss = { c.noteToMove = null },
      onMove = { folder ->
        c.moveNote(note, folder)
        c.noteToMove = null
      },
    )
  }
  if (c.showBulkDeleteDialog) {
    val noteCount = c.selectionNoteCount
    val folderCount = c.selectionFolderCount
    val itemLabel = "${noteCount + folderCount} selected item" + if (noteCount + folderCount == 1) "" else "s"
    AlertDialog(
      onDismissRequest = { c.showBulkDeleteDialog = false },
      title = { Text("Delete $itemLabel?") },
      text = {
        Text(
          "$noteCount note(s) and $folderCount folder(s) will be moved to the Google Drive trash on the next sync." +
            if (folderCount > 0) " Selected folders are deleted together with everything inside them." else "",
        )
      },
      confirmButton = {
        TextButton(onClick = { c.deleteSelection() }) { Text("Delete") }
      },
      dismissButton = { TextButton(onClick = { c.showBulkDeleteDialog = false }) { Text("Cancel") } },
    )
  }
}

private val MarkdownIconColor = Color(0xFF519ABA)

@Composable
private fun FolderIcon(
  expanded: Boolean,
  color: Color,
  size: Dp = 16.dp,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier.size(size)) { drawFolderGlyph(color, expanded) }
}

@Composable
private fun NoteIcon(status: String, size: Dp = 16.dp, modifier: Modifier = Modifier) {
  Canvas(modifier.size(size)) {
    val canonical = TaskStatus.normalize(status)
    if (canonical.isEmpty()) {
      drawMarkdownGlyph(MarkdownIconColor)
    } else {
      drawTaskGlyph(canonical, desktopTaskStatusColor(canonical))
    }
  }
}

private fun DrawScope.drawFolderGlyph(color: Color, expanded: Boolean) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.09f
  val left = w * 0.08f
  val right = w * 0.92f
  val top = h * 0.16f
  val bottom = h * 0.86f
  val tabEnd = w * 0.42f
  if (!expanded) {
    val back = h * 0.30f
    val path =
      Path().apply {
        moveTo(left, top)
        lineTo(tabEnd, top)
        lineTo(tabEnd + w * 0.10f, back)
        lineTo(right, back)
        lineTo(right, bottom)
        lineTo(left, bottom)
        close()
      }
    drawPath(path, color.copy(alpha = 0.14f))
    drawPath(path, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
    return
  }
  val backDrop = h * 0.32f
  val backPath =
    Path().apply {
      moveTo(left, top)
      lineTo(tabEnd, top)
      lineTo(tabEnd + w * 0.10f, backDrop)
      lineTo(w * 0.90f, backDrop)
      lineTo(w * 0.90f, bottom)
      lineTo(left, bottom)
      close()
    }
  drawPath(backPath, color.copy(alpha = 0.20f))
  drawPath(backPath, color.copy(alpha = 0.85f), style = Stroke(width = stroke, join = StrokeJoin.Round))
  val front =
    Path().apply {
      moveTo(w * 0.15f, h * 0.44f)
      lineTo(w * 0.96f, h * 0.44f)
      lineTo(w * 0.80f, h * 0.90f)
      lineTo(w * 0.03f, h * 0.90f)
      close()
    }
  drawPath(front, color.copy(alpha = 0.52f))
  drawPath(front, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
}

private fun DrawScope.drawMarkdownGlyph(color: Color) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.095f
  val left = w * 0.20f
  val right = w * 0.80f
  val top = h * 0.08f
  val bottom = h * 0.92f
  val fold = w * 0.22f
  val page =
    Path().apply {
      moveTo(left, top)
      lineTo(right - fold, top)
      lineTo(right, top + fold)
      lineTo(right, bottom)
      lineTo(left, bottom)
      close()
    }
  drawPath(page, color.copy(alpha = 0.16f))
  drawPath(page, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
  drawLine(
    color,
    Offset(right - fold, top),
    Offset(right - fold, top + fold),
    strokeWidth = stroke,
    cap = StrokeCap.Round,
  )
  drawLine(
    color.copy(alpha = 0.65f),
    Offset(right - fold, top + fold),
    Offset(right, top + fold),
    strokeWidth = stroke * 0.75f,
    cap = StrokeCap.Round,
  )
  val lineStart = left + w * 0.12f
  drawLine(
    color,
    Offset(lineStart, h * 0.48f),
    Offset(right - w * 0.16f, h * 0.48f),
    strokeWidth = stroke * 0.8f,
    cap = StrokeCap.Round,
  )
  drawLine(
    color,
    Offset(lineStart, h * 0.66f),
    Offset(right - w * 0.26f, h * 0.66f),
    strokeWidth = stroke * 0.8f,
    cap = StrokeCap.Round,
  )
}

private fun DrawScope.drawTaskGlyph(status: String, color: Color) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.105f
  val inset = w * 0.16f
  val topLeft = Offset(inset, inset)
  val box = Size(w - inset * 2f, h - inset * 2f)
  val radius = CornerRadius(w * 0.20f, w * 0.20f)
  when (status) {
    TaskStatus.TODO -> {
      drawRoundRect(color.copy(alpha = 0.10f), topLeft, box, radius)
      drawRoundRect(color, topLeft, box, radius, style = Stroke(width = stroke))
    }
    TaskStatus.IN_PROGRESS -> {
      drawRoundRect(color.copy(alpha = 0.16f), topLeft, box, radius)
      drawRoundRect(color, topLeft, box, radius, style = Stroke(width = stroke))
      drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
    }
    TaskStatus.ON_HOLD -> {
      drawRoundRect(color.copy(alpha = 0.12f), topLeft, box, radius)
      drawRoundRect(color, topLeft, box, radius, style = Stroke(width = stroke))
      drawLine(
        color,
        Offset(w * 0.41f, h * 0.36f),
        Offset(w * 0.41f, h * 0.64f),
        strokeWidth = stroke * 1.15f,
        cap = StrokeCap.Round,
      )
      drawLine(
        color,
        Offset(w * 0.59f, h * 0.36f),
        Offset(w * 0.59f, h * 0.64f),
        strokeWidth = stroke * 1.15f,
        cap = StrokeCap.Round,
      )
    }
    TaskStatus.DONE -> {
      drawRoundRect(color, topLeft, box, radius)
      val check =
        Path().apply {
          moveTo(w * 0.29f, h * 0.52f)
          lineTo(w * 0.44f, h * 0.67f)
          lineTo(w * 0.72f, h * 0.35f)
        }
      drawPath(
        check,
        Color.White,
        style = Stroke(width = stroke * 1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round),
      )
    }
    else -> {
      drawRoundRect(color.copy(alpha = 0.12f), topLeft, box, radius)
      drawRoundRect(color, topLeft, box, radius, style = Stroke(width = stroke))
    }
  }
}

@Composable
private fun SidebarPane(c: DesktopController, modifier: Modifier = Modifier) {
  val focusRequester = remember { FocusRequester() }
  LaunchedEffect(c.searchFocusRequest) {
    if (c.searchFocusRequest > 0) runCatching { focusRequester.requestFocus() }
  }
  Column(modifier) {
    Box(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp)) {
      var profileMenuOpen by remember { mutableStateOf(false) }
      TextButton(
        onClick = { profileMenuOpen = true },
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
      ) {
        Text(
          "Profile: ${c.activeProfile.name} ▾",
          style = MaterialTheme.typography.labelLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      DropdownMenu(expanded = profileMenuOpen, onDismissRequest = { profileMenuOpen = false }) {
        c.profiles.forEach { profile ->
          DropdownMenuItem(
            text = { Text(if (profile.id == c.activeProfile.id) "✓ ${profile.name}" else profile.name) },
            onClick = {
              profileMenuOpen = false
              if (profile.id != c.activeProfile.id) c.switchProfile(profile.id)
            },
          )
        }
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text("Manage profiles…") },
          onClick = {
            profileMenuOpen = false
            c.showProfilesDialog = true
          },
        )
      }
    }
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedButton(
        onClick = { c.newNote() },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        enabled = !c.selectionMode,
        modifier = Modifier.weight(1f),
      ) { Text("+ Note", maxLines = 1) }
      OutlinedButton(
        onClick = { c.showNewFolderDialog = true },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        enabled = !c.selectionMode,
        modifier = Modifier.weight(1f),
      ) { Text("+ Folder", maxLines = 1) }
      TextButton(
        onClick = c::toggleSelectionMode,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
      ) { Text(if (c.selectionMode) "Done" else "Select", style = MaterialTheme.typography.labelMedium, maxLines = 1) }
    }
    if (c.selectionMode) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          "${c.selection.count} selected",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.weight(1f),
        )
        if (!c.selection.isEmpty) {
          TextButton(
            onClick = c::clearSelection,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
          ) { Text("Clear", style = MaterialTheme.typography.labelMedium) }
        }
        TextButton(
          onClick = { c.showBulkDeleteDialog = true },
          enabled = !c.selection.isEmpty,
          contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        ) { Text("Delete…", style = MaterialTheme.typography.labelMedium) }
      }
      Spacer(Modifier.height(4.dp))
    }
    OutlinedTextField(
      value = c.searchQuery,
      onValueChange = { c.searchQuery = it },
      placeholder = { Text("Search notes (Ctrl+P)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodySmall,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).focusRequester(focusRequester),
    )
    Spacer(Modifier.height(6.dp))
    if (c.searchQuery.isNotBlank()) {
      val results = c.searchResults
      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
        if (results.isEmpty()) {
          Text("No matches", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(10.dp))
        }
        results.forEach { note ->
          Column(
            Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(6.dp)).clickable { c.openNote(note) }.padding(horizontal = 8.dp, vertical = 6.dp)
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              NoteIcon(note.status, size = 14.dp)
              Spacer(Modifier.width(5.dp))
              Text(
                note.title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
              )
              Text(
                if (note.folder.isEmpty()) "Pageport" else note.folder,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 100.dp),
              )
            }
            val snippet = c.snippetFor(note)
            if (snippet.isNotBlank()) {
              Text(
                snippet,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
            }
            if (note.tags.isNotEmpty()) {
              Text(
                note.tags.joinToString(" ") { "#$it" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
              )
            }
          }
        }
      }
    } else {
      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
        val rootIsDropTarget = c.dropTargetFolder == ""
        Row(
          Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
            .background(
              when {
                rootIsDropTarget -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                c.selectedFolder.isEmpty() -> MaterialTheme.colorScheme.surfaceVariant
                else -> Color.Transparent
              }
            )
            .then(if (rootIsDropTarget) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
            .clickable { c.selectFolder("") }
            .onGloballyPositioned { c.registerFolderBounds("", it.boundsInRoot()) }
            .padding(horizontal = 6.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("▾", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(16.dp))
          Spacer(Modifier.width(3.dp))
          FolderIcon(
            expanded = true,
            color = if (c.selectedFolder.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.width(6.dp))
          Text("Pageport", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        FolderChildren(c, folder = "", depth = 0)
        Spacer(Modifier.height(8.dp))
      }
    }
  }
}

@Composable
private fun FolderChildren(c: DesktopController, folder: String, depth: Int) {
  val prefix = if (folder.isEmpty()) "" else "$folder/"
  val subfolders =
    c.allFolderPaths.filter { it.startsWith(prefix) && it.length > prefix.length && !it.substring(prefix.length).contains('/') }
  subfolders.forEach { path ->
    FolderNode(c, path = path, name = path.substringAfterLast('/'), depth = depth)
  }
  c.notesInFolder(folder).forEach { note ->
    TreeNoteRow(c, note = note, depth = depth)
  }
}

@Composable
private fun FolderNode(c: DesktopController, path: String, name: String, depth: Int) {
  val expanded = path in c.expandedFolders
  val selected = c.selectedFolder == path
  val isDropTarget = c.dropTargetFolder == path
  val checked = c.selectionMode && c.isFolderSelected(path)
  var rowCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
  Row(
    Modifier.fillMaxWidth().padding(start = (depth * 14).dp, top = 1.dp, bottom = 1.dp)
      .clip(RoundedCornerShape(6.dp))
      .background(
        when {
          isDropTarget -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
          checked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
          selected && !c.selectionMode -> MaterialTheme.colorScheme.surfaceContainer
          else -> Color.Transparent
        }
      )
      .then(if (isDropTarget) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
      .clickable {
        if (c.selectionMode) {
          c.toggleFolderSelected(path)
        } else {
          c.selectFolder(path)
          c.toggleFolder(path)
        }
      }
      .onGloballyPositioned {
        rowCoordinates = it
        c.registerFolderBounds(path, it.boundsInRoot())
      }
      .pointerInput(path, c.selectionMode) {
        detectDragGestures(
          onDragStart = { offset ->
            if (c.selectionMode) return@detectDragGestures
            val coordinates = rowCoordinates
            if (coordinates != null && coordinates.isAttached) {
              c.startFolderDrag(path, coordinates.localToRoot(offset))
            }
          },
          onDrag = { change, dragAmount ->
            change.consume()
            val current = c.dragState?.position ?: return@detectDragGestures
            c.updateDrag(current + dragAmount)
          },
          onDragEnd = { c.endDrag() },
          onDragCancel = { c.cancelDrag() },
        )
      }
      .padding(start = 6.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (c.selectionMode) {
      TreeCheck(checked = checked, onClick = { c.toggleFolderSelected(path) })
      Spacer(Modifier.width(4.dp))
    }
    Text(
      if (expanded) "▾" else "▸",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier =
        Modifier.width(16.dp).then(
          if (c.selectionMode) {
            Modifier.clip(RoundedCornerShape(3.dp)).clickable { c.toggleFolder(path) }.padding(horizontal = 2.dp)
          } else {
            Modifier
          }
        ),
    )
    Spacer(Modifier.width(3.dp))
    FolderIcon(
      expanded = expanded,
      color = if (selected && !c.selectionMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.width(6.dp))
    Text(
      name,
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (!c.selectionMode) {
      SmallMenuButton(
        items =
          listOf(
            "New note" to {
              c.selectFolder(path)
              c.newNote()
            },
            "New folder" to {
              c.selectFolder(path)
              c.showNewFolderDialog = true
            },
            "Move to…" to {},
            "Delete folder…" to { c.folderToDelete = path },
          ).filter { it.first != "Move to…" },
      )
    }
  }
  if (expanded) FolderChildren(c, folder = path, depth = depth + 1)
}

@Composable
private fun TreeNoteRow(c: DesktopController, note: LocalNote, depth: Int) {
  val selected = c.activeNoteId == note.id
  val checked = c.selectionMode && c.isNoteSelected(note.id)
  var rowCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
  Row(
    Modifier.fillMaxWidth().padding(start = (depth * 14).dp, top = 1.dp, bottom = 1.dp)
      .clip(RoundedCornerShape(6.dp))
      .background(
        when {
          checked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
          selected && !c.selectionMode -> MaterialTheme.colorScheme.surfaceContainer
          else -> Color.Transparent
        }
      )
      .clickable {
        if (c.selectionMode) c.toggleNoteSelected(note.id) else c.openNote(note)
      }
      .onGloballyPositioned { rowCoordinates = it }
      .pointerInput(note.id, c.selectionMode) {
        detectDragGestures(
          onDragStart = { offset ->
            if (c.selectionMode) return@detectDragGestures
            val coordinates = rowCoordinates
            if (coordinates != null && coordinates.isAttached) {
              c.startNoteDrag(note, coordinates.localToRoot(offset))
            }
          },
          onDrag = { change, dragAmount ->
            change.consume()
            val current = c.dragState?.position ?: return@detectDragGestures
            c.updateDrag(current + dragAmount)
          },
          onDragEnd = { c.endDrag() },
          onDragCancel = { c.cancelDrag() },
        )
      }
      .padding(start = if (c.selectionMode) 6.dp else 25.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (c.selectionMode) {
      TreeCheck(checked = checked, onClick = { c.toggleNoteSelected(note.id) })
      Spacer(Modifier.width(4.dp))
      Spacer(Modifier.width(19.dp))
    }
    NoteIcon(note.status)
    Spacer(Modifier.width(6.dp))
    Text(
      note.title.ifBlank { "Untitled" },
      style = MaterialTheme.typography.bodyMedium,
      color = if (selected && !c.selectionMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (note.dirty) {
      Text("●", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 3.dp))
    }
    if (!c.selectionMode) {
      SmallMenuButton(
        items =
          listOf(
            "Move to folder…" to { c.noteToMove = note },
            "Delete note…" to { c.noteToDelete = note },
          ),
      )
    }
  }
}

@Composable
private fun TreeCheck(checked: Boolean, onClick: () -> Unit) {
  Box(
    Modifier.size(16.dp).clip(RoundedCornerShape(3.dp))
      .background(if (checked) MaterialTheme.colorScheme.error else Color.Transparent)
      .border(1.dp, if (checked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp))
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    if (checked) {
      Text("✓", color = MaterialTheme.colorScheme.onError, fontSize = 11.sp, lineHeight = 11.sp)
    }
  }
}

@Composable
private fun DragGhost(drag: DesktopController.DragState) {
  Surface(
    shape = RoundedCornerShape(6.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    shadowElevation = 6.dp,
    modifier = Modifier.offset { IntOffset(drag.position.x.roundToInt() + 14, drag.position.y.roundToInt() + 10) },
  ) {
    Text(
      if (drag.kind == DesktopController.DragKind.FOLDER) "▸ ${drag.title}" else drag.title,
      style = MaterialTheme.typography.labelMedium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.widthIn(max = 200.dp).padding(horizontal = 10.dp, vertical = 5.dp),
    )
  }
}

@Composable
private fun SmallMenuButton(items: List<Pair<String, () -> Unit>>) {
  var open by remember { mutableStateOf(false) }
  Box {
    Text(
      "⋯",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { open = true }.padding(horizontal = 6.dp, vertical = 1.dp),
    )
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      items.forEach { (label, action) ->
        DropdownMenuItem(
          text = { Text(label) },
          onClick = {
            open = false
            action()
          },
        )
      }
    }
  }
}

@Composable
private fun TabStrip(c: DesktopController) {
  if (c.openTabs.isEmpty()) return
  val scrollState = rememberScrollState()
  Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 6.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      Modifier
        .weight(1f)
        .pointerInput(scrollState) {
          awaitPointerEventScope {
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Initial)
              if (event.type == PointerEventType.Scroll) {
                val change = event.changes.firstOrNull() ?: continue
                val delta = change.scrollDelta
                val amount = if (kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)) delta.x else delta.y
                if (amount != 0f) {
                  scrollState.dispatchRawDelta(amount * 100f)
                  change.consume()
                }
              }
            }
          }
        }
        .horizontalScroll(scrollState),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      c.openTabs.forEach { id ->
      val active = c.activeNoteId == id
      val note = c.allNotes.firstOrNull { it.id == id && !it.deleted }
      val title = if (active) c.editorTitle.ifBlank { "Untitled" } else note?.title?.ifBlank { "Untitled" } ?: "Untitled"
      val status = if (active) c.editorStatus else note?.status.orEmpty()
      Row(
        Modifier.padding(end = 4.dp)
          .clip(RoundedCornerShape(6.dp))
          .background(if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
          .clickable { c.activateTab(id) }
          .padding(start = 8.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        NoteIcon(status, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(
          title,
          style = MaterialTheme.typography.bodySmall,
          color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.widthIn(max = 180.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          "×",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { c.closeTab(id) }.padding(horizontal = 4.dp),
        )
      }
      }
    }
    if (c.activeNoteId != null) {
      Spacer(Modifier.width(4.dp))
      Box(
        Modifier.clip(RoundedCornerShape(4.dp))
          .clickable(onClick = c::togglePreview)
          .padding(horizontal = 5.dp, vertical = 4.dp)
      ) {
        EyeToggleIcon(active = c.showPreview)
      }
    }
  }
}

@Composable
private fun EditorPane(c: DesktopController, modifier: Modifier = Modifier) {
  Column(modifier.padding(horizontal = 26.dp, vertical = 14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      NoteIcon(c.editorStatus, size = 22.dp)
      Spacer(Modifier.width(8.dp))
      BasicTextField(
        value = c.editorTitle,
        onValueChange = c::onTitleChange,
        textStyle = MaterialTheme.typography.headlineSmall.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = true,
        modifier = Modifier.weight(1f),
        decorationBox = { inner ->
          Box {
            if (c.editorTitle.isEmpty()) {
              Text("Title", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
            }
            inner()
          }
        },
      )
    }
    Spacer(Modifier.height(4.dp))
    Text(
      "Folder: " + if (c.editorFolder.isEmpty()) "Pageport" else "Pageport / ${c.editorFolder}",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
      value = c.tagsText,
      onValueChange = c::onTagsChange,
      placeholder = { Text("Tags (comma separated)", style = MaterialTheme.typography.bodySmall) },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodySmall,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    DesktopStatusDropdown(status = c.editorStatus, onSelect = c::onStatusChange)
    Spacer(Modifier.height(10.dp))
    HorizontalDivider()
    Spacer(Modifier.height(10.dp))
    BasicTextField(
      value = c.editorBody,
      onValueChange = c::onBodyChange,
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 24.sp),
      cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
      decorationBox = { inner ->
        Box {
          if (c.editorBody.isEmpty()) {
            Text("Start writing…", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
          }
          inner()
        }
      },
    )
  }
}

@Composable
private fun PreviewPane(c: DesktopController, modifier: Modifier = Modifier) {
  val note = c.allNotes.firstOrNull { it.id == c.activeNoteId && !it.deleted }
  val blocks = remember(c.editorBody) { Markdown.parse(c.editorBody) }
  val listState = rememberLazyListState()
  LaunchedEffect(c.outlineScrollRequest) {
    if (c.outlineScrollRequest > 0 && c.outlineScrollIndex in blocks.indices) {
      listState.scrollToItem(c.outlineScrollIndex)
    }
  }
  Column(modifier.padding(horizontal = 26.dp, vertical = 14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      NoteIcon(c.editorStatus, size = 22.dp)
      Spacer(Modifier.width(8.dp))
      Text(
        c.editorTitle.ifBlank { "Untitled" },
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
      )
    }
    if (c.editorTags.isNotEmpty()) {
      Spacer(Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        c.editorTags.forEach { tag ->
          Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
            Text(
              "#$tag",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.clickable { c.searchQuery = "tag:$tag"; c.requestSearchFocus() }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
        }
      }
    }
    Spacer(Modifier.height(10.dp))
    HorizontalDivider()
    Spacer(Modifier.height(10.dp))
    if (blocks.isEmpty()) {
      Text("Nothing to preview yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      MarkdownPreview(
        blocks = blocks,
        listState = listState,
        onLink = { kind, target -> c.openLink(kind, target, note) },
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

@Composable
private fun OutlinePanel(c: DesktopController, modifier: Modifier = Modifier) {
  val blocks = remember(c.editorBody) { Markdown.parse(c.editorBody) }
  val outline = remember(blocks) { Markdown.outline(blocks) }
  val backlinks = c.backlinks
  Column(modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)) {
    Text("Outline", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    if (outline.isEmpty()) {
      Text("No headings", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        outline.forEach { item ->
          Text(
            text = item.text.ifBlank { "-" },
            style = MaterialTheme.typography.bodySmall,
            color = if (item.level == 1) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(start = ((item.level - 1) * 10).dp, top = 1.dp, bottom = 1.dp)
              .clip(RoundedCornerShape(4.dp)).clickable { c.jumpToHeading(item.blockIndex) }.padding(horizontal = 4.dp, vertical = 4.dp),
          )
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    Spacer(Modifier.height(10.dp))
    Text("Backlinks", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    if (backlinks.isEmpty()) {
      Text("No notes link here", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
      backlinks.forEach { note ->
        Text(
          text = note.title.ifBlank { "Untitled" },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).clickable { c.openNote(note) }.padding(horizontal = 4.dp, vertical = 4.dp),
        )
      }
    }
  }
}

@Composable
private fun EmptyEditor() {
  Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
    Text("No note open", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(6.dp))
    Text(
      "Pick a note in the sidebar or create a new one. Drag a note or a folder onto a folder to move it. Ctrl+N new note · Ctrl+Shift+N new folder · Ctrl+P search · Ctrl+B toggle sidebar · Ctrl+W close tab · Ctrl+S sync now · Ctrl+Shift+V preview",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun StatusLink(text: String, onClick: () -> Unit) {
  Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.primary,
    maxLines = 1,
    modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp),
  )
}

@Composable
private fun StatusBar(c: DesktopController) {
  var settingsOpen by remember { mutableStateOf(false) }
  BoxWithConstraints(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 10.dp, vertical = 5.dp)
  ) {
    val showWords = maxWidth >= 1120.dp
    val showFolder = maxWidth >= 1000.dp
    val showMirror = maxWidth >= 800.dp
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier.clip(RoundedCornerShape(4.dp))
          .clickable(onClick = c::toggleSidebar)
          .padding(horizontal = 4.dp, vertical = 2.dp)
      ) {
        SidebarToggleIcon(active = c.sidebarVisible)
      }
      Spacer(Modifier.width(4.dp))
      // Bottom-left corner: current version (click it to check for updates manually).
      StatusLink("Pageport $APP_VERSION", onClick = { c.checkForUpdates(manual = true) })
      Spacer(Modifier.width(6.dp))
      if (c.syncState is DesktopSyncState.Syncing) {
        CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp)
        Spacer(Modifier.width(4.dp))
      }
      Text(syncText(c), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (c.connected && c.syncState !is DesktopSyncState.Syncing) {
        Spacer(Modifier.width(4.dp))
        StatusLink("Sync now", onClick = c::refreshNow)
      }
      c.lastDeleted?.let { batch ->
        Spacer(Modifier.width(8.dp))
        Text(batch.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        StatusLink("Undo", onClick = c::undoDelete)
      }
      Spacer(Modifier.weight(1f))
      if (showWords && c.activeNoteId != null) {
        val words = c.editorBody.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        Text("$words words  ·  Markdown", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
      }
      if (showFolder) {
        Text(
          "Folder: " + if (c.selectedFolder.isEmpty()) "Pageport" else "Pageport / ${c.selectedFolder}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.widthIn(max = 180.dp),
        )
      }
      if (showMirror && c.localFolder != null) {
        if (showFolder) Spacer(Modifier.width(14.dp))
        Text(
          c.folderStatus ?: "Local mirror active",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.widthIn(max = 200.dp),
        )
      }
      Spacer(Modifier.width(10.dp))
      Box(
        Modifier.clip(RoundedCornerShape(4.dp))
          .clickable(onClick = c::toggleTaskBoard)
          .padding(horizontal = 4.dp, vertical = 2.dp)
      ) {
        TasksToggleIcon(active = c.showTaskBoard)
      }
      Spacer(Modifier.width(2.dp))
      Box {
        Box(
          Modifier.clip(RoundedCornerShape(4.dp))
            .clickable { settingsOpen = true }
            .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
          SettingsSlidersIcon(size = 16.dp)
        }
        DropdownMenu(expanded = settingsOpen, onDismissRequest = { settingsOpen = false }) {
          DropdownMenuItem(
            text = { Text("Theme…") },
            onClick = {
              settingsOpen = false
              c.showThemeDialog = true
            },
          )
          DropdownMenuItem(
            text = { Text("Local mirror…") },
            onClick = {
              settingsOpen = false
              c.showFolderDialog = true
            },
          )
          DropdownMenuItem(
            text = { Text("Import folder…") },
            onClick = {
              settingsOpen = false
              c.openImportFolderDialog()
            },
          )
          HorizontalDivider()
          DropdownMenuItem(
            text = { Text(if (c.connected) "Google Cloud OAuth setup…" else "Connect Google Drive…") },
            onClick = {
              settingsOpen = false
              c.openSetup()
            },
          )
          HorizontalDivider()
          DropdownMenuItem(
            text = { Text("Help & shortcuts…") },
            onClick = {
              settingsOpen = false
              c.showHelpDialog = true
            },
          )
        }
      }
      Spacer(Modifier.width(2.dp))
      Box(
        Modifier.clip(RoundedCornerShape(4.dp))
          .clickable { c.showLogsDialog = true }
          .padding(horizontal = 4.dp, vertical = 2.dp)
      ) {
        LogsStatusIcon()
      }
      if (c.activeNoteId != null && !c.showTaskBoard) {
        Spacer(Modifier.width(2.dp))
        Box(
          Modifier.clip(RoundedCornerShape(4.dp))
            .clickable(onClick = c::toggleOutline)
            .padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
          OutlineToggleIcon(active = c.showOutline)
        }
      }
    }
  }
}

@Composable
private fun SidebarToggleIcon(active: Boolean, size: Dp = 16.dp) {
  val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
  Canvas(Modifier.size(size)) { drawSidebarGlyph(tint) }
}

private fun DrawScope.drawSidebarGlyph(color: Color) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.095f
  drawLine(
    color,
    Offset(w * 0.20f, h * 0.14f),
    Offset(w * 0.20f, h * 0.86f),
    strokeWidth = stroke,
    cap = StrokeCap.Round,
  )
  for (fraction in listOf(0.32f, 0.68f)) {
    val y = h * fraction
    drawLine(
      color,
      Offset(w * 0.20f, y),
      Offset(w * 0.42f, y),
      strokeWidth = stroke,
      cap = StrokeCap.Round,
    )
    val topLeft = Offset(w * 0.48f, h * (fraction - 0.10f))
    val box = Size(w * 0.40f, h * 0.20f)
    val radius = CornerRadius(w * 0.07f, w * 0.07f)
    drawRoundRect(color.copy(alpha = 0.22f), topLeft, box, radius)
    drawRoundRect(color, topLeft, box, radius, style = Stroke(width = stroke * 0.85f))
  }
}

@Composable
private fun TasksToggleIcon(active: Boolean, size: Dp = 16.dp) {
  val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
  Canvas(Modifier.size(size)) { drawTasksGlyph(tint, active) }
}

private fun DrawScope.drawTasksGlyph(color: Color, active: Boolean) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.085f
  val columns = listOf(0.10f to 0.56f, 0.39f to 0.78f, 0.68f to 0.62f)
  for ((xFraction, heightFraction) in columns) {
    val topLeft = Offset(w * xFraction, h * 0.12f)
    val box = Size(w * 0.22f, h * (heightFraction - 0.12f))
    val radius = CornerRadius(w * 0.06f, w * 0.06f)
    drawRoundRect(
      color.copy(alpha = if (active) 0.30f else 0.12f),
      topLeft,
      box,
      radius,
    )
    drawRoundRect(
      color,
      topLeft,
      box,
      radius,
      style = Stroke(width = stroke, join = StrokeJoin.Round),
    )
  }
}

@Composable
private fun OutlineToggleIcon(active: Boolean, size: Dp = 16.dp) {
  val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
  Canvas(Modifier.size(size)) { drawOutlineGlyph(tint, active) }
}

@Composable
private fun EyeToggleIcon(active: Boolean, size: Dp = 16.dp) {
  val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
  Canvas(Modifier.size(size)) { drawEyeGlyph(tint, active) }
}

@Composable
private fun SettingsSlidersIcon(size: Dp = 18.dp) {
  val tint = MaterialTheme.colorScheme.onSurfaceVariant
  Canvas(Modifier.size(size)) { drawSlidersGlyph(tint) }
}

@Composable
private fun LogsStatusIcon(size: Dp = 16.dp) {
  val tint = MaterialTheme.colorScheme.onSurfaceVariant
  Canvas(Modifier.size(size)) { drawLogsGlyph(tint) }
}

private fun DrawScope.drawEyeGlyph(color: Color, active: Boolean) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.09f
  val eye =
    Path().apply {
      moveTo(w * 0.08f, h * 0.50f)
      cubicTo(w * 0.28f, h * 0.18f, w * 0.72f, h * 0.18f, w * 0.92f, h * 0.50f)
      cubicTo(w * 0.72f, h * 0.82f, w * 0.28f, h * 0.82f, w * 0.08f, h * 0.50f)
      close()
    }
  drawPath(eye, color.copy(alpha = if (active) 0.18f else 0.04f))
  drawPath(eye, color, style = Stroke(width = stroke, join = StrokeJoin.Round))
  if (active) {
    drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
  } else {
    drawCircle(
      color,
      radius = w * 0.13f,
      center = Offset(w * 0.5f, h * 0.5f),
      style = Stroke(width = stroke * 0.9f),
    )
  }
}

private fun DrawScope.drawSlidersGlyph(color: Color) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.09f
  val rows = listOf(0.26f to 0.64f, 0.50f to 0.34f, 0.74f to 0.68f)
  rows.forEach { (yFraction, knobFraction) ->
    val y = h * yFraction
    drawLine(
      color,
      Offset(w * 0.12f, y),
      Offset(w * 0.88f, y),
      strokeWidth = stroke,
      cap = StrokeCap.Round,
    )
    drawCircle(color, radius = w * 0.13f, center = Offset(w * knobFraction, y))
  }
}

private fun DrawScope.drawLogsGlyph(color: Color) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.09f
  val rows = listOf(0.26f, 0.50f, 0.74f)
  rows.forEachIndexed { index, yFraction ->
    val y = h * yFraction
    drawCircle(color, radius = w * 0.075f, center = Offset(w * 0.15f, y))
    val end = if (index == rows.lastIndex) w * 0.72f else w * 0.88f
    drawLine(
      color,
      Offset(w * 0.32f, y),
      Offset(end, y),
      strokeWidth = stroke,
      cap = StrokeCap.Round,
    )
  }
}

private fun DrawScope.drawOutlineGlyph(color: Color, active: Boolean) {
  val w = size.width
  val h = size.height
  val stroke = w * 0.09f
  val left = w * 0.10f
  val right = w * 0.90f
  val top = h * 0.14f
  val bottom = h * 0.86f
  val radius = CornerRadius(w * 0.12f, w * 0.12f)
  drawRoundRect(
    color.copy(alpha = if (active) 0.14f else 0.06f),
    Offset(left, top),
    Size(right - left, bottom - top),
    radius,
  )
  drawRoundRect(
    color,
    Offset(left, top),
    Size(right - left, bottom - top),
    radius,
    style = Stroke(width = stroke),
  )
  val split = w * 0.60f
  if (active) {
    drawRect(
      color.copy(alpha = 0.22f),
      Offset(split + stroke * 0.5f, top + stroke * 0.5f),
      Size(right - split - stroke, bottom - top - stroke),
    )
  }
  drawLine(
    color,
    Offset(split, top + stroke * 0.4f),
    Offset(split, bottom - stroke * 0.4f),
    strokeWidth = stroke * 0.85f,
  )
  val lineStart = split + w * 0.07f
  val lineEnd = right - w * 0.08f
  for (fraction in listOf(0.32f, 0.50f, 0.68f)) {
    drawLine(
      color,
      Offset(lineStart, h * fraction),
      Offset(lineEnd, h * fraction),
      strokeWidth = stroke * 0.8f,
      cap = StrokeCap.Round,
    )
  }
}

// ---- Local mirror and one-time import dialogs -----------------------------------------------

@Composable
private fun FolderBridgeDialog(c: DesktopController) {
  var path by remember { mutableStateOf(c.localFolder.orEmpty()) }
  // Existing configurations keep their current mapping; for a new path the Pageport folder
  // defaults to the local folder's own name (e.g. .../project_docs -> Pageport / project_docs).
  var target by remember { mutableStateOf(if (c.localFolder != null) c.localFolderTarget else "") }
  // Keep a configured target when changing paths; with no target yet (new config or legacy
  // root mapping) typing a path suggests the folder's own name.
  var targetEdited by remember { mutableStateOf(c.localFolder != null && c.localFolderTarget.isNotEmpty()) }
  val normalizedTarget = LocalFolderBridge.normalizeTarget(target)
  AlertDialog(
    onDismissRequest = { c.showFolderDialog = false },
    title = { Text("Local mirror") },
    text = {
      Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "Two-way sync with a local Markdown folder. Pageport exports notes there and imports edits made outside (Zed, VS Code, scripts, AI agents). Imported changes sync to Google Drive on the next sync.",
          style = MaterialTheme.typography.bodySmall,
        )
        Text(
          "The mirror stays linked and is checked every few seconds. Use it to edit notes in external tools, keep a local copy, or version them with git. To bring Markdown files in just once, use Import folder instead.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = path,
          onValueChange = { value ->
            path = value
            if (!targetEdited) target = LocalFolderBridge.defaultTargetFolder(value)
          },
          label = { Text("Folder path") },
          placeholder = {
            Text(
              if (System.getProperty("os.name").lowercase().contains("win")) "For example Documents\\project_docs"
              else "For example ~/project_docs"
            )
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          "Accepts ~, \$HOME, file:// paths, quotes and relative paths (resolved from your home folder). Symlinked folders are followed.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = target,
          onValueChange = {
            target = it
            targetEdited = true
          },
          label = { Text("Folder in Pageport (optional)") },
          placeholder = { Text("Leave empty for the Pageport root") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          if (normalizedTarget.isEmpty()) "Files map to the Pageport root (top level)."
          else "Files map inside Pageport / $normalizedTarget; that parent folder and its subfolders are created automatically. Leave empty to map to the root.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          "New .md files become notes (title from the first “# Heading” or the file name).\n" +
            "To delete a note, delete it in Pageport: its mirrored file is removed too.\n" +
            "Deleting a file from the local folder does not delete the note; Pageport writes the file back on the next check.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        c.folderStatus?.let { status ->
          Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Button(onClick = {
            c.configureLocalFolder(path, normalizedTarget)
            c.showFolderDialog = false
          }, enabled = path.isNotBlank()) { Text("Use folder") }
          if (c.localFolder != null) {
            OutlinedButton(onClick = { c.syncLocalFolderNow() }) { Text("Sync now") }
            TextButton(onClick = {
              c.configureLocalFolder(null)
              c.showFolderDialog = false
            }) { Text("Disable") }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = { c.showFolderDialog = false }) { Text("Close") } },
  )
}

@Composable
private fun ImportFolderDialog(c: DesktopController) {
  var path by remember { mutableStateOf("") }
  var target by remember { mutableStateOf("") }
  var targetEdited by remember { mutableStateOf(false) }
  val normalizedTarget = LocalFolderBridge.normalizeTarget(target)
  AlertDialog(
    onDismissRequest = { if (!c.importBusy) c.showImportDialog = false },
    title = { Text("Import folder") },
    text = {
      Column(Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "One-time import of every .md file in a local folder (recursively) into Pageport. Source files are left untouched and the folder is not linked afterwards.",
          style = MaterialTheme.typography.bodySmall,
        )
        Text(
          "Use it to bring existing Markdown docs into Pageport. For ongoing two-way sync with external editors or git, use Local mirror instead.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = path,
          onValueChange = { value ->
            path = value
            if (!targetEdited) target = LocalFolderBridge.defaultTargetFolder(value)
          },
          label = { Text("Folder path") },
          placeholder = {
            Text(
              if (System.getProperty("os.name").lowercase().contains("win")) "For example Documents\\project_docs"
              else "For example ~/project_docs"
            )
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          "Accepts ~, \$HOME, file:// paths, quotes and relative paths (resolved from your home folder). Symlinked folders are followed.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
          value = target,
          onValueChange = {
            target = it
            targetEdited = true
          },
          label = { Text("Folder in Pageport (optional)") },
          placeholder = { Text("Leave empty for the Pageport root") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(
          if (normalizedTarget.isEmpty()) "Files map to the Pageport root (top level)."
          else "Files map inside Pageport / $normalizedTarget; that parent folder and its subfolders are created automatically. Leave empty to map to the root.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
        Text(
          "Plain Markdown files become new notes (title from the first “# Heading” or the file name). Files with Pageport front matter update their existing note when the id matches.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        c.importMessage?.let { message ->
          Text(message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Button(
            onClick = { c.importLocalFolder(path, normalizedTarget) },
            enabled = path.isNotBlank() && !c.importBusy,
          ) {
            if (c.importBusy) {
              CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(6.dp))
            }
            Text(if (c.importBusy) "Importing…" else "Import")
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = { if (!c.importBusy) c.showImportDialog = false }) { Text("Close") }
    },
  )
}

// ---- Task board -----------------------------------------------------------------------------

private fun desktopTaskStatusColor(status: String): Color =
  when (status) {
    TaskStatus.TODO -> Color(0xFF2563EB)
    TaskStatus.IN_PROGRESS -> Color(0xFF7C3AED)
    TaskStatus.ON_HOLD -> Color(0xFFD97706)
    TaskStatus.DONE -> Color(0xFF16A34A)
    else -> Color(0xFF6B7280)
  }

@Composable
private fun DesktopStatusDropdown(
  status: String,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
  includeNone: Boolean = true,
) {
  var open by remember { mutableStateOf(false) }
  Box(modifier) {
    OutlinedButton(
      onClick = { open = true },
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (status.isNotEmpty()) NoteIcon(status, size = 14.dp)
        Text(
          if (status.isEmpty()) "Task: none" else "Task: ${TaskStatus.label(status)}",
          style = MaterialTheme.typography.labelMedium,
          maxLines = 1,
        )
      }
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      if (includeNone) {
        DropdownMenuItem(
          text = { Text("Remove from board") },
          onClick = {
            open = false
            onSelect("")
          },
        )
      }
      TaskStatus.ALL.forEach { option ->
        DropdownMenuItem(
          text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              NoteIcon(option, size = 14.dp)
              Text(TaskStatus.label(option))
            }
          },
          onClick = {
            open = false
            onSelect(option)
          },
        )
      }
    }
  }
}

@Composable
private fun TaskBoardPane(c: DesktopController, modifier: Modifier = Modifier) {
  var showNewTask by remember { mutableStateOf(false) }
  Column(modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("Tasks", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
      Text(
        "Drag cards between columns to change status",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(end = 10.dp),
      )
      OutlinedButton(
        onClick = { showNewTask = true },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
      ) { Text("+ New task") }
    }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      TaskStatus.ALL.forEach { status ->
        val columnTasks = c.allTasks.filter { it.status == status }.sortedByDescending { it.updatedAt }
        val accent = desktopTaskStatusColor(status)
        val isDropTarget = c.taskDropTarget == status
        Surface(
          modifier =
            Modifier.weight(1f).fillMaxHeight()
              .onGloballyPositioned { c.registerTaskColumnBounds(status, it.boundsInRoot()) }
              .then(if (isDropTarget) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)) else Modifier),
          shape = RoundedCornerShape(12.dp),
          color =
            if (isDropTarget) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ) {
          Column(Modifier.fillMaxSize().padding(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
              Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
              Spacer(Modifier.width(6.dp))
              Text(TaskStatus.label(status), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
              Text(columnTasks.size.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (columnTasks.isEmpty()) {
              Text("No tasks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
            } else {
              Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                columnTasks.forEach { note -> DesktopTaskCard(c, note, accent) }
              }
            }
          }
        }
      }
    }
  }
  if (showNewTask) {
    DesktopNewTaskDialog(
      onDismiss = { showNewTask = false },
      onCreate = { title, status ->
        c.createTask(title, status)
        showNewTask = false
      },
    )
  }
}

@Composable
private fun TaskDragGhost(drag: DesktopController.TaskDragState) {
  Surface(
    shape = RoundedCornerShape(8.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    shadowElevation = 6.dp,
    modifier = Modifier.offset { IntOffset(drag.position.x.roundToInt() + 14, drag.position.y.roundToInt() + 10) },
  ) {
    Text(
      drag.title,
      style = MaterialTheme.typography.labelMedium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.widthIn(max = 220.dp).padding(horizontal = 10.dp, vertical = 6.dp),
    )
  }
}

@Composable
private fun DesktopTaskCard(c: DesktopController, note: LocalNote, accent: Color) {
  var cardCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
  Surface(
    shape = RoundedCornerShape(8.dp),
    color = MaterialTheme.colorScheme.surface,
    shadowElevation = 1.dp,
    modifier =
      Modifier.fillMaxWidth()
        .onGloballyPositioned { cardCoordinates = it }
        .clip(RoundedCornerShape(8.dp))
        .clickable { c.openNote(note) }
        .pointerInput(note.id) {
          detectDragGestures(
            onDragStart = { offset ->
              val coordinates = cardCoordinates
              if (coordinates != null && coordinates.isAttached) {
                c.startTaskDrag(note, coordinates.localToRoot(offset))
              }
            },
            onDrag = { change, dragAmount ->
              change.consume()
              val current = c.taskDrag?.position ?: return@detectDragGestures
              c.updateTaskDrag(current + dragAmount)
            },
            onDragEnd = { c.endTaskDrag() },
            onDragCancel = { c.cancelTaskDrag() },
          )
        },
  ) {
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 2.dp)) {
      Row(verticalAlignment = Alignment.Top) {
        Text(
          note.title.ifBlank { "Untitled" },
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f).padding(top = 2.dp),
        )
        SmallMenuButton(
          items =
            buildList {
              TaskStatus.ALL.forEach { option ->
                add((if (option == note.status) "✓ " else "") + TaskStatus.label(option) to { c.setTaskStatus(note, option) })
              }
              add("Remove from board" to { c.setTaskStatus(note, "") })
            }
        )
      }
      if (note.body.isNotBlank()) {
        Text(
          note.body.trim(),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(end = 8.dp),
        )
      }
      if (note.folder.isNotEmpty()) {
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
          Spacer(Modifier.width(5.dp))
          Text(
            note.folder,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      if (note.tags.isNotEmpty()) {
        Spacer(Modifier.height(5.dp))
        Row(
          Modifier.fillMaxWidth().padding(end = 8.dp).horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          note.tags.forEach { tag ->
            Box(
              Modifier.clip(RoundedCornerShape(999.dp))
                .background(accent.copy(alpha = 0.08f))
                .border(1.dp, accent.copy(alpha = 0.38f), RoundedCornerShape(999.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
              Text(
                tag,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DesktopNewTaskDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
  var title by remember { mutableStateOf("") }
  var status by remember { mutableStateOf(TaskStatus.TODO) }
  val clean = title.trim()
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New task") },
    text = {
      Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Task title (e.g. Review nodo3)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        DesktopStatusDropdown(status = status, onSelect = { status = it.ifEmpty { TaskStatus.TODO } }, includeNone = false)
      }
    },
    confirmButton = {
      Button(onClick = { onCreate(clean, status) }, enabled = clean.isNotEmpty()) { Text("Create") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

// ---- Logs dialog ----------------------------------------------------------------------------

@Composable
private fun LogsDialog(c: DesktopController) {
  AlertDialog(
    onDismissRequest = { c.showLogsDialog = false },
    title = { Text("Logs") },
    text = {
      Column(Modifier.widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          "Log file: ${DesktopLog.path()?.toString() ?: "(not initialised)"}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer {
          Text(
            DesktopLog.recentLines(),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
          )
        }
      }
    },
    confirmButton = { TextButton(onClick = { c.showLogsDialog = false }) { Text("Close") } },
  )
}

// ---- Help dialog -----------------------------------------------------------------------------

@Composable
private fun HelpDialog(c: DesktopController) {
  val shortcuts =
    listOf(
      "Ctrl+N" to "New note",
      "Ctrl+Shift+N" to "New folder",
      "Ctrl+P" to "Search notes",
      "Ctrl+B" to "Toggle sidebar",
      "Ctrl+W" to "Close tab",
      "Ctrl+S" to "Sync now",
      "Ctrl+Shift+V" to "Toggle Markdown preview",
    )
  AlertDialog(
    onDismissRequest = { c.showHelpDialog = false },
    title = { Text("Help & about") },
    text = {
      Column(
        Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("Pageport $APP_VERSION", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
          "Plain-text notes in your own Google Drive. Android, Windows, Linux, macOS and an MCP server for AI agents.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        Text("Keyboard shortcuts", style = MaterialTheme.typography.labelLarge)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          shortcuts.forEach { (keys, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
              Box(
                Modifier.widthIn(min = 112.dp)
                  .clip(RoundedCornerShape(4.dp))
                  .background(MaterialTheme.colorScheme.surfaceVariant)
                  .padding(horizontal = 6.dp, vertical = 2.dp)
              ) {
                Text(keys, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
              }
              Spacer(Modifier.width(10.dp))
              Text(label, style = MaterialTheme.typography.bodySmall)
            }
          }
        }
        Text(
          "Mouse: drag notes or folders in the sidebar to move them; drag task cards between board columns. Click the version in the bottom-left corner to check for updates.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        Text("License", style = MaterialTheme.typography.labelLarge)
        Text(
          "Apache License 2.0. Copyright 2026 SergioZ3R0. See LICENSE and NOTICE in the repository.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
          HelpLink("Documentation") { c.openExternalUrl("https://pageport.scszero.com/docs.html") }
          HelpLink("GitHub") { c.openExternalUrl("https://github.com/SergioZ3R0/pageport") }
          HelpLink("License") { c.openExternalUrl("https://www.apache.org/licenses/LICENSE-2.0") }
        }
      }
    },
    confirmButton = { TextButton(onClick = { c.showHelpDialog = false }) { Text("Close") } },
  )
}

@Composable
private fun HelpLink(label: String, onClick: () -> Unit) {
  Text(
    label,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 2.dp),
  )
}

// ---- Profiles dialog ------------------------------------------------------------------------

@Composable
private fun ProfilesDialog(c: DesktopController) {
  var newName by remember { mutableStateOf("") }
  var reuseClient by remember { mutableStateOf(true) }
  var renamingId by remember { mutableStateOf<String?>(null) }
  var renameText by remember { mutableStateOf("") }
  var deletingId by remember { mutableStateOf<String?>(null) }
  AlertDialog(
    onDismissRequest = { c.showProfilesDialog = false },
    title = { Text("Profiles") },
    text = {
      Column(
        Modifier.widthIn(max = 600.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          "Each profile has its own Google account, Drive, notes database, settings and local mirror. Theme is shared by all profiles.",
          style = MaterialTheme.typography.bodySmall,
        )
        c.profiles.forEach { profile ->
          val isActive = profile.id == c.activeProfile.id
          Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant,
          ) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              if (renamingId == profile.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Profile name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                  )
                  Button(
                    onClick = {
                      c.renameProfile(profile.id, renameText)
                      renamingId = null
                    },
                    enabled = renameText.isNotBlank(),
                  ) { Text("Save") }
                  TextButton(onClick = { renamingId = null }) { Text("Cancel") }
                }
              } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Column(Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                      when {
                        isActive -> "Active"
                        profile.isDefault -> "Default profile"
                        else -> "Separate profile"
                      },
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                  if (!isActive) {
                    TextButton(onClick = { c.switchProfile(profile.id) }) { Text("Switch") }
                  }
                  TextButton(onClick = {
                    renamingId = profile.id
                    renameText = profile.name
                    deletingId = null
                  }) { Text("Rename") }
                  if (!profile.isDefault) {
                    TextButton(onClick = {
                      deletingId = if (deletingId == profile.id) null else profile.id
                      renamingId = null
                    }) { Text("Delete") }
                  }
                }
              }
              if (deletingId == profile.id) {
                Text(
                  "Delete \"${profile.name}\" from this computer? Its local notes database, sign-in and local mirror link are removed. Files in that Google Drive stay untouched.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.error,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                  Button(onClick = {
                    c.deleteProfile(profile.id)
                    deletingId = null
                  }) { Text("Delete local data") }
                  TextButton(onClick = { deletingId = null }) { Text("Cancel") }
                }
              }
            }
          }
        }
        HorizontalDivider()
        Text("New profile", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
          value = newName,
          onValueChange = { newName = it },
          label = { Text("Name (for example Work)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(
            checked = reuseClient && c.hasOAuthClient,
            onCheckedChange = { reuseClient = it },
            enabled = c.hasOAuthClient,
          )
          Text(
            "Use the same OAuth client as “${c.activeProfile.name}” (then just sign in with the other Google account)",
            style = MaterialTheme.typography.bodySmall,
          )
        }
        Button(
          onClick = {
            c.createProfile(newName, reuseClient && c.hasOAuthClient)
            newName = ""
          },
          enabled = newName.isNotBlank(),
        ) { Text("Create & switch") }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = { c.showProfilesDialog = false }) { Text("Close") } },
  )
}

// ---- Dialogs ---------------------------------------------------------------------------------

@Composable
private fun NewFolderDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
  var name by remember { mutableStateOf("") }
  val normalized = DesktopStore.normalizeFolder(name)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New folder") },
    text = {
      OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        singleLine = true,
        placeholder = { Text("Folder name (use / for subfolders)") },
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = {
      TextButton(onClick = { onCreate(normalized) }, enabled = normalized.isNotEmpty()) { Text("Create") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun MoveDialog(note: LocalNote, folders: List<String>, onDismiss: () -> Unit, onMove: (String) -> Unit) {
  var newFolder by remember { mutableStateOf("") }
  val normalized = DesktopStore.normalizeFolder(newFolder)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Move to folder") },
    text = {
      Column(Modifier.widthIn(max = 460.dp)) {
        Text(
          note.title.ifBlank { "Untitled" },
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Column(Modifier.verticalScroll(rememberScrollState()).height(220.dp)) {
          FolderChoice("Pageport (root)", selected = note.folder.isEmpty()) { onMove("") }
          folders.forEach { folder ->
            FolderChoice(folder, selected = note.folder == folder) { onMove(folder) }
          }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = newFolder,
          onValueChange = { newFolder = it },
          singleLine = true,
          placeholder = { Text("New folder (use / for subfolders)") },
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onMove(normalized) }, enabled = normalized.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
          Text("Create & move")
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun FolderChoice(label: String, selected: Boolean, onClick: () -> Unit) {
  Text(
    text = (if (selected) "● " else "○ ") + label,
    style = MaterialTheme.typography.bodyMedium,
    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 7.dp, horizontal = 4.dp),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun DesktopThemeDialog(currentPreference: String?, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
  val selected = ThemeCatalog.normalizePreference(currentPreference)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Theme") },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        ThemeChoiceRow(
          label = "System (follow light/dark mode)",
          selected = selected == ThemeCatalog.PREF_SYSTEM,
          left = ThemeCatalog.palette(ThemeId.GITHUB_LIGHT_HIGH_CONTRAST),
          right = ThemeCatalog.palette(ThemeId.GITHUB_DARK_HIGH_CONTRAST),
          onClick = { onSelect(ThemeCatalog.PREF_SYSTEM) },
        )
        ThemeCatalog.all.forEach { palette ->
          ThemeChoiceRow(
            label = palette.displayName,
            selected = selected == palette.id.storageKey,
            left = palette,
            right = null,
            onClick = { onSelect(palette.id.storageKey) },
          )
        }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
  )
}

@Composable
private fun ThemeChoiceRow(label: String, selected: Boolean, left: ThemePalette, right: ThemePalette?, onClick: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      Modifier.size(width = 52.dp, height = 30.dp)
        .clip(RoundedCornerShape(6.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
    ) {
      ThemeSwatchHalf(left, Modifier.weight(1f))
      if (right != null) ThemeSwatchHalf(right, Modifier.weight(1f))
    }
    Spacer(Modifier.width(12.dp))
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    RadioButton(selected = selected, onClick = null)
  }
}

@Composable
private fun ThemeSwatchHalf(palette: ThemePalette, modifier: Modifier) {
  Box(modifier.fillMaxHeight().background(Color(palette.background)), contentAlignment = Alignment.Center) {
    Text("Aa", color = Color(palette.primary), fontSize = 10.sp, fontWeight = FontWeight.Bold)
  }
}

// ---- Text helpers ----------------------------------------------------------------------------

private fun syncText(controller: DesktopController): String =
  when (val state = controller.syncState) {
    is DesktopSyncState.Syncing -> "Syncing with Google Drive…"
    is DesktopSyncState.Success -> summaryText(state.summary, state.at)
    is DesktopSyncState.Error -> state.message
    DesktopSyncState.Idle ->
      if (controller.connected) "Connected as ${controller.email ?: "your Google account"}" else "Not connected"
  }

private fun summaryText(summary: SyncSummary, at: Long): String {
  val parts = ArrayList<String>()
  if (summary.uploaded > 0) parts += "${summary.uploaded} uploaded"
  if (summary.downloaded > 0) parts += "${summary.downloaded} downloaded"
  val deleted = summary.deletedRemotely + summary.deletedLocally
  if (deleted > 0) parts += "$deleted deleted"
  if (summary.conflicts > 0) parts += "${summary.conflicts} conflict(s) resolved"
  val base = if (parts.isEmpty()) "Everything synced" else "Synced: " + parts.joinToString(", ")
  return "$base · ${formatTime(at)}"
}

private fun formatTime(millis: Long): String =
  DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault()).format(Date(millis))
