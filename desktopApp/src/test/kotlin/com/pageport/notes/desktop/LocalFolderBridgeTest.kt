package com.pageport.notes.desktop

import com.pageport.notes.core.NoteFormat
import com.pageport.notes.core.toDocument
import java.nio.file.Files
import java.nio.file.Paths
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFolderBridgeTest {

  private class Fixture {
    val root = Files.createTempDirectory("pageport-bridge-test")
    val store = DesktopStore(root.resolve("data/pageport.db"))
    val bridge = LocalFolderBridge(store, root.resolve("data/local_bridge.properties"))
    val folder = root.resolve("docs-folder")
  }

  @Test
  fun `new markdown file becomes a note, gets front matter written back and is imported once`() = runTest {
    val f = Fixture()
    val file = f.folder.resolve("docs/getting-started.md")
    Files.createDirectories(file.parent)
    Files.writeString(file, "# Getting started\n\nHello **world**\n")

    val first = f.bridge.sync(f.folder, now = 1_800_000_000_000L)

    assertEquals(1, first.imported)
    val note = f.store.getAll().single()
    assertEquals("Getting started", note.title)
    assertEquals("Hello **world**", note.body.trim())
    assertEquals("docs", note.folder)
    assertTrue(note.dirty)
    assertTrue(note.tags.isEmpty())
    // The file was normalized with Pageport front matter carrying the note id.
    val text = Files.readString(file)
    assertTrue(text.startsWith("---\nid: ${note.id}\n"))
    assertEquals(note.id, NoteFormat.decode(text)!!.id)
    assertEquals("Getting started", NoteFormat.decode(text)!!.title)

    val second = f.bridge.sync(f.folder, now = 1_800_000_005_000L)
    assertFalse(second.hasChanges)
    assertEquals(1, f.store.getAll().size)
  }

  @Test
  fun `crlf and bom saved by an external editor do not trigger a spurious sync`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    f.store.saveDraft("n1", "Note", "Line one\nLine two", folder = "")
    f.bridge.sync(f.folder, now = 1_800_000_000_000L)
    val file = f.folder.resolve("note-n1.md")
    val before = f.store.find("n1")!!

    val windows = "\uFEFF" + Files.readString(file).replace("\n", "\r\n")
    Files.writeString(file, windows)
    val report = f.bridge.sync(f.folder, now = 1_800_000_010_000L)

    assertFalse(report.hasChanges)
    val after = f.store.find("n1")!!
    assertEquals(before.updatedAt, after.updatedAt)
    assertEquals(before.dirty, after.dirty)
    assertEquals("Line one\nLine two", after.body)
  }

  @Test
  fun `real edit saved with crlf and bom is imported and normalized`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    f.store.saveDraft("n1", "Note", "Old body", folder = "")
    f.bridge.sync(f.folder, now = 1_800_000_000_000L)
    val file = f.folder.resolve("note-n1.md")
    val doc = NoteFormat.decode(Files.readString(file))!!
    val edited = "\uFEFF" + NoteFormat.encode(doc.copy(body = "New body\nline 2")).replace("\n", "\r\n")
    Files.writeString(file, edited)

    val report = f.bridge.sync(f.folder, now = 1_800_000_010_000L)

    assertEquals(1, report.imported)
    assertEquals(1, report.normalized)
    val after = f.store.find("n1")!!
    assertEquals("New body\nline 2", after.body)
    assertEquals("Note", after.title)
    assertTrue(after.dirty)
    assertFalse(Files.readString(file).startsWith("\uFEFF"))
    assertFalse(Files.readString(file).contains("\r"))
  }

  @Test
  fun `new plain markdown with bom and crlf gets a clean title and body`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    Files.writeString(f.folder.resolve("bom.md"), "\uFEFF# With BOM\r\n\r\nBody line\r\n")

    f.bridge.sync(f.folder, now = 1_800_000_000_000L)

    val note = f.store.getAll().single()
    assertEquals("With BOM", note.title)
    assertEquals("Body line", note.body)
  }

  @Test
  fun `plain markdown without heading uses the file name as title`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    Files.writeString(f.folder.resolve("shopping list.md"), "Milk\nEggs\n")

    f.bridge.sync(f.folder, now = 1_800_000_000_000L)

    val note = f.store.getAll().single()
    assertEquals("shopping list", note.title)
    assertEquals("Milk\nEggs", note.body.trim())
    assertEquals("", note.folder)
  }

  @Test
  fun `editing a file updates the existing note instead of creating a new one`() = runTest {
    val f = Fixture()
    val file = f.folder.resolve("intro.md")
    Files.createDirectories(f.folder)
    Files.writeString(file, "# Intro\n\nVersion 1")
    f.bridge.sync(f.folder, now = 1_800_000_000_000L)
    val original = f.store.getAll().single()

    Files.writeString(file, NoteFormat.encode(original.toDocument().copy(title = "Intro v2", body = "Version 2", tags = listOf("docs"))))
    val report = f.bridge.sync(f.folder, now = 1_800_000_010_000L)

    assertEquals(1, report.imported)
    val updated = f.store.getAll().single()
    assertEquals(original.id, updated.id)
    assertEquals("Intro v2", updated.title)
    assertEquals("Version 2", updated.body)
    assertEquals(listOf("docs"), updated.tags)
    assertTrue(updated.dirty)
    assertTrue(updated.updatedAt > original.updatedAt)
  }

  @Test
  fun `note created or edited in Pageport is exported to the folder and kept in sync`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    f.store.saveDraft("n1", "My Title", "Body text", folder = "guides", tags = listOf("docs"))
    f.store.createFolder("guides")

    val first = f.bridge.sync(f.folder, now = 1_800_000_000_000L)

    assertTrue(first.exported >= 1)
    val exported = f.folder.resolve("guides/my-title-n1.md")
    assertTrue(Files.exists(exported))
    val doc = NoteFormat.decode(Files.readString(exported))!!
    assertEquals("My Title", doc.title)
    assertEquals("Body text", doc.body)
    assertEquals(listOf("docs"), doc.tags)

    f.store.saveDraft("n1", "My Title", "Body text v2", folder = "guides", tags = listOf("docs", "api"))
    val second = f.bridge.sync(f.folder, now = 1_800_000_010_000L)

    assertEquals(1, second.exported)
    val updatedDoc = NoteFormat.decode(Files.readString(exported))!!
    assertEquals("Body text v2", updatedDoc.body)
    assertEquals(listOf("docs", "api"), updatedDoc.tags)
    assertFalse(f.bridge.sync(f.folder, now = 1_800_000_020_000L).hasChanges)
  }

  @Test
  fun `deleting a note in Pageport removes its exported file`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    f.store.saveDraft("n1", "Temp", "Body", folder = "")
    f.bridge.sync(f.folder, now = 1_800_000_000_000L)
    val exported = f.folder.resolve("temp-n1.md")
    assertTrue(Files.exists(exported))

    f.store.delete("n1")
    val report = f.bridge.sync(f.folder, now = 1_800_000_010_000L)

    assertEquals(1, report.removed)
    assertFalse(Files.exists(exported))
  }

  @Test
  fun `deleting a file from the folder does not delete the note and re-exports it`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    f.store.saveDraft("n1", "Keep me", "Body", folder = "")
    f.bridge.sync(f.folder, now = 1_800_000_000_000L)
    val exported = f.folder.resolve("keep-me-n1.md")
    Files.delete(exported)

    val report = f.bridge.sync(f.folder, now = 1_800_000_010_000L)

    assertEquals(1, report.exported)
    assertTrue(Files.exists(exported))
    assertNotNull(f.store.find("n1"))
    assertFalse(f.store.find("n1")!!.deleted)
  }

  @Test
  fun `importing with a target folder creates the parent folder and maps subdirectories under it`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder.resolve("ldap_scripts"))
    Files.writeString(f.folder.resolve("ldap.md"), "# LDAP\n\nIntro\n")
    Files.writeString(f.folder.resolve("ldap_scripts/adduser.md"), "# adduser\n\nAdds a user\n")

    val first = f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_000_000L)

    assertEquals(2, first.imported)
    val notes = f.store.readAll().associateBy { it.title }
    assertEquals("ldap_docu", notes.getValue("LDAP").folder)
    assertEquals("ldap_docu/ldap_scripts", notes.getValue("adduser").folder)

    // The parent folder (and its subfolder) exist in the folders table so they show up in the
    // tree, can be moved by drag & drop and are created in Drive on the next sync.
    val folderPaths = f.store.readFolders().map { it.path }.toSet()
    assertTrue("ldap_docu" in folderPaths)
    assertTrue("ldap_docu/ldap_scripts" in folderPaths)
    val targetRow = f.store.readFolders().first { it.path == "ldap_docu" }
    assertFalse(targetRow.synced)
    assertFalse(targetRow.deleted)

    // Files stay where they were inside the docs folder, with front matter written back.
    assertTrue(Files.exists(f.folder.resolve("ldap.md")))
    assertTrue(Files.exists(f.folder.resolve("ldap_scripts/adduser.md")))
    val doc = NoteFormat.decode(Files.readString(f.folder.resolve("ldap.md")))!!
    assertEquals(notes.getValue("LDAP").id, doc.id)

    assertFalse(f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_005_000L).hasChanges)
  }

  @Test
  fun `notes in the target folder are exported into the docs folder and notes outside are ignored`() = runTest {
    val f = Fixture()
    f.store.createFolder("ldap_docu/ldap_scripts")
    f.store.saveDraft("a", "LDAP", "Root body", folder = "ldap_docu")
    f.store.saveDraft("b", "adduser", "Script body", folder = "ldap_docu/ldap_scripts")
    f.store.saveDraft("other", "Personal", "Not mine", folder = "personal")
    f.store.saveDraft("root", "Root note", "Not mine either", folder = "")

    val report = f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_000_000L)

    assertEquals(2, report.exported)
    assertTrue(Files.exists(f.folder.resolve("ldap-a.md")))
    assertTrue(Files.exists(f.folder.resolve("ldap_scripts/adduser-b.md")))
    assertFalse(Files.exists(f.folder.resolve("personal-other.md")))
    assertFalse(Files.exists(f.folder.resolve("root-note-root.md")))
    val doc = NoteFormat.decode(Files.readString(f.folder.resolve("ldap-a.md")))!!
    assertEquals("LDAP", doc.title)
    assertEquals("Root body", doc.body)

    // Renaming the note moves its file inside the docs folder.
    f.store.saveDraft("a", "LDAP Guide", "Root body", folder = "ldap_docu")
    f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_010_000L)
    assertFalse(Files.exists(f.folder.resolve("ldap-a.md")))
    assertTrue(Files.exists(f.folder.resolve("ldap-guide-a.md")))

    // Notes outside the target never trigger exports.
    assertFalse(f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_020_000L).hasChanges)
  }

  @Test
  fun `a note moved out of the target folder is removed from the docs folder without deleting the note`() = runTest {
    val f = Fixture()
    f.store.createFolder("ldap_docu")
    f.store.saveDraft("a", "LDAP", "Body", folder = "ldap_docu")
    f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_000_000L)
    val file = f.folder.resolve("ldap-a.md")
    assertTrue(Files.exists(file))

    f.store.moveToFolder("a", "personal")
    val report = f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_010_000L)

    assertEquals(1, report.removed)
    assertFalse(Files.exists(file))
    val note = f.store.find("a")!!
    assertEquals("personal", note.folder)
    assertFalse(note.deleted)
    assertFalse(f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_020_000L).hasChanges)
  }

  @Test
  fun `changing the target folder re-maps existing files by note id without creating duplicates`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    Files.writeString(f.folder.resolve("ldap.md"), "# LDAP\n\nBody\n")
    f.bridge.sync(f.folder, now = 1_800_000_000_000L)
    val original = f.store.getAll().single()
    assertEquals("", original.folder)

    val report = f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_010_000L)

    assertEquals(1, report.imported)
    val notes = f.store.getAll()
    assertEquals(listOf(original.id), notes.map { it.id })
    assertEquals("ldap_docu", notes.single().folder)
    assertTrue(f.store.readFolders().any { it.path == "ldap_docu" })
    assertEquals(original.id, NoteFormat.decode(Files.readString(f.folder.resolve("ldap.md")))!!.id)
    assertFalse(f.bridge.sync(f.folder, rootFolder = "ldap_docu", now = 1_800_000_020_000L).hasChanges)
  }

  @Test
  fun `defaultTargetFolder uses the folder base name except for Pageport and blank paths`() {
    assertEquals("ldap_docu", LocalFolderBridge.defaultTargetFolder("/home/scabello/ldap_docu"))
    assertEquals("ldap_docu", LocalFolderBridge.defaultTargetFolder("C:\\Users\\me\\Documents\\ldap_docu\\"))
    assertEquals("", LocalFolderBridge.defaultTargetFolder("C:\\Users\\me\\Documents\\Pageport"))
    assertEquals("", LocalFolderBridge.defaultTargetFolder("C:\\Users\\me\\Documents\\pageport\\"))
    assertEquals("", LocalFolderBridge.defaultTargetFolder("   "))
    assertEquals("My Notes", LocalFolderBridge.normalizeTarget(" My Notes/ "))
    assertEquals("Team/Docs", LocalFolderBridge.normalizeTarget(" Team \\ Docs/ "))
    assertEquals("ldap_docu", LocalFolderBridge.defaultTargetFolder("~/ldap_docu"))
    assertEquals("ldap_docu", LocalFolderBridge.defaultTargetFolder("  \"/home/me/ldap_docu\"  "))
  }

  @Test
  fun `resolveFolderPath expands tilde HOME quotes relative paths and file URIs`() {
    val home = Paths.get(System.getProperty("user.home")).toAbsolutePath().normalize()
    assertEquals(home.resolve("ldap_docu"), LocalFolderBridge.resolveFolderPath("~/ldap_docu"))
    assertEquals(home, LocalFolderBridge.resolveFolderPath("~"))
    assertEquals(home.resolve("ldap_docu"), LocalFolderBridge.resolveFolderPath("  \"\$HOME/ldap_docu\"  "))
    assertEquals(home.resolve("ldap_docu"), LocalFolderBridge.resolveFolderPath("\${HOME}/ldap_docu"))
    assertEquals(home.resolve("docs/ldap_docu"), LocalFolderBridge.resolveFolderPath("docs/ldap_docu/"))
    assertEquals(home.resolve("ldap_docu"), LocalFolderBridge.resolveFolderPath(home.resolve("ldap_docu").toUri().toString()))
    // Windows-style backslash after ~ also resolves (pasted paths).
    if (java.io.File.separatorChar == '\\') {
      assertEquals(home.resolve("ldap_docu"), LocalFolderBridge.resolveFolderPath("~\\ldap_docu"))
    }
  }

  @Test
  fun `new file with a Pageport id of an existing note updates that note`() = runTest {
    val f = Fixture()
    Files.createDirectories(f.folder)
    f.store.saveDraft("known-id", "Known", "Old body", folder = "inbox")
    val file = f.folder.resolve("inbox/anything.md")
    Files.createDirectories(file.parent)
    Files.writeString(
      file,
      "---\nid: known-id\ntitle: \"Known edited\"\ncreated: 2026-01-01T00:00:00Z\nupdated: 2026-01-01T00:00:00Z\n---\n\nNew body",
    )

    val report = f.bridge.sync(f.folder, now = 1_800_000_000_000L)

    assertEquals(1, report.imported)
    val note = f.store.getAll().single()
    assertEquals("known-id", note.id)
    assertEquals("Known edited", note.title)
    assertEquals("New body", note.body)
    assertEquals("inbox", note.folder)
    assertTrue(note.dirty)
  }

  @Test
  fun `one-time folder import copies markdown recursively without modifying source or linking a mirror`() = runTest {
    val f = Fixture()
    val folder = f.root.resolve("import-src")
    Files.createDirectories(folder.resolve("sub"))
    Files.createDirectories(folder.resolve(".hidden"))
    Files.writeString(folder.resolve("alpha.md"), "# Alpha\n\nBody A\n")
    Files.writeString(folder.resolve("sub/beta.md"), "Body B\n")
    Files.writeString(folder.resolve(".hidden/secret.md"), "# Secret\n")

    val report = f.bridge.importFolder(folder, rootFolder = "docs", now = 1_800_000_000_000L)

    assertEquals(2, report.scanned)
    assertEquals(2, report.imported)
    assertEquals(0, report.updated)
    val notes = f.store.getAll().sortedBy { it.title }
    assertEquals(listOf("Alpha", "beta"), notes.map { it.title })
    assertEquals(listOf("docs", "docs/sub"), notes.map { it.folder })
    assertTrue(notes.all { it.dirty })
    assertEquals("# Alpha\n\nBody A\n", Files.readString(folder.resolve("alpha.md")))
    assertEquals("Body B\n", Files.readString(folder.resolve("sub/beta.md")))
    // No mirror tracking state is written by a one-time import.
    assertFalse(Files.exists(f.root.resolve("data/local_bridge.properties")))

    val second = f.bridge.importFolder(folder, rootFolder = "docs", now = 1_800_000_010_000L)
    assertEquals(0, second.imported)
    assertEquals(0, second.updated)
    assertEquals(2, second.skipped)
    assertEquals(2, f.store.getAll().size)
  }

  @Test
  fun `one-time folder import updates an existing note matched by Pageport front matter id`() = runTest {
    val f = Fixture()
    f.store.saveDraft("known-id", "Known", "Old body", folder = "old")
    val folder = f.root.resolve("import-src")
    Files.createDirectories(folder)
    val file = folder.resolve("renamed.md")
    val source =
      "---\nid: known-id\ntitle: \"Known edited\"\ncreated: 2026-01-01T00:00:00Z\nupdated: 2026-01-01T00:00:00Z\ntags: [\"docs\"]\nstatus: todo\n---\n\nNew body\n"
    Files.writeString(file, source)

    val report = f.bridge.importFolder(folder, rootFolder = "inbox", now = 1_800_000_000_000L)

    assertEquals(1, report.scanned)
    assertEquals(0, report.imported)
    assertEquals(1, report.updated)
    val note = f.store.getAll().single()
    assertEquals("known-id", note.id)
    assertEquals("Known edited", note.title)
    assertEquals("New body", note.body.trim())
    assertEquals("inbox", note.folder)
    assertEquals(listOf("docs"), note.tags)
    assertEquals("todo", note.status)
    assertTrue(note.dirty)
    assertEquals(source, Files.readString(file))
  }

  @Test
  fun `one-time folder import reports a missing folder as empty`() = runTest {
    val f = Fixture()
    val report = f.bridge.importFolder(f.root.resolve("does-not-exist"), now = 1_800_000_000_000L)
    assertEquals(0, report.scanned)
    assertEquals(0, report.imported)
    assertTrue(f.store.getAll().isEmpty())
  }
}
