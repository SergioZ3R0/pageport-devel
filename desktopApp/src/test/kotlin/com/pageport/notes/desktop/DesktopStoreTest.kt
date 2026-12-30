package com.pageport.notes.desktop

import com.pageport.notes.core.LocalNote
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopStoreTest {

  @Test
  fun `round trips notes with 64-bit remote timestamps and folder fields`() = runTest {
    val dir = Files.createTempDirectory("pageport-store-test")
    val store = DesktopStore(dir.resolve("pageport.db"))
    val note =
      LocalNote(
        id = "note-1",
        title = "Título",
        body = "Cuerpo",
        createdAt = 1_798_496_346_000L,
        updatedAt = 1_798_496_346_041L,
        deleted = false,
        dirty = false,
        driveFileId = "file-abc",
        remoteModifiedAt = 1_798_496_346_041L,
        syncedHash = "hash-a",
        remoteTextHash = "hash-b",
        folder = "test1/a",
        tags = listOf("docs", "api"),
      )
    store.upsert(note)

    val loaded = store.getAll().single()

    assertEquals(note, loaded)
    assertNotNull(loaded.remoteModifiedAt)
    assertEquals(1_798_496_346_041L, loaded.remoteModifiedAt)
    assertEquals("test1/a", loaded.folder)
    assertEquals(listOf("docs", "api"), loaded.tags)
  }

  @Test
  fun `saveDraft stores tags and keeps them when tags is null`() = runTest {
    val dir = Files.createTempDirectory("pageport-store-test")
    val store = DesktopStore(dir.resolve("pageport.db"))
    store.saveDraft("t1", "Doc", "Body", folder = "", tags = listOf("Docs", "#API", "api"))
    assertEquals(listOf("docs", "api"), store.find("t1")!!.tags)

    store.saveDraft("t1", "Doc 2", "Body", folder = "")
    assertEquals(listOf("docs", "api"), store.find("t1")!!.tags)
    assertEquals("Doc 2", store.find("t1")!!.title)
  }

  @Test
  fun `note without remote timestamp reads back with null`() = runTest {
    val dir = Files.createTempDirectory("pageport-store-test")
    val store = DesktopStore(dir.resolve("pageport.db"))
    store.saveDraft("draft-1", "Title", "Body", folder = "Inbox")

    val loaded = store.getAll().single()

    assertNull(loaded.remoteModifiedAt)
    assertNull(loaded.driveFileId)
    assertEquals("Inbox", loaded.folder)
    assertTrue(loaded.dirty)
  }

  @Test
  fun `deleting a folder tombstones its notes and subfolders and recreating revives it`() = runTest {
    val dir = Files.createTempDirectory("pageport-store-test")
    val store = DesktopStore(dir.resolve("pageport.db"))
    store.createFolder("Work/2026")
    store.saveDraft("n1", "Note", "Body", folder = "Work/2026")

    store.deleteFolderWithContents("Work")
    val afterDelete = store.readFolders()
    assertTrue("Work row missing/deleted: $afterDelete", afterDelete.any { it.path == "Work" && it.deleted })
    assertTrue("Work/2026 row missing/deleted: $afterDelete", afterDelete.any { it.path == "Work/2026" && it.deleted })
    assertTrue(store.find("n1")!!.deleted)

    store.createFolder("Work")
    val afterRevive = store.readFolders()
    val revived = afterRevive.firstOrNull { it.path == "Work" }
    assertTrue("Work row not revived: $afterRevive", revived != null && !revived.deleted)
    assertTrue("Work should need re-sync after revive: $afterRevive", revived != null && !revived.synced)
  }

  @Test
  fun `task status round trips, setStatus marks dirty and saveDraft keeps it when omitted`() = runTest {
    val dir = Files.createTempDirectory("pageport-store-test")
    val store = DesktopStore(dir.resolve("pageport.db"))
    store.saveDraft("t1", "Review nodo3", "Details", folder = "Ops", status = "in-progress")
    assertEquals("in-progress", store.find("t1")!!.status)

    // Editing title/body/tags without mentioning status keeps the task status.
    store.saveDraft("t1", "Review nodo3!", "Details v2", folder = "Ops", tags = listOf("ops"))
    val edited = store.find("t1")!!
    assertEquals("in-progress", edited.status)
    assertEquals(listOf("ops"), edited.tags)

    // Clearing the flags simulates a synced state, then setStatus marks it dirty again.
    store.upsert(edited.copy(dirty = false, syncedHash = "hash"))
    val t0 = 1_900_000_000_000L
    store.setStatus("t1", "done", now = t0)
    val done = store.find("t1")!!
    assertEquals("done", done.status)
    assertTrue(done.dirty)
    assertEquals(t0, done.updatedAt)

    // Removing the status (regular note again) and normalizing aliases.
    store.setStatus("t1", "no-status")
    assertEquals("", store.find("t1")!!.status)
    store.setStatus("t1", "on hold")
    assertEquals("on-hold", store.find("t1")!!.status)
  }

  @Test
  fun `emptying a note marks it as deleted`() = runTest {
    val dir = Files.createTempDirectory("pageport-store-test")
    val store = DesktopStore(dir.resolve("pageport.db"))
    store.createFolder("Work/2026")
    store.saveDraft("n1", "Note", "Body", folder = "Work/2026")
    assertEquals(2, store.readFolders().size)

    store.saveDraft("n1", "", "", folder = "Work/2026")

    val note = store.find("n1")
    assertNotNull(note)
    assertTrue(note!!.deleted)
  }
}
