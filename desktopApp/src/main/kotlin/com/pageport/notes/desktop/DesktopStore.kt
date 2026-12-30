package com.pageport.notes.desktop

import com.pageport.notes.core.LocalFolder
import com.pageport.notes.core.LocalNote
import com.pageport.notes.core.NoteFormat
import com.pageport.notes.core.NoteLocalStore
import com.pageport.notes.core.TaskStatus
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/**
 * SQLite persistence for the desktop client (schema-compatible with the Android app: same
 * tables `notes` and `folders`). One short-lived JDBC connection per operation keeps things
 * simple and safe.
 */
class DesktopStore(dbPath: Path) : NoteLocalStore {
  private val url = "jdbc:sqlite:${dbPath.toAbsolutePath()}"
  private val monitor = Any()

  init {
    dbPath.parent?.let { Files.createDirectories(it) }
    DriverManager.getConnection(url).use { c ->
      c.createStatement().use { st ->
        st.executeUpdate(
          """
          CREATE TABLE IF NOT EXISTS notes (
            id TEXT PRIMARY KEY NOT NULL,
            title TEXT NOT NULL,
            body TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            deleted INTEGER NOT NULL DEFAULT 0,
            dirty INTEGER NOT NULL DEFAULT 1,
            drive_file_id TEXT,
            remote_modified_at INTEGER,
            synced_hash TEXT,
            remote_text_hash TEXT,
            folder TEXT NOT NULL DEFAULT '',
            tags TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL DEFAULT ''
          )
          """.trimIndent()
        )
        try {
          st.executeUpdate("ALTER TABLE notes ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
        } catch (_: Exception) {
          // Column already exists.
        }
        var statusColumnAdded = false
        try {
          st.executeUpdate("ALTER TABLE notes ADD COLUMN status TEXT NOT NULL DEFAULT ''")
          statusColumnAdded = true
        } catch (_: Exception) {
          // Column already exists.
        }
        if (statusColumnAdded) {
          // Notes synced by versions without task status did not read `status:` from Drive.
          // Clear the remote timestamp of clean notes so the next sync re-downloads them once.
          st.executeUpdate("UPDATE notes SET remote_modified_at = NULL WHERE dirty = 0 AND deleted = 0")
        }
        st.executeUpdate(
          "CREATE TABLE IF NOT EXISTS folders (path TEXT PRIMARY KEY NOT NULL, synced INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0, moved_from TEXT)"
        )
        // Databases created before 0.6.0 lack the folders.deleted column.
        try {
          st.executeUpdate("ALTER TABLE folders ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        } catch (_: Exception) {
          // Column already exists.
        }
        // Databases created before 0.10.0 lack the folders.moved_from column.
        try {
          st.executeUpdate("ALTER TABLE folders ADD COLUMN moved_from TEXT")
        } catch (_: Exception) {
          // Column already exists.
        }
      }
    }
  }

  private fun <T> withConnection(block: (Connection) -> T): T = DriverManager.getConnection(url).use(block)

  fun readAll(): List<LocalNote> =
    synchronized(monitor) {
      withConnection { c ->
        val list = ArrayList<LocalNote>()
        c.createStatement().use { st ->
          st.executeQuery("SELECT * FROM notes ORDER BY updated_at DESC").use { rs -> while (rs.next()) list += rs.toNote() }
        }
        list
      }
    }

  fun find(id: String): LocalNote? =
    synchronized(monitor) {
      withConnection { c ->
        c.prepareStatement("SELECT * FROM notes WHERE id = ?").use { ps ->
          ps.setString(1, id)
          ps.executeQuery().use { rs -> if (rs.next()) rs.toNote() else null }
        }
      }
    }

  fun readFolders(): List<LocalFolder> =
    synchronized(monitor) {
      withConnection { c -> readFolderRows(c) }
    }

  private fun readFolderRows(c: Connection): List<LocalFolder> {
    val list = ArrayList<LocalFolder>()
    c.createStatement().use { st ->
      st.executeQuery("SELECT path, synced, deleted, moved_from FROM folders ORDER BY path").use { rs ->
        while (rs.next()) {
          val path = rs.getString(1)
          if (path.isNotEmpty()) {
            list += LocalFolder(path, rs.getInt(2) != 0, rs.getInt(3) != 0, rs.getString(4))
          }
        }
      }
    }
    return list
  }

  private fun readFolderRow(c: Connection, path: String): LocalFolder? =
    c.prepareStatement("SELECT path, synced, deleted, moved_from FROM folders WHERE path = ?").use { ps ->
      ps.setString(1, path)
      ps.executeQuery().use { rs ->
        if (rs.next()) LocalFolder(rs.getString(1), rs.getInt(2) != 0, rs.getInt(3) != 0, rs.getString(4)) else null
      }
    }

  private fun readNotes(c: Connection): List<LocalNote> {
    val list = ArrayList<LocalNote>()
    c.createStatement().use { st ->
      st.executeQuery("SELECT * FROM notes ORDER BY updated_at DESC").use { rs -> while (rs.next()) list += rs.toNote() }
    }
    return list
  }

  private fun upsertFolderRow(c: Connection, folder: LocalFolder) {
    c.prepareStatement("INSERT OR REPLACE INTO folders (path, synced, deleted, moved_from) VALUES (?, ?, ?, ?)").use { ps ->
      ps.setString(1, folder.path)
      ps.setInt(2, if (folder.synced) 1 else 0)
      ps.setInt(3, if (folder.deleted) 1 else 0)
      ps.setString(4, folder.movedFrom)
      ps.executeUpdate()
    }
  }

  private fun deleteFolderRow(c: Connection, path: String) {
    c.prepareStatement("DELETE FROM folders WHERE path = ?").use { ps ->
      ps.setString(1, path)
      ps.executeUpdate()
    }
  }

  /** Creates the folder rows for [path] and its missing ancestors (local only, unsynced). */
  private fun ensureFolderChain(c: Connection, path: String) {
    val normalized = normalizeFolder(path)
    if (normalized.isEmpty()) return
    var acc = ""
    for (segment in normalized.split('/')) {
      acc = if (acc.isEmpty()) segment else "$acc/$segment"
      val existing = readFolderRow(c, acc)
      if (existing == null) {
        upsertFolderRow(c, LocalFolder(acc, synced = false, deleted = false))
      } else if (existing.deleted) {
        upsertFolderRow(c, existing.copy(synced = false, deleted = false, movedFrom = null))
      }
    }
  }

  override suspend fun getAll(): List<LocalNote> = readAll()

  override suspend fun upsert(note: LocalNote) {
    synchronized(monitor) { withConnection { c -> upsertNote(c, note) } }
  }

  override suspend fun deleteHard(id: String) {
    synchronized(monitor) {
      withConnection { c -> c.prepareStatement("DELETE FROM notes WHERE id = ?").use { ps -> ps.setString(1, id); ps.executeUpdate() } }
    }
  }

  override suspend fun getFolders(): List<LocalFolder> = readFolders()

  override suspend fun upsertFolder(folder: LocalFolder) {
    synchronized(monitor) { withConnection { c -> upsertFolderRow(c, folder) } }
  }

  override suspend fun deleteFolder(path: String) {
    synchronized(monitor) { withConnection { c -> deleteFolderRow(c, path) } }
  }

  /**
   * Saves the editor text. Unchanged text is a no-op; emptying an existing note tombstones it.
   * [tags] == null keeps the tags of an existing note (and leaves new notes untagged).
   */
  fun saveDraft(
    id: String,
    title: String,
    body: String,
    folder: String,
    tags: List<String>? = null,
    status: String? = null,
    now: Long = System.currentTimeMillis(),
  ) {
    val normalizedTags = tags?.let { NoteFormat.normalizeTags(it) }
    val normalizedStatus = status?.let { TaskStatus.normalize(it) }
    synchronized(monitor) {
      withConnection { c ->
        val existing = findRow(c, id)
        val tagsUnchanged = normalizedTags == null || existing == null || normalizedTags == existing.tags
        val statusUnchanged = normalizedStatus == null || existing == null || normalizedStatus == existing.status
        if (existing != null && !existing.deleted && existing.title == title && existing.body == body && tagsUnchanged && statusUnchanged) return@withConnection
        val blank = title.isBlank() && body.isBlank()
        if (blank) {
          if (existing != null && !existing.deleted) upsertNote(c, existing.copy(deleted = true, dirty = true, updatedAt = now))
        } else if (existing == null) {
          upsertNote(
            c,
            LocalNote(
              id = id,
              title = title,
              body = body,
              createdAt = now,
              updatedAt = now,
              dirty = true,
              folder = normalizeFolder(folder),
              tags = normalizedTags ?: emptyList(),
              status = normalizedStatus ?: "",
            ),
          )
        } else {
          upsertNote(
            c,
            existing.copy(
              title = title,
              body = body,
              updatedAt = now,
              deleted = false,
              dirty = true,
              tags = normalizedTags ?: existing.tags,
              status = normalizedStatus ?: existing.status,
            ),
          )
        }
      }
    }
  }

  /** Clears the last-seen Drive timestamp of clean notes so the next sync re-pulls them once. */
  fun resetCleanRemoteTimestamps() {
    synchronized(monitor) {
      withConnection { c ->
        c.createStatement().use { st ->
          st.executeUpdate("UPDATE notes SET remote_modified_at = NULL WHERE dirty = 0 AND deleted = 0")
        }
      }
    }
  }

  /** Changes the task board status ("" removes the note from the board). Marks the note dirty. */
  fun setStatus(id: String, status: String, now: Long = System.currentTimeMillis()) {
    val normalized = TaskStatus.normalize(status)
    synchronized(monitor) {
      withConnection { c ->
        val existing = findRow(c, id) ?: return@withConnection
        if (existing.deleted || existing.status == normalized) return@withConnection
        upsertNote(c, existing.copy(status = normalized, dirty = true, updatedAt = now))
      }
    }
  }

  fun delete(id: String, now: Long = System.currentTimeMillis()) {
    synchronized(monitor) {
      withConnection { c ->
        findRow(c, id)?.let { upsertNote(c, it.copy(deleted = true, dirty = true, updatedAt = now)) }
      }
    }
  }

  fun moveToFolder(id: String, folder: String, now: Long = System.currentTimeMillis()) {
    val target = normalizeFolder(folder)
    synchronized(monitor) {
      withConnection { c ->
        val existing = findRow(c, id) ?: return@withConnection
        if (existing.deleted || existing.folder == target) return@withConnection
        upsertNote(c, existing.copy(folder = target, dirty = true, updatedAt = now))
      }
    }
  }

  /**
   * Moves (and/or renames) a folder: every live note and subfolder under [path] is re-pathed
   * under [newParent] ("" is the Pageport root). The top folder row is flagged with
   * `movedFrom = old path` and `synced = false` so the next sync asks Drive to move the real
   * folder (keeping its Drive id) instead of creating a new one.
   *
   * Returns false when [path] is empty, the move would nest a folder inside itself, the source
   * was deleted or the destination path is already taken (folder or notes).
   */
  fun moveFolder(path: String, newParent: String, now: Long = System.currentTimeMillis()): Boolean {
    val old = normalizeFolder(path)
    if (old.isEmpty()) return false
    val parent = normalizeFolder(newParent)
    if (parent == old || parent.startsWith("$old/")) return false
    val name = old.substringAfterLast('/')
    val newPath = if (parent.isEmpty()) name else "$parent/$name"
    if (newPath == old) return false
    synchronized(monitor) {
      return withConnection { c ->
        val folderRows = readFolderRows(c)
        val oldRow = folderRows.firstOrNull { it.path == old }
        if (oldRow?.deleted == true) return@withConnection false
        val notes = readNotes(c)
        val oldPrefix = "$old/"
        val isLiveUnderOld: (String) -> Boolean = { folder -> folder == old || folder.startsWith(oldPrefix) }
        val exists = oldRow != null || folderRows.any { isLiveUnderOld(it.path) } || notes.any { !it.deleted && isLiveUnderOld(it.folder) }
        if (!exists) return@withConnection false
        if (folderRows.any { it.path == newPath }) return@withConnection false
        if (notes.any { it.folder == newPath || it.folder.startsWith("$newPath/") }) return@withConnection false
        c.autoCommit = false
        try {
          if (parent.isNotEmpty()) ensureFolderChain(c, parent)
          for (note in notes) {
            if (!note.deleted && isLiveUnderOld(note.folder)) {
              val movedFolder = newPath + note.folder.removePrefix(old)
              upsertNote(c, note.copy(folder = movedFolder, dirty = true, updatedAt = now))
            }
          }
          for (row in folderRows) {
            if (isLiveUnderOld(row.path)) {
              val movedPath = newPath + row.path.removePrefix(old)
              deleteFolderRow(c, row.path)
              if (row.path == old) {
                // Keep the first unsynced origin if the folder is moved again before syncing,
                // so Drive receives one move from the path it really has.
                upsertFolderRow(c, LocalFolder(movedPath, synced = false, deleted = false, movedFrom = row.movedFrom ?: old))
              } else {
                upsertFolderRow(c, row.copy(path = movedPath))
              }
            }
          }
          if (oldRow == null) {
            // Folder existed only implicitly (e.g. notes in it): ask Drive to move it; if there
            // is nothing in Drive, SyncEngine falls back to creating the new folder.
            upsertFolderRow(c, LocalFolder(newPath, synced = false, deleted = false, movedFrom = old))
          }
          c.commit()
          true
        } catch (e: Exception) {
          c.rollback()
          throw e
        } finally {
          c.autoCommit = true
        }
      }
    }
  }

  fun createFolder(path: String) {
    val normalized = normalizeFolder(path)
    if (normalized.isEmpty()) return
    synchronized(monitor) {
      withConnection { c -> ensureFolderChain(c, normalized) }
    }
  }

  /** Deletes a folder with everything inside: notes and subfolders are tombstoned for the next sync. */
  fun deleteFolderWithContents(path: String, now: Long = System.currentTimeMillis()) {
    val target = normalizeFolder(path)
    if (target.isEmpty()) return
    val prefix = "$target/"
    synchronized(monitor) {
      withConnection { c ->
        val existing =
          c.prepareStatement("SELECT synced FROM folders WHERE path = ?").use { ps ->
            ps.setString(1, target)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) != 0 else null }
          }
        c.prepareStatement("INSERT OR REPLACE INTO folders (path, synced, deleted) VALUES (?, ?, 1)").use { ps ->
          ps.setString(1, target)
          ps.setInt(2, if (existing == null || existing) 1 else 0)
          ps.executeUpdate()
        }
        c.prepareStatement("UPDATE folders SET deleted = 1 WHERE path LIKE ? AND deleted = 0").use { ps ->
          ps.setString(1, "$prefix%")
          ps.executeUpdate()
        }
        for (note in readAll()) {
          if (!note.deleted && (note.folder == target || note.folder.startsWith(prefix))) {
            upsertNote(c, note.copy(deleted = true, dirty = true, updatedAt = now))
          }
        }
      }
    }
  }

  private fun findRow(c: Connection, id: String): LocalNote? =
    c.prepareStatement("SELECT * FROM notes WHERE id = ?").use { ps ->
      ps.setString(1, id)
      ps.executeQuery().use { rs -> if (rs.next()) rs.toNote() else null }
    }

  private fun upsertNote(c: Connection, note: LocalNote) {
    c.prepareStatement(
      "INSERT OR REPLACE INTO notes (id, title, body, created_at, updated_at, deleted, dirty, drive_file_id, remote_modified_at, synced_hash, remote_text_hash, folder, tags, status) " +
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
    ).use { ps ->
      ps.setString(1, note.id)
      ps.setString(2, note.title)
      ps.setString(3, note.body)
      ps.setLong(4, note.createdAt)
      ps.setLong(5, note.updatedAt)
      ps.setInt(6, if (note.deleted) 1 else 0)
      ps.setInt(7, if (note.dirty) 1 else 0)
      ps.setString(8, note.driveFileId)
      val remoteModified = note.remoteModifiedAt
      if (remoteModified == null) ps.setNull(9, java.sql.Types.INTEGER) else ps.setLong(9, remoteModified)
      ps.setString(10, note.syncedHash)
      ps.setString(11, note.remoteTextHash)
      ps.setString(12, note.folder)
      ps.setString(13, note.tags.joinToString(","))
      ps.setString(14, note.status)
      ps.executeUpdate()
    }
  }

  private fun ResultSet.toNote(): LocalNote {
    // remote_modified_at is epoch millis (a 64-bit value): must be read as Long, never as Int.
    val remoteModified = getLong("remote_modified_at").let { if (wasNull()) null else it }
    return LocalNote(
      id = getString("id"),
      title = getString("title"),
      body = getString("body"),
      createdAt = getLong("created_at"),
      updatedAt = getLong("updated_at"),
      deleted = getInt("deleted") != 0,
      dirty = getInt("dirty") != 0,
      driveFileId = getString("drive_file_id"),
      remoteModifiedAt = remoteModified,
      syncedHash = getString("synced_hash"),
      remoteTextHash = getString("remote_text_hash"),
      folder = getString("folder") ?: "",
      tags = (getString("tags") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() },
      status = getString("status") ?: "",
    )
  }

  companion object {
    fun normalizeFolder(path: String): String = path.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")

    fun dataDir(): Path {
      val os = System.getProperty("os.name").lowercase()
      val base =
        when {
          os.contains("win") -> System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: Paths.get(System.getProperty("user.home"), "AppData", "Roaming")
          os.contains("mac") -> Paths.get(System.getProperty("user.home"), "Library", "Application Support")
          else -> System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: Paths.get(System.getProperty("user.home"), ".config")
        }
      return base.resolve("pageport-devel")
    }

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
