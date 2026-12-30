package com.pageport.notes

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.pageport.notes.ui.editor.EditorScreen
import com.pageport.notes.ui.editor.EditorViewModel
import com.pageport.notes.ui.notes.NotesListScreen
import com.pageport.notes.ui.notes.NotesViewModel
import com.pageport.notes.ui.setup.SetupScreen
import com.pageport.notes.ui.setup.SetupViewModel
import com.pageport.notes.ui.tasks.TasksBoardScreen
import com.pageport.notes.ui.tasks.TasksViewModel
import java.util.UUID

@Composable
fun MainNavigation() {
  val context = LocalContext.current
  val container = (context.applicationContext as PageportApp).container
  val backStack = rememberNavBackStack(NotesList)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<NotesList> {
          val viewModel: NotesViewModel = viewModel(key = "notes-${container.profileId}") { NotesViewModel(container) }
          NotesListScreen(
            viewModel = viewModel,
            onOpenNote = { noteId -> backStack.add(Editor(noteId)) },
            onCreateNote = { folder -> backStack.add(Editor(UUID.randomUUID().toString(), folder)) },
            onOpenSetup = { backStack.add(Setup) },
            onOpenTasks = { backStack.add(TasksBoard) },
          )
        }
        entry<TasksBoard> {
          val viewModel: TasksViewModel =
            viewModel(key = "tasks-${container.profileId}") { TasksViewModel(container) }
          TasksBoardScreen(
            viewModel = viewModel,
            onBack = { backStack.removeLastOrNull() },
            onOpenTask = { noteId -> backStack.add(Editor(noteId)) },
          )
        }
        entry<Editor> { key ->
          val viewModel: EditorViewModel =
            viewModel(key = "editor-${container.profileId}-${key.noteId}") { EditorViewModel(container, key.noteId, key.folder) }
          EditorScreen(viewModel = viewModel, onBack = { backStack.removeLastOrNull() })
        }
        entry<Setup> {
          val viewModel: SetupViewModel = viewModel(key = "setup-${container.profileId}") { SetupViewModel(container) }
          SetupScreen(viewModel = viewModel, onBack = { backStack.removeLastOrNull() })
        }
      },
  )
}
