package com.pageport.notes.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineTest {

  @Test
  fun `new local note is uploaded and becomes clean`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Lista de la compra", body = "Leche, huevos"))

    val summary = f.engine.sync()

    assertEquals(1, summary.uploaded)
    val stored = f.local.notes.getValue("a")
    assertFalse(stored.dirty)
    assertNotNull(stored.driveFileId)
    assertEquals(f.remote.lastModified, stored.remoteModifiedAt)
    val remoteDoc = NoteFormat.decode(f.remote.contentForNote("a")!!)!!
    assertEquals("Lista de la compra", remoteDoc.title)
    assertEquals("Leche, huevos", remoteDoc.body)
    assertEquals("lista-de-la-compra-a.md", f.remote.remoteNote("a")!!.name)
  }

  @Test
  fun `remote note is downloaded on a fresh device`() = runTest {
    val f = SyncFixture()
    val doc = doc("b", "Receta", "Arroz con leche", createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_111_000L)
    f.remote.files["file-x"] = RemoteNote("file-x", "receta-b.md", 1_700_000_111_000L, "b") to NoteFormat.encode(doc)

    val summary = f.engine.sync()

    assertEquals(1, summary.downloaded)
    val stored = f.local.notes.getValue("b")
    assertEquals("Receta", stored.title)
    assertEquals("Arroz con leche", stored.body)
    assertFalse(stored.dirty)
    assertEquals("file-x", stored.driveFileId)
    assertEquals(1, f.remote.files.size)
  }

  @Test
  fun `local edit of a synced note pushes an update`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "v1"))
    f.engine.sync()

    f.local.put(f.local.notes.getValue("a").copy(title = "Nota editada", body = "v2", updatedAt = f.nextNow(), dirty = true))
    val summary = f.engine.sync()

    assertEquals(1, summary.uploaded)
    val stored = f.local.notes.getValue("a")
    assertFalse(stored.dirty)
    assertEquals(f.remote.lastModified, stored.remoteModifiedAt)
    val remoteDoc = NoteFormat.decode(f.remote.contentForNote("a")!!)!!
    assertEquals("Nota editada", remoteDoc.title)
    assertEquals("v2", remoteDoc.body)
    assertEquals("file-1", stored.driveFileId)
  }

  @Test
  fun `remote edit is pulled into a clean local note`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "v1"))
    f.engine.sync()

    f.remote.editRemotely("a", title = "Desde el PC", body = "versión del PC")
    val summary = f.engine.sync()

    assertEquals(1, summary.downloaded)
    val stored = f.local.notes.getValue("a")
    assertEquals("Desde el PC", stored.title)
    assertEquals("versión del PC", stored.body)
    assertFalse(stored.dirty)
    assertEquals(f.remote.remoteNote("a")!!.modifiedAt, stored.remoteModifiedAt)
  }

  @Test
  fun `local delete trashes the remote file and removes the local row`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Temporal"))
    f.engine.sync()

    f.local.put(f.local.notes.getValue("a").copy(deleted = true, dirty = true, updatedAt = f.nextNow()))
    val summary = f.engine.sync()

    assertEquals(1, summary.deletedRemotely)
    assertNull(f.local.notes["a"])
    assertEquals(0, f.remote.files.size)
  }

  @Test
  fun `remote delete removes a clean local note`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota"))
    f.engine.sync()

    f.remote.deleteRemotely("a")
    val summary = f.engine.sync()

    assertEquals(1, summary.deletedLocally)
    assertTrue(f.local.notes.isEmpty())
  }

  @Test
  fun `conflict keeps both versions without overwriting the remote`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()
    val baseRemoteTime = f.local.notes.getValue("a").remoteModifiedAt

    // Both sides edit before the next sync.
    f.remote.editRemotely("a", title = "Nota (PC)", body = "cambio del PC")
    f.local.put(
      f.local.notes.getValue("a").copy(title = "Nota (móvil)", body = "cambio del móvil", updatedAt = f.nextNow(), dirty = true)
    )

    val summary = f.engine.sync()

    assertEquals(1, summary.conflicts)
    assertEquals(2, f.remote.files.size)
    // Original remote file was not overwritten with local content.
    assertEquals("cambio del PC", NoteFormat.decode(f.remote.contentForNote("a")!!)!!.body)
    // Local original adopts the remote version.
    val adopted = f.local.notes.getValue("a")
    assertEquals("Nota (PC)", adopted.title)
    assertEquals("cambio del PC", adopted.body)
    assertFalse(adopted.dirty)
    // Local edits were preserved as conflict copy and uploaded.
    val copy = f.local.notes.getValue("conflict-1")
    assertEquals("cambio del móvil", copy.body)
    assertTrue(copy.title.contains("conflicto"))
    assertFalse(copy.dirty)
    assertNotNull(copy.driveFileId)
    assertEquals("cambio del móvil", NoteFormat.decode(f.remote.contentForNote("conflict-1")!!)!!.body)
    assertTrue(baseRemoteTime!! < f.remote.remoteNote("a")!!.modifiedAt)

    // Nothing else happens on the next sync.
    val second = f.engine.sync()
    assertEquals(SyncSummary(), second)
    assertEquals(2, f.remote.files.size)
  }

  @Test
  fun `local delete does not destroy a newer remote edit`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()

    f.remote.editRemotely("a", title = "Nota", body = "editado en el PC")
    f.local.put(f.local.notes.getValue("a").copy(deleted = true, dirty = true, updatedAt = f.nextNow()))

    val summary = f.engine.sync()

    assertEquals(1, summary.conflicts)
    assertEquals(0, summary.deletedRemotely)
    val restored = f.local.notes.getValue("a")
    assertFalse(restored.deleted)
    assertFalse(restored.dirty)
    assertEquals("editado en el PC", restored.body)
    assertEquals(1, f.remote.files.size)
  }

  @Test
  fun `second sync is a no-op`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a"))
    f.local.put(localDraft("b", title = "Otra"))
    f.engine.sync()

    val summary = f.engine.sync()

    assertEquals(SyncSummary(), summary)
    assertEquals(2, f.remote.files.size)
  }

  @Test
  fun `never overwrites a remote edit even when modifiedTime looks unchanged`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()
    val base = f.local.notes.getValue("a")
    assertEquals(textHash(f.remote.contentForNote("a")!!), base.remoteTextHash)

    // Remote content changes, but Drive keeps reporting the same modifiedTime as before.
    f.remote.editRemotely("a", title = "Nota", body = "cambio en Drive", updatedAt = base.remoteModifiedAt!!)
    assertEquals(base.remoteModifiedAt, f.remote.remoteNote("a")!!.modifiedAt)
    // Local also changed (real edit).
    f.local.put(base.copy(body = "cambio local", updatedAt = f.nextNow(), dirty = true))

    val summary = f.engine.sync()

    // The content hash check catches the remote change: no push, conflict resolution keeps both.
    assertEquals(1, summary.conflicts)
    assertEquals(1, summary.uploaded)
    assertEquals(2, f.remote.files.size)
    // The original Drive file still contains the Drive-edited text, not the local one.
    assertEquals("cambio en Drive", NoteFormat.decode(f.remote.contentForNote("a")!!)!!.body)
    val adopted = f.local.notes.getValue("a")
    assertEquals("cambio en Drive", adopted.body)
    assertFalse(adopted.dirty)
    // The local text survives as a conflict copy.
    val copy = f.local.notes.getValue("conflict-1")
    assertEquals("cambio local", copy.body)
    assertTrue(copy.title.contains("conflicto"))
    assertEquals("cambio local", NoteFormat.decode(f.remote.contentForNote("conflict-1")!!)!!.body)
  }

  @Test
  fun `note inside a folder is uploaded with its folder path`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Budget", body = "Q1", folder = "Work/2026"))

    val summary = f.engine.sync()

    assertEquals(1, summary.uploaded)
    assertEquals("Work/2026", f.remote.remoteNote("a")!!.folder)
    val stored = f.local.notes.getValue("a")
    assertFalse(stored.dirty)
    assertEquals("Work/2026", stored.folder)
    assertEquals(contentHash("Budget", "Q1", "Work/2026"), stored.syncedHash)
    assertEquals(SyncSummary(), f.engine.sync())
  }

  @Test
  fun `moving a note to another folder pushes the move`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()

    val moved = f.local.notes.getValue("a").copy(folder = "Archive", updatedAt = f.nextNow(), dirty = true)
    f.local.put(moved)
    val summary = f.engine.sync()

    assertEquals(1, summary.uploaded)
    assertEquals(0, summary.conflicts)
    assertEquals("Archive", f.remote.remoteNote("a")!!.folder)
    assertEquals("base", NoteFormat.decode(f.remote.contentForNote("a")!!)!!.body)
    val stored = f.local.notes.getValue("a")
    assertEquals("Archive", stored.folder)
    assertFalse(stored.dirty)
    assertEquals(contentHash("Nota", "base", "Archive"), stored.syncedHash)
  }

  @Test
  fun `remote folder move is pulled into a clean note`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base", folder = "Inbox"))
    f.engine.sync()

    f.remote.moveRemotely("a", "Recipes")
    val summary = f.engine.sync()

    assertEquals(0, summary.conflicts)
    assertEquals(1, summary.downloaded)
    assertEquals("Recipes", f.local.notes.getValue("a").folder)
    assertFalse(f.local.notes.getValue("a").dirty)
    assertEquals(SyncSummary(), f.engine.sync())
  }

  @Test
  fun `remote note inside a nested folder is downloaded with its folder`() = runTest {
    val f = SyncFixture()
    val doc = doc("b", "Recipe", "Cheesecake")
    f.remote.files["file-x"] = RemoteNote("file-x", "recipe-b.md", 1_700_000_111_000L, "b", "Kitchen/Desserts") to NoteFormat.encode(doc)

    val summary = f.engine.sync()

    assertEquals(1, summary.downloaded)
    assertEquals("Kitchen/Desserts", f.local.notes.getValue("b").folder)
  }

  @Test
  fun `conflict copy stays in the local folder while the original adopts the remote folder`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base", folder = "Inbox"))
    f.engine.sync()

    f.remote.moveRemotely("a", "Archive")
    val local = f.local.notes.getValue("a").copy(body = "local edit", folder = "Projects", updatedAt = f.nextNow(), dirty = true)
    f.local.put(local)

    val summary = f.engine.sync()

    assertEquals(1, summary.conflicts)
    assertEquals("Archive", f.remote.remoteNote("a")!!.folder)
    assertEquals("Projects", f.remote.remoteNote("conflict-1")!!.folder)
    assertEquals("Archive", f.local.notes.getValue("a").folder)
    assertEquals("Projects", f.local.notes.getValue("conflict-1").folder)
    assertEquals(SyncSummary(), f.engine.sync())
  }

  @Test
  fun `locally created folder is created in Drive and marked synced`() = runTest {
    val f = SyncFixture()
    f.local.folders["Work"] = LocalFolder("Work", synced = false)
    f.local.folders["Work/2026"] = LocalFolder("Work/2026", synced = false)

    f.engine.sync()

    assertTrue("Work" in f.remote.folders)
    assertTrue("Work/2026" in f.remote.folders)
    assertEquals(2, f.remote.ensureFolderCalls)
    assertTrue(f.local.folders.getValue("Work").synced)
    assertTrue(f.local.folders.getValue("Work/2026").synced)

    // Next sync does nothing else.
    f.engine.sync()
    assertEquals(2, f.remote.ensureFolderCalls)
  }

  @Test
  fun `folder that already exists in Drive is not created again`() = runTest {
    val f = SyncFixture()
    f.remote.folders += "Work"
    f.local.folders["Work"] = LocalFolder("Work", synced = false)

    f.engine.sync()

    assertEquals(0, f.remote.ensureFolderCalls)
    assertTrue(f.local.folders.getValue("Work").synced)
  }

  @Test
  fun `folders discovered in Drive are added locally`() = runTest {
    val f = SyncFixture()
    f.remote.folders += listOf("Recipes", "Recipes/Desserts")

    f.engine.sync()

    assertEquals(setOf("Recipes", "Recipes/Desserts"), f.local.folders.keys)
    assertTrue(f.local.folders.values.all { it.synced })
  }

  @Test
  fun `folders implied by uploaded notes are discovered on the next sync`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Budget", body = "Q1", folder = "Work/2026"))

    f.engine.sync()
    assertTrue("Work" in f.remote.folders)
    assertTrue("Work/2026" in f.remote.folders)

    f.engine.sync()
    assertTrue(f.local.folders.containsKey("Work"))
    assertTrue(f.local.folders.containsKey("Work/2026"))
  }

  @Test
  fun `deleting a local folder trashes the Drive folder and removes notes inside`() = runTest {
    val f = SyncFixture()
    f.local.folders["Work"] = LocalFolder("Work", synced = false)
    f.local.put(localDraft("a", title = "Budget", body = "Q1", folder = "Work"))
    f.engine.sync()
    assertTrue("Work" in f.remote.folders)
    assertEquals(1, f.remote.files.size)

    // Repository tombstones the folder and the notes inside it.
    f.local.put(f.local.notes.getValue("a").copy(deleted = true, dirty = true, updatedAt = f.nextNow()))
    f.local.folders["Work"] = f.local.folders.getValue("Work").copy(deleted = true)
    val summary = f.engine.sync()

    assertEquals(listOf("Work"), f.remote.trashedFolders)
    assertTrue(f.remote.folders.isEmpty())
    assertTrue(f.remote.files.isEmpty())
    assertTrue(f.local.folders.isEmpty())
    assertTrue(f.local.notes.isEmpty())
    assertEquals(0, summary.uploaded)
    assertEquals(SyncSummary(), f.engine.sync())
  }

  @Test
  fun `deleting a parent folder trashes it once and drops descendants`() = runTest {
    val f = SyncFixture()
    f.local.folders["Work"] = LocalFolder("Work", synced = false)
    f.local.folders["Work/2026"] = LocalFolder("Work/2026", synced = false)
    f.engine.sync()
    assertEquals(2, f.remote.ensureFolderCalls)

    f.local.folders["Work"] = f.local.folders.getValue("Work").copy(deleted = true)
    f.local.folders["Work/2026"] = f.local.folders.getValue("Work/2026").copy(deleted = true)
    f.engine.sync()

    assertEquals(listOf("Work"), f.remote.trashedFolders)
    assertTrue(f.local.folders.isEmpty())
    assertTrue(f.remote.folders.isEmpty())
  }

  @Test
  fun `folder deleted in Drive is removed locally and its empty subfolder too`() = runTest {
    val f = SyncFixture()
    f.remote.folders += listOf("Recipes", "Recipes/Desserts")
    f.engine.sync()
    assertEquals(setOf("Recipes", "Recipes/Desserts"), f.local.folders.keys)

    f.remote.folders.removeAll { it == "Recipes" || it.startsWith("Recipes/") }
    f.engine.sync()

    assertTrue(f.local.folders.isEmpty())
  }

  @Test
  fun `moving a folder moves it in Drive and keeps folder and file ids`() = runTest {
    val f = SyncFixture()
    f.local.folders["Work"] = LocalFolder("Work", synced = false)
    f.local.folders["Work/Docs"] = LocalFolder("Work/Docs", synced = false)
    f.local.folders["Work/Docs/Sub"] = LocalFolder("Work/Docs/Sub", synced = false)
    f.local.put(localDraft("a", title = "Guide", body = "body", folder = "Work/Docs"))
    f.local.put(localDraft("b", title = "Deep", body = "body", folder = "Work/Docs/Sub"))
    f.engine.sync()
    val fileA = f.remote.remoteNote("a")!!.id
    val fileB = f.remote.remoteNote("b")!!.id
    assertEquals(0, f.remote.movedFolders.size)

    // What DesktopStore.moveFolder("Work/Docs", "Archive") writes locally: notes and folder
    // rows are re-pathed, the moved root folder remembers where Drive still has it.
    for (id in listOf("a", "b")) {
      val note = f.local.notes.getValue(id)
      val newFolder = "Archive" + note.folder.removePrefix("Work/Docs")
      f.local.put(note.copy(folder = newFolder, dirty = true))
    }
    f.local.folders.remove("Work/Docs")
    f.local.folders["Archive"] = LocalFolder("Archive", synced = false, movedFrom = "Work/Docs")
    f.local.folders.remove("Work/Docs/Sub")
    f.local.folders["Archive/Sub"] = LocalFolder("Archive/Sub", synced = true)

    val summary = f.engine.sync()

    assertEquals(listOf("Work/Docs" to "Archive"), f.remote.movedFolders)
    assertEquals(setOf("Work", "Archive", "Archive/Sub"), f.remote.folders)
    assertEquals("Archive", f.remote.remoteNote("a")!!.folder)
    assertEquals("Archive/Sub", f.remote.remoteNote("b")!!.folder)
    // Same Drive files (ids preserved), not deleted and re-uploaded.
    assertEquals(fileA, f.remote.remoteNote("a")!!.id)
    assertEquals(fileB, f.remote.remoteNote("b")!!.id)
    assertEquals(2, summary.uploaded)
    assertEquals(0, summary.conflicts)
    assertEquals("Archive", f.local.notes.getValue("a").folder)
    assertEquals("Archive/Sub", f.local.notes.getValue("b").folder)
    assertTrue(f.local.folders.getValue("Archive").synced)
    assertEquals(null, f.local.folders.getValue("Archive").movedFrom)
    assertTrue(f.local.folders.getValue("Archive/Sub").synced)
    assertFalse(f.local.notes.getValue("a").dirty)

    // Next sync is a no-op: nothing is moved again.
    assertEquals(SyncSummary(), f.engine.sync())
    assertEquals(1, f.remote.movedFolders.size)
  }

  @Test
  fun `moving a folder that was never in Drive creates the new folder and uploads the notes there`() = runTest {
    val f = SyncFixture()
    f.local.folders["Archive/Old"] = LocalFolder("Archive/Old", synced = false, movedFrom = "Drafts")
    f.local.put(localDraft("a", title = "Draft", body = "text", folder = "Archive/Old"))

    val summary = f.engine.sync()

    assertTrue(f.remote.movedFolders.isEmpty())
    assertEquals(setOf("Archive", "Archive/Old"), f.remote.folders)
    assertEquals("Archive/Old", f.remote.remoteNote("a")!!.folder)
    assertEquals(1, summary.uploaded)
    assertTrue(f.local.folders.getValue("Archive/Old").synced)
    assertEquals(null, f.local.folders.getValue("Archive/Old").movedFrom)
    assertTrue(f.local.folders.getValue("Archive").synced)
  }

  @Test
  fun `task status is uploaded and a status-only local change is pushed`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("t", title = "Review nodo3", body = "details").copy(status = TaskStatus.TODO))
    val first = f.engine.sync()
    assertEquals(1, first.uploaded)
    assertEquals(TaskStatus.TODO, NoteFormat.decode(f.remote.contentForNote("t")!!)!!.status)
    assertEquals(contentHash("Review nodo3", "details", "", emptyList(), TaskStatus.TODO), f.local.notes.getValue("t").syncedHash)

    val local = f.local.notes.getValue("t")
    f.local.put(local.copy(status = TaskStatus.IN_PROGRESS, updatedAt = f.nextNow(), dirty = true))
    val second = f.engine.sync()
    assertEquals(1, second.uploaded)
    assertEquals(0, second.conflicts)
    assertEquals(TaskStatus.IN_PROGRESS, NoteFormat.decode(f.remote.contentForNote("t")!!)!!.status)
    assertFalse(f.local.notes.getValue("t").dirty)

    // Removing the status (back to a regular note) is pushed too.
    f.local.put(f.local.notes.getValue("t").copy(status = "", updatedAt = f.nextNow(), dirty = true))
    val third = f.engine.sync()
    assertEquals(1, third.uploaded)
    assertEquals("", NoteFormat.decode(f.remote.contentForNote("t")!!)!!.status)
    assertEquals(contentHash("Review nodo3", "details"), f.local.notes.getValue("t").syncedHash)
  }

  @Test
  fun `remote-only task note downloads with its status`() = runTest {
    val f = SyncFixture()
    val markdown = NoteFormat.encode(doc("task-9", "Review nodo3", "Details").copy(status = TaskStatus.ON_HOLD))
    f.remote.create("review-nodo3-task-9.md", markdown, "task-9", "")

    val summary = f.engine.sync()

    assertEquals(1, summary.downloaded)
    val downloaded = f.local.notes.getValue("task-9")
    assertEquals(TaskStatus.ON_HOLD, downloaded.status)
    assertFalse(downloaded.dirty)
  }

  @Test
  fun `remote task status change is pulled into a clean note`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("t", title = "Task", body = "Body").copy(status = TaskStatus.TODO))
    f.engine.sync()

    val file = f.remote.files.values.first { it.first.noteId == "t" }
    val doc = NoteFormat.decode(file.second)!!.copy(status = TaskStatus.DONE, updatedAt = f.nextNow())
    f.remote.files[file.first.id] = file.first.copy(modifiedAt = doc.updatedAt) to NoteFormat.encode(doc)
    val summary = f.engine.sync()

    assertEquals(1, summary.downloaded)
    assertEquals(TaskStatus.DONE, f.local.notes.getValue("t").status)
    assertFalse(f.local.notes.getValue("t").dirty)
  }

  @Test
  fun `tags are uploaded and a tags-only local change is pushed`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Doc", body = "Body").copy(tags = listOf("docs", "api")))
    val first = f.engine.sync()
    assertEquals(1, first.uploaded)
    assertEquals(listOf("docs", "api"), NoteFormat.decode(f.remote.contentForNote("a")!!)!!.tags)
    assertEquals(contentHash("Doc", "Body", "", listOf("docs", "api")), f.local.notes.getValue("a").syncedHash)

    val local = f.local.notes.getValue("a")
    f.local.put(local.copy(tags = listOf("docs", "api", "v2"), updatedAt = f.nextNow(), dirty = true))
    val second = f.engine.sync()
    assertEquals(1, second.uploaded)
    assertEquals(listOf("docs", "api", "v2"), NoteFormat.decode(f.remote.contentForNote("a")!!)!!.tags)
    assertFalse(f.local.notes.getValue("a").dirty)
  }

  @Test
  fun `remote tag change is pulled into a clean note`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Doc", body = "Body"))
    f.engine.sync()

    // Another device adds a tag and saves the file.
    val file = f.remote.files.values.first { it.first.noteId == "a" }
    val doc = NoteFormat.decode(file.second)!!.copy(tags = listOf("tagged"), updatedAt = f.nextNow())
    f.remote.files[file.first.id] = file.first.copy(modifiedAt = doc.updatedAt) to NoteFormat.encode(doc)
    val summary = f.engine.sync()

    assertEquals(1, summary.downloaded)
    assertEquals(listOf("tagged"), f.local.notes.getValue("a").tags)
  }

  @Test
  fun `spurious dirty flag without real changes is pulled instead of conflicting`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()
    assertEquals(contentHash("Nota", "base"), f.local.notes.getValue("a").syncedHash)

    f.remote.editRemotely("a", title = "Nota", body = "editado en Drive")
    // Simulates a dirty flag set by opening/closing the editor without changing anything.
    f.local.put(f.local.notes.getValue("a").copy(dirty = true, updatedAt = f.nextNow()))

    val summary = f.engine.sync()

    assertEquals(0, summary.conflicts)
    assertEquals(1, summary.downloaded)
    assertEquals(1, f.remote.files.size)
    val stored = f.local.notes.getValue("a")
    assertEquals("editado en Drive", stored.body)
    assertFalse(stored.dirty)
    assertEquals(contentHash("Nota", "editado en Drive"), stored.syncedHash)
  }

  @Test
  fun `spurious dirty flag with remote deletion mirrors the deletion`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()

    f.remote.deleteRemotely("a")
    f.local.put(f.local.notes.getValue("a").copy(dirty = true, updatedAt = f.nextNow()))

    val summary = f.engine.sync()

    assertEquals(0, summary.uploaded)
    assertEquals(1, summary.deletedLocally)
    assertTrue(f.local.notes.isEmpty())
    assertEquals(0, f.remote.files.size)
  }

  @Test
  fun `new note edited locally after remote delete is uploaded again`() = runTest {
    val f = SyncFixture()
    f.local.put(localDraft("a", title = "Nota", body = "base"))
    f.engine.sync()

    f.remote.deleteRemotely("a")
    f.local.put(f.local.notes.getValue("a").copy(body = "editado sin red", updatedAt = f.nextNow(), dirty = true))

    val summary = f.engine.sync()

    assertEquals(1, summary.uploaded)
    val stored = f.local.notes.getValue("a")
    assertFalse(stored.dirty)
    assertNotNull(stored.driveFileId)
    assertEquals("editado sin red", NoteFormat.decode(f.remote.contentForNote("a")!!)!!.body)
  }
}
