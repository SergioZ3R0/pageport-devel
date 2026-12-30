package com.pageport.notes.ui.tasks

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pageport.notes.R
import com.pageport.notes.core.TaskStatus

@Composable
fun taskStatusLabel(status: String): String =
  stringResource(
    when (status) {
      TaskStatus.TODO -> R.string.task_status_todo
      TaskStatus.IN_PROGRESS -> R.string.task_status_in_progress
      TaskStatus.ON_HOLD -> R.string.task_status_on_hold
      TaskStatus.DONE -> R.string.task_status_done
      else -> R.string.task_status_none
    }
  )

fun taskStatusColor(status: String): Color =
  when (status) {
    TaskStatus.TODO -> Color(0xFF2563EB)
    TaskStatus.IN_PROGRESS -> Color(0xFF7C3AED)
    TaskStatus.ON_HOLD -> Color(0xFFD97706)
    TaskStatus.DONE -> Color(0xFF16A34A)
    else -> Color(0xFF6B7280)
  }

/**
 * Compact dropdown to set the task board status of a note. Used in the editor and on board
 * cards. Selecting [TaskStatus] "" removes the note from the board.
 */
@Composable
fun TaskStatusDropdown(
  status: String,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  includeNone: Boolean = true,
) {
  var open by remember { mutableStateOf(false) }
  Box(modifier) {
    OutlinedButton(
      onClick = { open = true },
      contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 2.dp) else PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
      Text(
        if (status.isEmpty()) stringResource(R.string.task_field_none)
        else stringResource(R.string.task_field_status, taskStatusLabel(status)),
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
      )
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      if (includeNone) {
        DropdownMenuItem(
          text = { Text(stringResource(R.string.task_remove_from_board)) },
          onClick = {
            open = false
            onSelect("")
          },
        )
      }
      TaskStatus.ALL.forEach { option ->
        DropdownMenuItem(
          text = { Text(taskStatusLabel(option)) },
          onClick = {
            open = false
            onSelect(option)
          },
        )
      }
    }
  }
}
