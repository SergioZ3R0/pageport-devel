package com.pageport.notes.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pageport.notes.R
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.TaskStatus
import com.pageport.notes.data.sync.SyncState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private data class TaskDragInfo(
  val noteId: String,
  val title: String,
  val fromStatus: String,
  val position: Offset,
)

/** Hit-tests dragged task cards against the column bounds (root coordinates). */
private class TaskBoardDragState(private val onDrop: (String, String) -> Unit) {
  var drag by mutableStateOf<TaskDragInfo?>(null)
  var targetStatus by mutableStateOf<String?>(null)
  private val columnBounds = mutableMapOf<String, Rect>()

  fun registerColumn(status: String, bounds: Rect) {
    columnBounds[status] = bounds
  }

  fun start(note: LocalNote, title: String, position: Offset) {
    drag = TaskDragInfo(note.id, title, note.status, position)
    targetStatus = null
  }

  fun update(position: Offset) {
    val current = drag ?: return
    drag = current.copy(position = position)
    targetStatus = columnBounds.entries.firstOrNull { (_, bounds) -> bounds.contains(position) }?.key
  }

  fun end() {
    val current = drag
    val target = targetStatus
    drag = null
    targetStatus = null
    if (current != null && target != null && target != current.fromStatus) onDrop(current.noteId, target)
  }

  fun cancel() {
    drag = null
    targetStatus = null
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksBoardScreen(
  viewModel: TasksViewModel,
  onBack: () -> Unit,
  onOpenTask: (String) -> Unit,
) {
  val notes by viewModel.notes.collectAsStateWithLifecycle()
  val syncState by viewModel.syncState.collectAsStateWithLifecycle()
  val readOnly by viewModel.readOnly.collectAsStateWithLifecycle()
  val tasks = remember(notes) { notes.filter { !it.deleted && it.status.isNotEmpty() } }
  var showNewTask by remember { mutableStateOf(false) }
  val dragState = remember(viewModel) { TaskBoardDragState { noteId, status -> viewModel.setStatus(noteId, status) } }

  BackHandler(onBack = onBack)

  // Refresh on entering/returning to the foreground and every minute while the board is visible,
  // so tasks edited on another device show up without touching anything (no special kiosk mode).
  LifecycleResumeEffect(Unit) {
    viewModel.refreshFromDrive()
    onPauseOrDispose {}
  }
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      while (true) {
        delay(60_000L)
        viewModel.refreshFromDrive()
      }
    }
  }

  Box(Modifier.fillMaxSize()) {
    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(stringResource(R.string.tasks_title), fontWeight = FontWeight.SemiBold)
              if (readOnly) {
                Spacer(Modifier.width(8.dp))
                Text(
                  stringResource(R.string.task_board_read_only),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          },
          navigationIcon = {
            IconButton(onClick = onBack) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
          },
          actions = {
            IconButton(onClick = { viewModel.setReadOnly(!readOnly) }) {
              Icon(
                Icons.Default.Lock,
                contentDescription = stringResource(R.string.task_board_read_only_desc),
                tint = if (readOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (syncState is SyncState.Syncing) {
              Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
              }
            } else {
              IconButton(onClick = viewModel::refreshFromDrive) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.sync_now))
              }
            }
          },
          colors =
            TopAppBarDefaults.topAppBarColors(
              containerColor = MaterialTheme.colorScheme.surface,
              titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
      },
      floatingActionButton = {
        if (!readOnly) {
          FloatingActionButton(onClick = { showNewTask = true }) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.task_new))
          }
        }
      },
    ) { innerPadding ->
      Column(Modifier.padding(innerPadding).fillMaxSize()) {
        if (readOnly) {
          Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Text(
              stringResource(R.string.task_board_read_only_banner),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
          }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
          val columnWidth = minOf(310.dp, maxWidth * 0.86f)
          Row(
            Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            TaskStatus.ALL.forEach { status ->
              val columnTasks = tasks.filter { it.status == status }.sortedByDescending { it.updatedAt }
              TaskColumn(
                status = status,
                tasks = columnTasks,
                modifier = Modifier.width(columnWidth).fillMaxHeight(),
                readOnly = readOnly,
                dragState = dragState,
                onOpenTask = onOpenTask,
                onSetStatus = viewModel::setStatus,
              )
            }
          }
        }
      }
    }
    dragState.drag?.let { info -> TaskDragGhost(info) }
  }

  if (showNewTask && !readOnly) {
    NewTaskDialog(
      onDismiss = { showNewTask = false },
      onCreate = { title, status ->
        viewModel.createTask(title, status)
        showNewTask = false
      },
    )
  }
}

@Composable
private fun TaskDragGhost(info: TaskDragInfo) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    shadowElevation = 8.dp,
    modifier = Modifier.offset { IntOffset(info.position.x.roundToInt() + 18, info.position.y.roundToInt() + 14) },
  ) {
    Text(
      info.title,
      style = MaterialTheme.typography.titleSmall,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.widthIn(max = 220.dp).padding(horizontal = 12.dp, vertical = 8.dp),
    )
  }
}

@Composable
private fun TaskColumn(
  status: String,
  tasks: List<LocalNote>,
  modifier: Modifier = Modifier,
  readOnly: Boolean,
  dragState: TaskBoardDragState,
  onOpenTask: (String) -> Unit,
  onSetStatus: (String, String) -> Unit,
) {
  val accent = taskStatusColor(status)
  val isDropTarget = dragState.targetStatus == status
  Surface(
    modifier =
      modifier
        .onGloballyPositioned { dragState.registerColumn(status, it.boundsInRoot()) }
        .then(if (isDropTarget) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)) else Modifier),
    shape = RoundedCornerShape(16.dp),
    color =
      if (isDropTarget) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
      else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
  ) {
    Column(Modifier.fillMaxSize().padding(10.dp)) {
      Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(8.dp))
        Text(
          taskStatusLabel(status),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        Text(
          tasks.size.toString(),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (tasks.isEmpty()) {
        Text(
          stringResource(R.string.task_empty_column),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
        )
      } else {
        LazyColumn(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          contentPadding = PaddingValues(bottom = 88.dp),
        ) {
          items(tasks, key = { it.id }) { note ->
            TaskCard(
              note = note,
              accent = accent,
              readOnly = readOnly,
              dragState = dragState,
              onClick = { onOpenTask(note.id) },
              onSetStatus = { newStatus -> onSetStatus(note.id, newStatus) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun TaskCard(
  note: LocalNote,
  accent: Color,
  readOnly: Boolean,
  dragState: TaskBoardDragState,
  onClick: () -> Unit,
  onSetStatus: (String) -> Unit,
) {
  var menuOpen by remember { mutableStateOf(false) }
  var cardCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
  val title = note.title.ifBlank { stringResource(R.string.untitled) }
  ElevatedCard(
    Modifier
      .fillMaxWidth()
      .onGloballyPositioned { cardCoordinates = it }
      .clip(RoundedCornerShape(12.dp))
      .clickable(enabled = !readOnly, onClick = onClick)
      .pointerInput(note.id, readOnly) {
        if (!readOnly) {
          detectDragGesturesAfterLongPress(
            onDragStart = { offset ->
              val coordinates = cardCoordinates
              if (coordinates != null && coordinates.isAttached) {
                dragState.start(note, title, coordinates.localToRoot(offset))
              }
            },
            onDrag = { change, dragAmount ->
              change.consume()
              val current = dragState.drag?.position ?: return@detectDragGesturesAfterLongPress
              dragState.update(current + dragAmount)
            },
            onDragEnd = { dragState.end() },
            onDragCancel = { dragState.cancel() },
          )
        }
      }
  ) {
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 10.dp, end = 4.dp)) {
      Row(verticalAlignment = Alignment.Top) {
        Text(
          title,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f).padding(top = 2.dp),
        )
        if (!readOnly) {
          Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
              Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
              TaskStatus.ALL.forEach { option ->
                DropdownMenuItem(
                  text = { Text(if (option == note.status) "✓ ${taskStatusLabel(option)}" else taskStatusLabel(option)) },
                  onClick = {
                    menuOpen = false
                    onSetStatus(option)
                  },
                )
              }
              HorizontalDivider()
              DropdownMenuItem(
                text = { Text(stringResource(R.string.task_remove_from_board)) },
                onClick = {
                  menuOpen = false
                  onSetStatus("")
                },
              )
            }
          }
        }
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
          Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
          Spacer(Modifier.width(6.dp))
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
              Modifier
                .clip(RoundedCornerShape(999.dp))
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
private fun NewTaskDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
  var title by remember { mutableStateOf("") }
  var status by remember { mutableStateOf(TaskStatus.TODO) }
  val clean = title.trim()
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.task_new)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          singleLine = true,
          placeholder = { Text(stringResource(R.string.task_new_title_hint)) },
          modifier = Modifier.fillMaxWidth(),
        )
        TaskStatusDropdown(
          status = status,
          onSelect = { status = it.ifEmpty { TaskStatus.TODO } },
          includeNone = false,
        )
      }
    },
    confirmButton = {
      TextButton(onClick = { onCreate(clean, status) }, enabled = clean.isNotEmpty()) {
        Text(stringResource(R.string.create))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
    },
  )
}
