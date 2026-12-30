package com.pageport.notes.desktop

import com.pageport.notes.core.LocalFolder
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopFolderMoveTest {

  private fun newStore(): DesktopStore {
    val dir = Files.createTempDirectory("pageport-folder-move-test")
    return DesktopStore(dir.resolve("pageport.db"))
  }

  @Test
  fun `moving a folder reparents notes and subfolders and flags the top folder for a Drive move`() = runTest {
    // Parent "Archive" is created implicitly by ensureFolderChain; it is picked up by SyncEngine later.
    val store = newStore()
    store.createFolder("Work/Docs/Sub")
    store.upsertFolder(LocalFolder("Work", synced = true))
    store.upsertFolder(LocalFolder("Work/Docs", synced = true))
    store.upsertFolder(LocalFolder("Work/Docs/Sub", synced = true))
    store.saveDraft("a", "Guide", "Body", folder = "Work/Docs")
    store.saveDraft("b", "Deep", "Body", folder = "Work/Docs/Sub")
    store.saveDraft("c", "Other", "Body", folder = "Work")
    val t0 = 1_800_000_000_000L
    store.saveDraft("a", "Guide", "Body v2", folder = "Work/Docs", now = t0)
    val otherUpdatedBefore = store.find("c")!!.updatedAt

    // Dropping "Work/Docs" on "Archive" puts it at "Archive/Docs" (the folder keeps its name).
    assertTrue(store.moveFolder("Work/Docs", "Archive", now = t0 + 5_000))

    val notes = store.readAll().associateBy { it.id }
    assertEquals("Archive/Docs", notes.getValue("a").folder)
    assertEquals("Archive/Docs/Sub", notes.getValue("b").folder)
    assertEquals("Work", notes.getValue("c").folder)
    assertTrue(notes.getValue("a").dirty)
    assertTrue(notes.getValue("b").dirty)
    assertEquals(t0 + 5_000, notes.getValue("a").updatedAt)
    assertEquals(otherUpdatedBefore, notes.getValue("c").updatedAt)

    val folders = store.readFolders().associateBy { it.path }
    assertEquals(setOf("Work", "Archive", "Archive/Docs", "Archive/Docs/Sub"), folders.keys)
    val moved = folders.getValue("Archive/Docs")
    assertFalse(moved.synced)
    assertFalse(moved.deleted)
    assertEquals("Work/Docs", moved.movedFrom)
    // Subfolders travel with their parent folder in Drive.
    assertEquals(true, folders.getValue("Archive/Docs/Sub").synced)
    assertNull(folders.getValue("Archive/Docs/Sub").movedFrom)
    assertEquals(true, folders.getValue("Work").synced)
    // The new parent "Archive" does not exist in Drive yet: SyncEngine creates/confirms it.
    assertFalse(folders.getValue("Archive").synced)

    // A second sync reads the pending move and keeps the folder flagged until SyncEngine clears it.
    assertEquals("Work/Docs", store.readFolders().first { it.path == "Archive/Docs" }.movedFrom)
  }

  @Test
  fun `moving a folder to the root and moving it again before syncing keeps the original Drive origin`() = runTest {
    val store = newStore()
    store.createFolder("A/B/Sub")
    store.upsertFolder(LocalFolder("A/B", synced = true))
    store.upsertFolder(LocalFolder("A/B/Sub", synced = true))
    store.saveDraft("n", "Note", "Body", folder = "A/B/Sub")

    assertTrue(store.moveFolder("A/B", ""))
    val first = store.readFolders().associateBy { it.path }
    assertEquals(setOf("A", "B", "B/Sub"), first.keys)
    assertEquals("A/B", first.getValue("B").movedFrom)
    assertEquals("B/Sub", store.readAll().single().folder)

    assertTrue(store.moveFolder("B", "X"))
    val second = store.readFolders().associateBy { it.path }
    assertEquals(setOf("A", "X", "X/B", "X/B/Sub"), second.keys)
    // Still the path Drive really has, not the intermediate local path "B".
    assertEquals("A/B", second.getValue("X/B").movedFrom)
    assertEquals("X/B/Sub", store.readAll().single().folder)
    assertEquals(true, second.getValue("X/B/Sub").synced)
  }

  @Test
  fun `moving a folder implicitly created by notes works`() = runTest {
    val store = newStore()
    store.saveDraft("n", "Note", "Body", folder = "Docs/Sub")
    // No folder rows at all: only the note folder path exists locally.

    assertTrue(store.moveFolder("Docs", "Archive"))

    val folders = store.readFolders().associateBy { it.path }
    assertEquals("Docs", folders.getValue("Archive/Docs").movedFrom)
    assertEquals("Archive/Docs/Sub", store.readAll().single().folder)
  }

  @Test
  fun `moveFolder rejects invalid, cyclic, missing and colliding moves`() = runTest {
    val store = newStore()
    store.createFolder("A/Sub")
    store.createFolder("B/A")
    store.saveDraft("n", "Note", "Body", folder = "Dest/A")

    // Missing source.
    assertFalse(store.moveFolder("Nope", ""))
    // Empty source or no-op onto the same parent.
    assertFalse(store.moveFolder("", "A"))
    assertFalse(store.moveFolder("A", ""))
    // Into itself or its own descendant.
    assertFalse(store.moveFolder("A", "A"))
    assertFalse(store.moveFolder("A", "A/Sub"))
    // Existing folder at the destination path.
    assertFalse(store.moveFolder("A", "B"))
    // Notes already live at the destination path.
    assertFalse(store.moveFolder("A", "Dest"))
    // Nothing changed after the rejected moves.
    assertEquals(setOf("A", "A/Sub", "B", "B/A"), store.readFolders().map { it.path }.toSet())
    assertEquals("Dest/A", store.readAll().single().folder)
  }
}
