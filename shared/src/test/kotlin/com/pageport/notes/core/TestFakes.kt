package com.pageport.notes.core

class FakeLocalStore : NoteLocalStore {
  val notes = linkedMapOf<String, LocalNote>()
  val folders = linkedMapOf<String, LocalFolder>()

  override suspend fun getAll(): List<LocalNote> = notes.values.map { it.copy() }

  override suspend fun upsert(note: LocalNote) {
    notes[note.id] = note.copy()
  }

  override suspend fun deleteHard(id: String) {
    notes.remove(id)
  }

  override suspend fun getFolders(): List<LocalFolder> = folders.values.map { it.copy() }

  override suspend fun upsertFolder(folder: LocalFolder) {
    folders[folder.path] = folder.copy()
  }

  override suspend fun deleteFolder(path: String) {
    folders.remove(path)
  }

  fun put(note: LocalNote) {
    notes[note.id] = note.copy()
  }
}

class FakeRemoteStore(private val startTime: Long = 1_000_000L) : RemoteNoteStore {
  val files = linkedMapOf<String, Pair<RemoteNote, String>>()
  val folders = linkedSetOf<String>()
  var ensureFolderCalls = 0
    private set
  var lastModified: Long = startTime
    private set
  private var seq = 0

  private fun nextTime(): Long {
    lastModified += 1_000
    return lastModified
  }

  private fun addFolderChain(folder: String) {
    var acc = ""
    for (segment in folder.split('/')) {
      if (segment.isEmpty()) continue
      acc = if (acc.isEmpty()) segment else "$acc/$segment"
      folders.add(acc)
    }
  }

  override suspend fun listFolders(): List<String> = folders.sorted()

  override suspend fun ensureFolder(folder: String) {
    ensureFolderCalls++
    addFolderChain(folder)
  }

  val trashedFolders = ArrayList<String>()
  val movedFolders = ArrayList<Pair<String, String>>()

  override suspend fun trashFolder(folder: String) {
    trashedFolders += folder
    val prefix = "$folder/"
    folders.removeAll { it == folder || it.startsWith(prefix) }
    files.entries.removeAll { entry ->
      entry.value.first.folder == folder || entry.value.first.folder.startsWith(prefix)
    }
  }

  override suspend fun moveFolder(oldPath: String, newPath: String): Boolean {
    if (oldPath.isEmpty() || oldPath == newPath || oldPath !in folders || newPath in folders) return false
    movedFolders += oldPath to newPath
    val oldPrefix = "$oldPath/"
    val newPrefix = "$newPath/"
    val remap: (String) -> String? = { path ->
      when {
        path == oldPath -> newPath
        path.startsWith(oldPrefix) -> newPrefix + path.removePrefix(oldPrefix)
        else -> null
      }
    }
    val movedFolderPaths = folders.mapNotNull(remap)
    folders.removeAll { it == oldPath || it.startsWith(oldPrefix) }
    folders.addAll(movedFolderPaths)
    // Existing subfolders keep working; make sure the chain up to the new path exists.
    addFolderChain(newPath.substringBeforeLast('/', ""))
    for ((id, entry) in files.toList()) {
      val mapped = remap(entry.first.folder) ?: continue
      // Moving a parent folder does not modify the files inside in Drive.
      files[id] = entry.first.copy(folder = mapped) to entry.second
    }
    return true
  }

  override suspend fun listNotes(): List<RemoteNote> = files.values.map { it.first.copy() }

  override suspend fun download(fileId: String): String =
    files[fileId]?.second ?: throw SyncException("File not found: $fileId")

  override suspend fun create(name: String, markdown: String, noteId: String, folder: String): RemoteNote {
    addFolderChain(folder)
    val id = "file-${++seq}"
    val note = RemoteNote(id = id, name = name, modifiedAt = nextTime(), noteId = noteId, folder = folder)
    files[id] = note to markdown
    return note
  }

  override suspend fun update(fileId: String, name: String, markdown: String, noteId: String, folder: String): RemoteNote {
    addFolderChain(folder)
    val note = RemoteNote(id = fileId, name = name, modifiedAt = nextTime(), noteId = noteId, folder = folder)
    files[fileId] = note to markdown
    return note
  }

  override suspend fun trash(fileId: String) {
    files.remove(fileId)
  }

  fun contentForNote(noteId: String): String? = files.values.firstOrNull { it.first.noteId == noteId }?.second

  fun remoteNote(noteId: String): RemoteNote? = files.values.firstOrNull { it.first.noteId == noteId }?.first

  /** Simulates the user editing the note file from another device. */
  fun editRemotely(noteId: String, title: String, body: String, updatedAt: Long = nextTime()) {
    val entry = files.values.firstOrNull { it.first.noteId == noteId } ?: error("no remote note $noteId")
    val document = NoteFormat.decode(entry.second) ?: error("bad markdown for $noteId")
    val updated = document.copy(title = title, body = body, updatedAt = updatedAt)
    files[entry.first.id] = entry.first.copy(modifiedAt = updatedAt) to NoteFormat.encode(updated)
  }

  fun deleteRemotely(noteId: String) {
    val id = files.values.firstOrNull { it.first.noteId == noteId }?.first?.id ?: error("no remote note $noteId")
    files.remove(id)
  }

  /** Simulates the user moving the note file to another folder from another device. */
  fun moveRemotely(noteId: String, folder: String) {
    val entry = files.values.firstOrNull { it.first.noteId == noteId } ?: error("no remote note $noteId")
    files[entry.first.id] = entry.first.copy(folder = folder, modifiedAt = nextTime()) to entry.second
  }
}

fun doc(
  id: String,
  title: String,
  body: String,
  createdAt: Long = 1_700_000_000_000L,
  updatedAt: Long = createdAt,
): NoteDocument = NoteDocument(id = id, title = title, body = body, createdAt = createdAt, updatedAt = updatedAt)

fun localDraft(
  id: String,
  title: String = "Título",
  body: String = "Cuerpo",
  now: Long = 1_700_000_000_000L,
  folder: String = "",
): LocalNote =
  LocalNote(id = id, title = title, body = body, createdAt = now, updatedAt = now, folder = folder)

/** A ready-to-use engine with deterministic clock and ids. */
class SyncFixture(startTime: Long = 1_000_000L, private val baseNow: Long = 1_800_000_000_000L) {
  val local = FakeLocalStore()
  val remote = FakeRemoteStore(startTime)
  private var idCounter = 0
  private var now = baseNow

  val engine =
    SyncEngine(
      local = local,
      remote = remote,
      clock = {
        now += 1_000
        now
      },
      newId = { "conflict-${++idCounter}" },
    )

  fun nextNow(): Long {
    now += 1_000
    return now
  }
}
