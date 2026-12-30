package com.pageport.notes.core

/**
 * Task board statuses stored in the note front matter (`status: todo`, `in-progress`, ...).
 * An empty string means the note is a regular note, not a task and it does not appear on the board.
 */
object TaskStatus {
  const val TODO = "todo"
  const val IN_PROGRESS = "in-progress"
  const val ON_HOLD = "on-hold"
  const val DONE = "done"

  val ALL = listOf(TODO, IN_PROGRESS, ON_HOLD, DONE)

  /** Maps user-typed / legacy spellings to a canonical status key, or "" for none/unknown. */
  fun normalize(raw: String?): String {
    val value = raw?.trim()?.lowercase()?.replace('_', '-')?.replace(Regex("\\s+"), " ") ?: return ""
    return when (value) {
      TODO, "to-do", "to do", "pending", "backlog" -> TODO
      IN_PROGRESS, "inprogress", "in progress", "doing", "progress", "wip" -> IN_PROGRESS
      ON_HOLD, "onhold", "on hold", "hold", "blocked", "waiting", "paused" -> ON_HOLD
      DONE, "complete", "completed", "finished" -> DONE
      else -> ""
    }
  }

  /** English display label (Android localizes via string resources). */
  fun label(status: String): String =
    when (status) {
      TODO -> "Todo"
      IN_PROGRESS -> "In progress"
      ON_HOLD -> "On hold"
      DONE -> "Done"
      else -> "No status"
    }
}
