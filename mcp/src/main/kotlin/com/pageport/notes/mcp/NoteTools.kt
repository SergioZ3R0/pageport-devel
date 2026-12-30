package com.pageport.notes.mcp

import com.pageport.notes.core.NoteDocument
import com.pageport.notes.core.NoteFormat
import com.pageport.notes.core.RemoteNote
import com.pageport.notes.core.RemoteNoteStore
import com.pageport.notes.core.TaskStatus
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class NoteToolException(message: String) : Exception(message)

/** A note read from Drive: remote metadata + parsed front matter + raw Markdown. */
data class LoadedNote(val remote: RemoteNote, val doc: NoteDocument, val raw: String)

/**
 * The MCP tools implementation. Every call creates a fresh [RemoteNoteStore] (via
 * [remoteFactory]) so the Drive folder tree is never stale between calls while the server runs.
 * Notes are written as normal Pageport Markdown files with front matter and `appProperties.noteId`;
 * the desktop and Android apps adopt them on their next sync.
 */
class NoteTools(
  private val remoteFactory: () -> RemoteNoteStore,
  private val clock: () -> Long = System::currentTimeMillis,
  private val newId: () -> String = { UUID.randomUUID().toString() },
) {
  suspend fun listNotes(folder: String? = null, status: String? = null, tag: String? = null): String {
    val remote = remoteFactory()
    val folderFilter = normalizeFolder(folder)
    val statusFilter = if (status.isNullOrBlank()) null else normalizeStatus(status)
    val tagFilter = normalizeTag(tag)
    val notes =
      loadNotes(remote)
        .filter { note ->
          (folderFilter.isEmpty() || folderMatches(note.remote.folder, folderFilter)) &&
            (statusFilter == null || note.doc.status == statusFilter) &&
            (tagFilter == null || note.doc.tags.any { it == tagFilter })
        }
        .sortedWith(compareBy({ it.remote.folder }, { it.doc.title.lowercase() }))
    return buildJsonObject {
      put("count", notes.size)
      put("notes", buildJsonArray { notes.forEach { add(noteJson(it, includeBody = false)) } })
    }.toString()
  }

  suspend fun searchNotes(
    query: String = "",
    folder: String? = null,
    status: String? = null,
    tag: String? = null,
    limit: Int = 50,
  ): String {
    val q = query.trim()
    val remote = remoteFactory()
    val folderFilter = normalizeFolder(folder)
    val statusFilter = if (status.isNullOrBlank()) null else normalizeStatus(status)
    val tagFilter = normalizeTag(tag)
    val max = limit.coerceIn(1, 200)
    val matches =
      loadNotes(remote)
        .filter { note ->
          val matchesText =
            q.isEmpty() ||
              note.doc.title.contains(q, ignoreCase = true) ||
              note.doc.body.contains(q, ignoreCase = true) ||
              note.doc.tags.any { it.contains(q, ignoreCase = true) } ||
              note.doc.status.contains(q, ignoreCase = true)
          matchesText &&
            (folderFilter.isEmpty() || folderMatches(note.remote.folder, folderFilter)) &&
            (statusFilter == null || note.doc.status == statusFilter) &&
            (tagFilter == null || note.doc.tags.any { it == tagFilter })
        }
        .sortedByDescending { it.doc.updatedAt }
    return buildJsonObject {
      put("total", matches.size)
      put("count", minOf(matches.size, max))
      put(
        "notes",
        buildJsonArray {
          matches.take(max).forEach { note ->
            add(noteJson(note, includeBody = false, snippet = snippetFor(note.doc.body, q)))
          }
        },
      )
    }.toString()
  }

  suspend fun readNote(id: String): String {
    val noteId = id.trim()
    if (noteId.isEmpty()) throw NoteToolException("id is required")
    val note = loadNotes(remoteFactory()).firstOrNull { it.doc.id == noteId }
      ?: throw NoteToolException("Note not found: $noteId")
    return noteJson(note, includeBody = true).toString()
  }

  suspend fun createNote(
    title: String,
    body: String = "",
    folder: String = "",
    tags: List<String> = emptyList(),
    status: String = "",
  ): String {
    val cleanTitle = title.trim()
    if (cleanTitle.isEmpty()) throw NoteToolException("title is required")
    val normalizedStatus = normalizeStatus(status)
    val now = clock()
    val doc =
      NoteDocument(
        id = newId(),
        title = cleanTitle,
        body = body,
        createdAt = now,
        updatedAt = now,
        tags = NoteFormat.normalizeTags(tags),
        status = normalizedStatus,
      )
    val targetFolder = normalizeFolder(folder)
    val markdown = NoteFormat.encode(doc)
    val remote = remoteFactory()
    val created = remote.create(NoteFormat.fileName(doc), markdown, doc.id, targetFolder)
    val createdRemote = created.copy(noteId = doc.id, folder = targetFolder)
    return noteJson(LoadedNote(createdRemote, doc, markdown), includeBody = true).toString()
  }

  suspend fun updateNote(
    id: String,
    title: String? = null,
    body: String? = null,
    folder: String? = null,
    tags: List<String>? = null,
    status: String? = null,
  ): String {
    val noteId = id.trim()
    if (noteId.isEmpty()) throw NoteToolException("id is required")
    if (title != null && title.isBlank()) throw NoteToolException("title cannot be blank")
    val remote = remoteFactory()
    val existing = loadNotes(remote).firstOrNull { it.doc.id == noteId }
      ?: throw NoteToolException("Note not found: $noteId")
    val updated =
      existing.doc.copy(
        title = title?.trim() ?: existing.doc.title,
        body = body ?: existing.doc.body,
        tags = if (tags != null) NoteFormat.normalizeTags(tags) else existing.doc.tags,
        status = if (status != null) normalizeStatus(status) else existing.doc.status,
        updatedAt = clock(),
      )
    val targetFolder = if (folder != null) normalizeFolder(folder) else existing.remote.folder
    val markdown = NoteFormat.encode(updated)
    val pushed = remote.update(existing.remote.id, NoteFormat.fileName(updated), markdown, noteId, targetFolder)
    val pushedRemote = pushed.copy(noteId = noteId, folder = targetFolder)
    return noteJson(LoadedNote(pushedRemote, updated, markdown), includeBody = true).toString()
  }

  suspend fun listFolders(): String {
    val folders = remoteFactory().listFolders().sorted()
    return buildJsonObject {
      put("count", folders.size)
      put("folders", buildJsonArray { folders.forEach { add(it) } })
    }.toString()
  }

  private suspend fun loadNotes(remote: RemoteNoteStore): List<LoadedNote> =
    remote.listNotes().filter { it.noteId != null }.mapNotNull { remoteNote ->
      val raw = runCatching { remote.download(remoteNote.id) }.getOrNull() ?: return@mapNotNull null
      val doc =
        NoteFormat.decode(raw)
          ?: NoteDocument(
            id = remoteNote.noteId!!,
            title = remoteNote.name.removeSuffix(".md"),
            body = raw,
            createdAt = remoteNote.modifiedAt,
            updatedAt = remoteNote.modifiedAt,
          )
      LoadedNote(remoteNote, doc, raw)
    }

  private fun noteJson(note: LoadedNote, includeBody: Boolean, snippet: String? = null): JsonObject =
    buildJsonObject {
      put("id", note.doc.id)
      put("title", note.doc.title)
      put("folder", note.remote.folder)
      put("tags", buildJsonArray { note.doc.tags.forEach { add(it) } })
      put("status", note.doc.status)
      put("created", Instant.ofEpochMilli(note.doc.createdAt).toString())
      put("updated", Instant.ofEpochMilli(note.doc.updatedAt).toString())
      put("fileName", note.remote.name)
      if (includeBody) {
        put("body", note.doc.body)
      } else if (snippet != null) {
        put("snippet", snippet)
      }
    }

  private fun normalizeFolder(raw: String?): String =
    raw.orEmpty().replace('\\', '/').split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")

  private fun folderMatches(folder: String, filter: String): Boolean =
    folder == filter || folder.startsWith("$filter/")

  private fun normalizeTag(raw: String?): String? =
    raw?.trim()?.removePrefix("#")?.lowercase()?.takeIf { it.isNotEmpty() }

  private fun normalizeStatus(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val normalized = TaskStatus.normalize(raw)
    if (normalized.isEmpty()) {
      throw NoteToolException(
        "Invalid status '$raw'. Use one of: ${TaskStatus.ALL.joinToString(", ")} (or an empty string to clear it)."
      )
    }
    return normalized
  }

  private fun snippetFor(body: String, query: String): String {
    if (query.isEmpty()) return body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120).orEmpty()
    val line = body.lineSequence().firstOrNull { it.contains(query, ignoreCase = true) } ?: return ""
    val index = line.indexOf(query, ignoreCase = true).coerceAtLeast(0)
    val start = (index - 40).coerceAtLeast(0)
    val end = (index + query.length + 80).coerceAtMost(line.length)
    return (if (start > 0) "…" else "") + line.substring(start, end).trim() + (if (end < line.length) "…" else "")
  }
}
