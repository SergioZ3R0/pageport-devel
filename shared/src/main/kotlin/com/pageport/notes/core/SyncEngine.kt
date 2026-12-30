package com.pageport.notes.core

import java.util.UUID

/**
 * Bidirectional, offline-first synchronization between the local store and a folder of
 * Markdown files in Google Drive (one file per note).
 *
 * Rules:
 *  - Remote is the shared source of truth; local changes are pushed only when the remote
 *    file has not changed since the last sync. Two independent checks are made before pushing:
 *    Drive's `modifiedTime` must equal the one observed at the last sync, AND the raw remote
 *    Markdown downloaded just before pushing must match the hash of what was last synced.
 *    If Drive has different content, nothing is overwritten.
 *  - A `dirty` flag only counts as a local change if the content actually differs from the
 *    last synced base (`LocalNote.syncedHash`). Spurious dirty flags never create conflicts.
 *  - If both sides really changed, nothing is overwritten: the remote content is adopted
 *    locally and the local edits are kept in a new note titled "... (conflicto ...)" that is
 *    uploaded as a new file.
 *  - Local deletions are tombstones. If the note was edited remotely after our last sync, the
 *    remote version wins and the note is restored (a delete never destroys newer remote edits).
 *  - Files missing remotely that were previously synced are deleted locally (and vice versa).
 *
 * The engine never touches Android or network APIs directly; [RemoteNoteStore] and
 * [NoteLocalStore] do. That makes it fully unit-testable with in-memory fakes.
 */
class SyncEngine(
  private val local: NoteLocalStore,
  private val remote: RemoteNoteStore,
  private val clock: () -> Long = System::currentTimeMillis,
  private val newId: () -> String = { UUID.randomUUID().toString() },
  private val logger: (String) -> Unit = {},
) {
  private data class Fetched(val raw: String, val doc: NoteDocument)

  suspend fun sync(): SyncSummary {
    var uploaded = 0
    var downloaded = 0
    var deletedRemotely = 0
    var deletedLocally = 0
    var conflicts = 0

    fun log(message: String) = logger(message)
    fun id8(value: String?): String = value?.take(8) ?: "-"

    val byId = local.getAll().associateByTo(mutableMapOf()) { it.id }
    var remotes = remote.listNotes()
      .filter { it.noteId != null }
      .associateByTo(mutableMapOf()) { it.noteId!! }

    log("start: local=${byId.size} remoteNotes=${remotes.size}")

    // 0-pre. Pending folder moves: ask Drive to move/rename the existing folder (children
    // included) so its Drive id is kept and no empty folder is left behind. If the folder does
    // not exist in Drive yet, fall through to the normal creation step below.
    val pendingMoves = local.getFolders().filter { !it.deleted && it.movedFrom != null }
    for (folder in pendingMoves) {
      val from = folder.movedFrom
      if (from.isNullOrEmpty() || from == folder.path) {
        local.upsertFolder(folder.copy(synced = true, movedFrom = null))
        continue
      }
      if (remote.moveFolder(from, folder.path)) {
        local.upsertFolder(folder.copy(synced = true, movedFrom = null))
        log("folder:$from moved in Drive -> ${folder.path}")
      } else {
        local.upsertFolder(folder.copy(synced = false, movedFrom = null))
        log("folder:$from not in Drive -> will create ${folder.path}")
      }
    }

    // 0. Folders: push deletions/new folders and pull folders discovered in Drive.
    var remoteFolders = remote.listFolders().toMutableSet()
    if (pendingMoves.isNotEmpty()) {
      // Folder moves change the paths (and possibly modifiedTime) reported by Drive: refresh
      // the snapshots so notes inside a moved folder are matched against their new paths.
      remotes = remote.listNotes().filter { it.noteId != null }.associateByTo(mutableMapOf()) { it.noteId!! }
    }
    val trashedRoots = ArrayList<String>()
    // 0a. Local folder tombstones: trashing the top-most folder in Drive also removes its children.
    for (folder in local.getFolders().filter { it.deleted }.sortedBy { it.path.length }) {
      val covered = trashedRoots.any { folder.path == it || folder.path.startsWith("$it/") }
      if (!covered && folder.synced) {
        remote.trashFolder(folder.path)
        trashedRoots.add(folder.path)
        log("folder:${folder.path} trashed in Drive")
      }
      local.deleteFolder(folder.path)
    }
    if (trashedRoots.isNotEmpty()) {
      remoteFolders = remoteFolders.filterTo(mutableSetOf()) { path -> trashedRoots.none { root -> path == root || path.startsWith("$root/") } }
      remotes.entries.removeAll { entry -> trashedRoots.any { root -> entry.value.folder == root || entry.value.folder.startsWith("$root/") } }
    }
    // 0b. Remaining local folders: create missing ones in Drive and drop rows that disappeared remotely.
    for (folder in local.getFolders().filter { !it.deleted }) {
      if (folder.path in remoteFolders) {
        if (!folder.synced) {
          local.upsertFolder(folder.copy(synced = true))
          log("folder:${folder.path} already exists in Drive")
        }
      } else if (!folder.synced) {
        remote.ensureFolder(folder.path)
        local.upsertFolder(folder.copy(synced = true))
        // ensureFolder also creates any missing parent folders: remember them so step 0c adds
        // their local rows (covers moved folders whose child row is the only local one).
        var acc = ""
        for (segment in folder.path.split('/')) {
          if (segment.isEmpty()) continue
          acc = if (acc.isEmpty()) segment else "$acc/$segment"
          remoteFolders.add(acc)
        }
        log("folder:${folder.path} created in Drive")
      } else {
        // Deleted in Drive (directly or because a parent folder was trashed): mirror the deletion.
        local.deleteFolder(folder.path)
        log("folder:${folder.path} no longer in Drive -> removed locally")
      }
    }
    // 0c. Folders discovered in Drive -> add locally.
    val knownFolders = local.getFolders().mapTo(mutableSetOf()) { it.path }
    for (path in remoteFolders) {
      if (path.isNotEmpty() && path !in knownFolders) {
        local.upsertFolder(LocalFolder(path, synced = true))
        knownFolders.add(path)
        log("folder:$path discovered in Drive")
      }
    }

    fun remoteFor(note: LocalNote): RemoteNote? {
      remotes[note.id]?.let { return it }
      val fileId = note.driveFileId ?: return null
      return remotes.values.firstOrNull { it.id == fileId }
    }

    suspend fun fetch(remoteNote: RemoteNote): Fetched {
      val raw = remote.download(remoteNote.id)
      val doc =
        NoteFormat.decode(raw)
          ?: NoteDocument(
            id = remoteNote.noteId ?: remoteNote.id,
            title = remoteNote.name.removeSuffix(".md"),
            body = raw,
            createdAt = remoteNote.modifiedAt,
            updatedAt = remoteNote.modifiedAt,
          )
      return Fetched(raw, doc)
    }

    // True when the row is flagged dirty but its content is still exactly the synced base.
    fun LocalNote.isUnchangedFromBase(): Boolean = syncedHash != null && syncedHash == contentHash(title, body, folder, tags, status)

    suspend fun upload(note: LocalNote): LocalNote {
      val doc = note.toDocument()
      val markdown = NoteFormat.encode(doc)
      val created = remote.create(NoteFormat.fileName(doc), markdown, note.id, note.folder)
      return note.copy(
        dirty = false,
        deleted = false,
        driveFileId = created.id,
        remoteModifiedAt = created.modifiedAt,
        syncedHash = contentHash(note.title, note.body, note.folder, note.tags, note.status),
        remoteTextHash = textHash(markdown),
      )
    }

    // 1. Push local deletions (tombstones).
    for (note in byId.values.filter { it.deleted && it.dirty }) {
      val r = remoteFor(note)
      when {
        r == null -> {
          log("delete:${id8(note.id)} no remote file -> hard delete local")
          local.deleteHard(note.id)
          byId.remove(note.id)
          deletedLocally++
        }
        note.remoteModifiedAt == null || r.modifiedAt != note.remoteModifiedAt -> {
          // Edited in Drive after our last sync: keep the remote version.
          val fetched = fetch(r)
          log("delete:${id8(note.id)} remote changed (${note.remoteModifiedAt} -> ${r.modifiedAt}) -> restore remote version")
          val restored = note.copy(
            title = fetched.doc.title,
            body = fetched.doc.body,
            createdAt = fetched.doc.createdAt,
            updatedAt = fetched.doc.updatedAt,
            deleted = false,
            dirty = false,
            driveFileId = r.id,
            remoteModifiedAt = r.modifiedAt,
            syncedHash = contentHash(fetched.doc.title, fetched.doc.body, r.folder, fetched.doc.tags, fetched.doc.status),
            remoteTextHash = textHash(fetched.raw),
            folder = r.folder,
            tags = fetched.doc.tags,
            status = fetched.doc.status,
          )
          local.upsert(restored)
          byId[restored.id] = restored
          conflicts++
        }
        else -> {
          log("delete:${id8(note.id)} trash remote file ${id8(r.id)}")
          remote.trash(r.id)
          remotes.remove(note.id)
          local.deleteHard(note.id)
          byId.remove(note.id)
          deletedRemotely++
        }
      }
    }

    // 2. Live notes: pull remote changes and push real local edits.
    val snapshot = byId.values.filter { !it.deleted }.sortedBy { it.id }
    for (note in snapshot) {
      val r = remoteFor(note)
      val unchanged = note.isUnchangedFromBase()
      val localChanged = note.dirty && !unchanged
      val state =
        "note:${id8(note.id)} dirty=${note.dirty} hashOk=$unchanged deleted=${note.deleted} " +
          "localMod=${note.remoteModifiedAt} driveMod=${r?.modifiedAt} file=${id8(r?.id ?: note.driveFileId)}"
      if (localChanged) {
        if (r == null) {
          log("$state -> upload new file")
          val updated = upload(note)
          local.upsert(updated)
          byId[note.id] = updated
          remotes[note.id] = RemoteNote(updated.driveFileId!!, "", updated.remoteModifiedAt ?: 0L, note.id, note.folder)
          uploaded++
        } else {
          val metaUnchanged = note.remoteModifiedAt != null && r.modifiedAt == note.remoteModifiedAt
          var fetched: Fetched? = null
          // Defensive check: even if Drive's modifiedTime looks unchanged, verify the actual
          // remote content against the hash of what we synced last time before overwriting it.
          val contentMatchesBase =
            if (!metaUnchanged) {
              false
            } else if (note.remoteTextHash == null) {
              true
            } else {
              fetched = fetch(r)
              note.remoteTextHash == textHash(fetched.raw)
            }
          if (metaUnchanged && contentMatchesBase) {
            // Only the local side changed: push the update.
            val doc = note.toDocument()
            val markdown = NoteFormat.encode(doc)
            val pushed = remote.update(r.id, NoteFormat.fileName(doc), markdown, note.id, note.folder)
            log("$state -> push update (remote verified unchanged)")
            val updated = note.copy(
              dirty = false,
              deleted = false,
              driveFileId = pushed.id,
              remoteModifiedAt = pushed.modifiedAt,
              syncedHash = contentHash(note.title, note.body, note.folder, note.tags, note.status),
              remoteTextHash = textHash(markdown),
            )
            local.upsert(updated)
            byId[note.id] = updated
            remotes[note.id] = pushed.copy(noteId = note.id)
            uploaded++
          } else {
            // Remote really changed: keep both versions.
            val remoteFetch = fetched ?: fetch(r)
            log(
              "$state -> CONFLICT (metaUnchanged=$metaUnchanged, " +
                "remoteContentMatchesBase=${note.remoteTextHash != null && note.remoteTextHash == textHash(remoteFetch.raw)})"
            )
            val now = clock()
            val copy = LocalNote(
              id = newId(),
              title = conflictTitle(note.title, now),
              body = note.body,
              createdAt = now,
              updatedAt = now,
              deleted = false,
              dirty = true,
              driveFileId = null,
              remoteModifiedAt = null,
              syncedHash = null,
              remoteTextHash = null,
              folder = note.folder,
              tags = note.tags,
              status = note.status,
            )
            val adopted = note.copy(
              title = remoteFetch.doc.title,
              body = remoteFetch.doc.body,
              createdAt = remoteFetch.doc.createdAt,
              updatedAt = remoteFetch.doc.updatedAt,
              deleted = false,
              dirty = false,
              driveFileId = r.id,
              remoteModifiedAt = r.modifiedAt,
              syncedHash = contentHash(remoteFetch.doc.title, remoteFetch.doc.body, r.folder, remoteFetch.doc.tags, remoteFetch.doc.status),
              remoteTextHash = textHash(remoteFetch.raw),
              folder = r.folder,
              tags = remoteFetch.doc.tags,
              status = remoteFetch.doc.status,
            )
            local.upsert(copy)
            byId[copy.id] = copy
            local.upsert(adopted)
            byId[note.id] = adopted
            conflicts++
          }
        }
      } else {
        // Clean note, or a dirty flag without real content changes: only the remote may differ.
        when {
          r == null -> {
            if (note.driveFileId != null || note.remoteModifiedAt != null) {
              // Deleted in Drive (or from another device): mirror the deletion.
              log("$state -> no local file remotely anymore: delete local")
              local.deleteHard(note.id)
              byId.remove(note.id)
              deletedLocally++
            } else {
              log("$state -> new local note: upload")
              val updated = upload(note)
              local.upsert(updated)
              byId[note.id] = updated
              remotes[note.id] = RemoteNote(updated.driveFileId!!, "", updated.remoteModifiedAt ?: 0L, note.id, note.folder)
              uploaded++
            }
          }
          note.remoteModifiedAt == null || r.modifiedAt != note.remoteModifiedAt || note.folder != r.folder -> {
            // Remote changed (content and/or folder), local has nothing new: pull it.
            val f = fetch(r)
            log("$state -> pull (remoteFolder=${r.folder})")
            val pulled = note.copy(
              title = f.doc.title,
              body = f.doc.body,
              createdAt = f.doc.createdAt,
              updatedAt = f.doc.updatedAt,
              deleted = false,
              dirty = false,
              driveFileId = r.id,
              remoteModifiedAt = r.modifiedAt,
              syncedHash = contentHash(f.doc.title, f.doc.body, r.folder, f.doc.tags, f.doc.status),
              remoteTextHash = textHash(f.raw),
              folder = r.folder,
              tags = f.doc.tags,
              status = f.doc.status,
            )
            local.upsert(pulled)
            byId[note.id] = pulled
            downloaded++
          }
          else -> {
            if (note.dirty || note.syncedHash == null || note.remoteTextHash == null) {
              // Clear spurious dirty flags and backfill hashes for rows from older versions.
              val remoteTextHashValue = note.remoteTextHash ?: textHash(fetch(r).raw)
              val cleaned =
                note.copy(
                  dirty = false,
                  syncedHash = contentHash(note.title, note.body, note.folder, note.tags, note.status),
                  remoteTextHash = remoteTextHashValue,
                )
              log("$state -> no changes (cleared dirty/backfilled hashes)")
              local.upsert(cleaned)
              byId[note.id] = cleaned
            } else {
              log("$state -> no changes")
            }
          }
        }
      }
    }

    // 3. Upload notes created during this sync (conflict copies) or still pending for another reason.
    val pending = local.getAll().filter { it.dirty && !it.deleted && it.driveFileId == null && !remotes.containsKey(it.id) }
    for (note in pending.sortedBy { it.id }) {
      log("note:${id8(note.id)} pending upload (conflict copy or new)")
      val updated = upload(note)
      local.upsert(updated)
      byId[note.id] = updated
      remotes[note.id] = RemoteNote(updated.driveFileId!!, "", updated.remoteModifiedAt ?: 0L, note.id, note.folder)
      uploaded++
    }

    // 4. Remote-only notes: download and adopt them locally.
    val knownIds = local.getAll().mapTo(mutableSetOf()) { it.id }
    for (r in remotes.values.sortedBy { it.id }) {
      val noteId = r.noteId ?: continue
      if (noteId in knownIds) continue
      val f = fetch(r)
      log("note:${id8(noteId)} only in Drive -> download")
      val created = LocalNote(
        id = noteId,
        title = f.doc.title,
        body = f.doc.body,
        createdAt = f.doc.createdAt,
        updatedAt = f.doc.updatedAt,
        deleted = false,
        dirty = false,
        driveFileId = r.id,
        remoteModifiedAt = r.modifiedAt,
        syncedHash = contentHash(f.doc.title, f.doc.body, r.folder, f.doc.tags, f.doc.status),
        remoteTextHash = textHash(f.raw),
        folder = r.folder,
        tags = f.doc.tags,
        status = f.doc.status,
      )
      local.upsert(created)
      knownIds.add(noteId)
      downloaded++
    }

    val summary = SyncSummary(
      uploaded = uploaded,
      downloaded = downloaded,
      deletedRemotely = deletedRemotely,
      deletedLocally = deletedLocally,
      conflicts = conflicts,
    )
    log("done: $summary")
    return summary
  }
}

fun LocalNote.toDocument(): NoteDocument =
  NoteDocument(id = id, title = title, body = body, createdAt = createdAt, updatedAt = updatedAt, tags = tags, status = status)
