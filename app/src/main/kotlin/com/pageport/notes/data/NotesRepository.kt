package com.pageport.notes.data

import com.pageport.notes.core.LocalFolder
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.NoteLocalStore
import com.pageport.notes.core.TaskStatus
import com.pageport.notes.data.local.NotesDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Local notes repository. Implements [NoteLocalStore] so [SyncEngine] can read and write
 * through the same serialized path as the UI. Every write is serialized with a mutex so
 * keystroke saves and background syncs never interleave into an inconsistent state.
 */
class NotesRepository(
  private val db: NotesDatabase,
  private val io: CoroutineDispatcher = Dispatchers.IO,
) : NoteLocalStore {

  private val writeMutex = Mutex()
  private val _allNotes = MutableStateFlow<List<LocalNote>>(emptyList())
  private val _folders = MutableStateFlow<List<LocalFolder>>(emptyList())

  /** All rows, including tombstones. UI should filter `!deleted`. */
  val allNotes: StateFlow<List<LocalNote>> = _allNotes

  /** Explicitly known folders (may be empty). Folders implied by notes are derived by the UI. */
  val folders: StateFlow<List<LocalFolder>> = _folders

  suspend fun load() {
    refresh()
  }

  private suspend fun refresh() {
    val (notes, folders) = withContext(io) { db.readAll() to db.readFolders() }
    _allNotes.value = notes
    _folders.value = folders
  }

  override suspend fun getAll(): List<LocalNote> = withContext(io) { db.readAll() }

  override suspend fun getFolders(): List<LocalFolder> = withContext(io) { db.readFolders() }

  override suspend fun upsertFolder(folder: LocalFolder) {
    writeMutex.withLock { withContext(io) { db.upsertFolder(folder) } }
    refresh()
  }

  override suspend fun deleteFolder(path: String) {
    writeMutex.withLock { withContext(io) { db.deleteFolder(path) } }
    refresh()
  }

  override suspend fun upsert(note: LocalNote) {
    writeMutex.withLock { withContext(io) { db.upsert(note) } }
    refresh()
  }

  override suspend fun deleteHard(id: String) {
    writeMutex.withLock { withContext(io) { db.delete(id) } }
    refresh()
  }

  suspend fun find(id: String): LocalNote? = withContext(io) { db.find(id) }

  /**
   * Saves what the user typed. An empty brand-new note is discarded; emptying an
   * existing note turns it into a deletion tombstone (it gets removed from Drive on sync).
   *
   * @param folder initial folder for a brand-new note (ignored for existing notes; use
   *   [moveToFolder] to change the folder of an existing note)
   */
  suspend fun saveDraft(
    id: String,
    title: String,
    body: String,
    folder: String? = null,
    status: String? = null,
    now: Long = System.currentTimeMillis(),
  ) {
    val normalizedStatus = status?.let { TaskStatus.normalize(it) }
    writeMutex.withLock {
      withContext(io) {
        val existing = db.find(id)
        val statusUnchanged = normalizedStatus == null || existing == null || normalizedStatus == existing.status
        // Nothing changed (e.g. opening and closing a note): don't mark it dirty.
        if (existing != null && !existing.deleted && existing.title == title && existing.body == body && statusUnchanged) {
          return@withContext
        }
        val blank = title.isBlank() && body.isBlank()
        if (blank) {
          if (existing != null && !existing.deleted) {
            // Emptying an existing note means deleting it.
            db.upsert(existing.copy(deleted = true, dirty = true, updatedAt = now))
            DiagLog.log("Repo", "saveDraft: empty content -> tombstone note=${id.take(8)}")
          }
        } else if (existing == null) {
          db.upsert(
            LocalNote(
              id = id,
              title = title,
              body = body,
              createdAt = now,
              updatedAt = now,
              dirty = true,
              folder = normalizeFolder(folder ?: ""),
              status = normalizedStatus ?: "",
            )
          )
          DiagLog.log("Repo", "saveDraft: insert new dirty note=${id.take(8)}")
        } else {
          db.upsert(
            existing.copy(
              title = title,
              body = body,
              updatedAt = now,
              deleted = false,
              dirty = true,
              status = normalizedStatus ?: existing.status,
            )
          )
          DiagLog.log("Repo", "saveDraft: mark dirty note=${id.take(8)} title=${title.take(24)}")
        }
      }
    }
    refresh()
  }

  /**
   * Changes the task board status of a note (`todo`, `in-progress`, `on-hold`, `done`, or ""
   * to remove it from the board). Marks it dirty so the change is uploaded on the next sync.
   */
  suspend fun setStatus(id: String, status: String, now: Long = System.currentTimeMillis()) {
    val normalized = TaskStatus.normalize(status)
    writeMutex.withLock {
      withContext(io) {
        val existing = db.find(id) ?: return@withContext
        if (existing.deleted || existing.status == normalized) return@withContext
        db.upsert(existing.copy(status = normalized, dirty = true, updatedAt = now))
        DiagLog.log("Repo", "setStatus note=${id.take(8)} status='$normalized'")
      }
    }
    refresh()
  }

  /** Creates a new task note with [title] and [status] (title is required). */
  suspend fun createTask(
    id: String,
    title: String,
    status: String,
    folder: String = "",
    now: Long = System.currentTimeMillis(),
  ) {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) return
    writeMutex.withLock {
      withContext(io) {
        db.upsert(
          LocalNote(
            id = id,
            title = cleanTitle,
            body = "",
            createdAt = now,
            updatedAt = now,
            dirty = true,
            folder = normalizeFolder(folder),
            status = TaskStatus.normalize(status).ifEmpty { TaskStatus.TODO },
          )
        )
        DiagLog.log("Repo", "createTask note=${id.take(8)} status='${TaskStatus.normalize(status).ifEmpty { TaskStatus.TODO }}'")
      }
    }
    refresh()
  }

  /** Soft-deletes a note: it disappears from the list and is pushed to Drive on the next sync. */
  suspend fun delete(id: String, now: Long = System.currentTimeMillis()) {
    writeMutex.withLock {
      withContext(io) {
        db.find(id)?.let { db.upsert(it.copy(deleted = true, dirty = true, updatedAt = now)) }
      }
    }
    refresh()
  }

  /**
   * Creates a folder (and any missing parent folders) locally. It will be created in Drive on
   * the next sync. [path] is absolute relative to the Pageport root, e.g. "Work/2026".
   * Returns the normalized path.
   */
  suspend fun createFolder(path: String): String {
    val normalized = normalizeFolder(path)
    if (normalized.isEmpty()) return ""
    writeMutex.withLock {
      withContext(io) {
        var acc = ""
        for (segment in normalized.split('/')) {
          acc = if (acc.isEmpty()) segment else "$acc/$segment"
          val existing = db.findFolder(acc)
          if (existing == null) {
            db.upsertFolder(LocalFolder(path = acc, synced = false))
          } else if (existing.deleted) {
            // Re-creating a folder that was deleted: it must be created again in Drive.
            db.upsertFolder(LocalFolder(path = acc, synced = false, deleted = false))
          }
        }
      }
    }
    refresh()
    DiagLog.log("Repo", "createFolder '$normalized'")
    return normalized
  }

  /**
   * Deletes a folder with everything inside it: notes and subfolders are tombstoned and moved
   * to the Drive trash on the next sync (trashing the folder in Drive also trashes its content).
   */
  suspend fun deleteFolder(path: String, now: Long = System.currentTimeMillis()) {
    val target = normalizeFolder(path)
    if (target.isEmpty()) return
    writeMutex.withLock {
      withContext(io) {
        val prefix = "$target/"
        val targetRow = db.findFolder(target)
        db.upsertFolder(LocalFolder(target, synced = targetRow?.synced ?: true, deleted = true))
        for (folder in db.readFolders()) {
          if (folder.path.startsWith(prefix) && !folder.deleted) {
            db.upsertFolder(folder.copy(deleted = true))
          }
        }
        for (note in db.readAll()) {
          if (!note.deleted && (note.folder == target || note.folder.startsWith(prefix))) {
            db.upsert(note.copy(deleted = true, dirty = true, updatedAt = now))
          }
        }
      }
    }
    refresh()
    DiagLog.log("Repo", "deleteFolder '$target' (notes and subfolders tombstoned)")
  }

  /** Moves a note to another folder ("" is the root of Pageport). The move is pushed on next sync. */
  suspend fun moveToFolder(id: String, folder: String, now: Long = System.currentTimeMillis()) {
    val target = normalizeFolder(folder)
    writeMutex.withLock {
      withContext(io) {
        val existing = db.find(id) ?: return@withContext
        if (existing.deleted || existing.folder == target) return@withContext
        db.upsert(existing.copy(folder = target, dirty = true, updatedAt = now))
        DiagLog.log("Repo", "move note=${id.take(8)} -> folder='$target'")
      }
    }
    refresh()
  }

  companion object {
    /** Normalizes a folder path: trims segments, collapses slashes, drops empty ones. */
    fun normalizeFolder(path: String): String =
      path.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")
  }
}
