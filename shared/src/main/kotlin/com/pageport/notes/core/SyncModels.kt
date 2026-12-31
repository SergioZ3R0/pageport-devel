package com.pageport.notes.core

/**
 * A note row in the local database (Room/SQLite on Android). Pure Kotlin so the
 * synchronization engine stays testable and portable.
 *
 * @param deleted soft-deletion tombstone waiting to be pushed to Drive
 * @param dirty local changes not yet pushed to Drive
 * @param driveFileId Drive file id once the note exists remotely
 * @param remoteModifiedAt Drive `modifiedTime` observed at the last successful sync
 * @param syncedHash SHA-256 of `title + "\u0000" + body` at the last successful sync. Lets the
 *   engine detect that a `dirty` flag is spurious (content equals the synced base) and avoid
 *   creating a false conflict.
 * @param remoteTextHash SHA-256 of the raw Markdown file last read from or written to Drive.
 *   Before overwriting a remote file the engine downloads it and checks this hash, so it never
 *   pushes over content that changed in Drive even if `modifiedTime` were unreliable.
 */
data class LocalNote(
  val id: String,
  val title: String,
  val body: String,
  val createdAt: Long,
  val updatedAt: Long,
  val deleted: Boolean = false,
  val dirty: Boolean = true,
  val driveFileId: String? = null,
  val remoteModifiedAt: Long? = null,
  val syncedHash: String? = null,
  val remoteTextHash: String? = null,
  /** Folder path relative to the Pageport folder in Drive, e.g. "" (root) or "Work/2026". */
  val folder: String = "",
  /** Tags stored in the front matter (`tags: ["docs", "api"]`), normalized. */
  val tags: List<String> = emptyList(),
  /** Task board status (`todo`, `in-progress`, `on-hold`, `done`); "" for regular notes. */
  val status: String = "",
)

private fun sha256Hex(text: String): String {
  val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
  return digest.joinToString("") { byte ->
    val value = byte.toInt() and 0xff
    value.toString(16).padStart(2, '0')
  }
}

/** Fingerprint of the note content (title, folder, body, tags and task status) used to detect real local changes. */
fun contentHash(
  title: String,
  body: String,
  folder: String = "",
  tags: List<String> = emptyList(),
  status: String = "",
): String =
  sha256Hex(
    title + "\u0000" + folder + "\u0000" + body + "\u0000" + tags.joinToString(",") +
      if (status.isEmpty()) "" else "\u0000" + status
  )

/**
 * Normalizes Markdown before hashing: strips a UTF-8 BOM and converts CRLF/CR to LF, so editors
 * that save Windows line endings or add a BOM do not look like real content changes.
 */
fun normalizeMarkdown(markdown: String): String =
  markdown.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')

/** Fingerprint of the raw Markdown text of a Drive file, ignoring BOM and line ending style. */
fun textHash(markdown: String): String = sha256Hex(normalizeMarkdown(markdown))

/** Metadata of a note file living in the Drive `Pageport` folder. */
data class RemoteNote(
  val id: String,
  val name: String,
  val modifiedAt: Long,
  val noteId: String?,
  /** Folder path relative to Pageport, e.g. "" (root) or "Work/2026". */
  val folder: String = "",
)

data class SyncSummary(
  val uploaded: Int = 0,
  val downloaded: Int = 0,
  val deletedRemotely: Int = 0,
  val deletedLocally: Int = 0,
  val conflicts: Int = 0,
) {
  val hasChanges: Boolean get() = uploaded + downloaded + deletedRemotely + deletedLocally + conflicts > 0
}

/**
 * A folder known locally. [synced] becomes true once it has been confirmed to exist in Drive.
 * [deleted] marks a tombstone waiting to be trashed in Drive on the next sync.
 * [movedFrom] is set when the folder was moved/renamed locally: its path in Drive is still the
 * old one, so the next sync asks Drive to move the folder (keeping its Drive id and children)
 * instead of creating a new folder and leaving the old one behind.
 */
data class LocalFolder(
  val path: String,
  val synced: Boolean = false,
  val deleted: Boolean = false,
  val movedFrom: String? = null,
)

interface NoteLocalStore {
  suspend fun getAll(): List<LocalNote>
  suspend fun upsert(note: LocalNote)
  suspend fun deleteHard(id: String)
  suspend fun getFolders(): List<LocalFolder>
  suspend fun upsertFolder(folder: LocalFolder)
  suspend fun deleteFolder(path: String)
}

/** Minimal Drive surface needed by [SyncEngine]; implemented by the Drive REST client. */
interface RemoteNoteStore {
  suspend fun listNotes(): List<RemoteNote>
  suspend fun download(fileId: String): String
  suspend fun create(name: String, markdown: String, noteId: String, folder: String = ""): RemoteNote
  suspend fun update(fileId: String, name: String, markdown: String, noteId: String, folder: String = ""): RemoteNote
  suspend fun trash(fileId: String)

  /** All folder paths that currently exist under the Pageport root (excluding the root itself). */
  suspend fun listFolders(): List<String>

  /** Creates the folder (and any missing parents) under the Pageport root if needed. */
  suspend fun ensureFolder(folder: String)

  /** Moves the Drive folder for [folder] (and everything inside) to the trash. No-op if missing. */
  suspend fun trashFolder(folder: String)

  /**
   * Moves/renames the Drive folder at [oldPath] to [newPath] (reparenting and/or renaming it,
   * children included). Returns true when the folder existed and was moved; false when there is
   * nothing to move in Drive (the caller should then create [newPath] as a new folder).
   */
  suspend fun moveFolder(oldPath: String, newPath: String): Boolean
}

open class SyncException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The Google account has not granted (or has revoked) the drive.file permission. */
class AuthRequiredException(message: String = "Se necesita autorizar el acceso a Google Drive") : SyncException(message)
