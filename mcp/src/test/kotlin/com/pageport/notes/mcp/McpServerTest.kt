package com.pageport.notes.mcp

import com.pageport.notes.core.NoteFormat
import com.pageport.notes.core.RemoteNote
import com.pageport.notes.core.RemoteNoteStore
import com.pageport.notes.core.SyncException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeRemoteStore : RemoteNoteStore {
  val files = linkedMapOf<String, Pair<RemoteNote, String>>()
  val folders = linkedSetOf<String>()
  private var seq = 0
  private var now = 1_000L

  private fun addFolderChain(folder: String) {
    var acc = ""
    for (segment in folder.split('/')) {
      if (segment.isEmpty()) continue
      acc = if (acc.isEmpty()) segment else "$acc/$segment"
      folders.add(acc)
    }
  }

  override suspend fun listNotes(): List<RemoteNote> = files.values.map { it.first.copy() }

  override suspend fun listFolders(): List<String> = folders.sorted()

  override suspend fun download(fileId: String): String = files[fileId]?.second ?: throw SyncException("File not found: $fileId")

  override suspend fun create(name: String, markdown: String, noteId: String, folder: String): RemoteNote {
    addFolderChain(folder)
    val id = "file-${++seq}"
    val note = RemoteNote(id = id, name = name, modifiedAt = now++, noteId = noteId, folder = folder)
    files[id] = note to markdown
    return note
  }

  override suspend fun update(fileId: String, name: String, markdown: String, noteId: String, folder: String): RemoteNote {
    addFolderChain(folder)
    val note = RemoteNote(id = fileId, name = name, modifiedAt = now++, noteId = noteId, folder = folder)
    files[fileId] = note to markdown
    return note
  }

  override suspend fun trash(fileId: String) {
    files.remove(fileId)
  }

  override suspend fun ensureFolder(folder: String) {
    addFolderChain(folder)
  }

  override suspend fun trashFolder(folder: String) {
    val prefix = "$folder/"
    folders.removeAll { it == folder || it.startsWith(prefix) }
    files.entries.removeAll { it.value.first.folder == folder || it.value.first.folder.startsWith(prefix) }
  }

  override suspend fun moveFolder(oldPath: String, newPath: String): Boolean {
    if (oldPath !in folders || newPath in folders) return false
    val prefix = "$oldPath/"
    val newPrefix = "$newPath/"
    val moved = folders.mapNotNull { path ->
      when {
        path == oldPath -> newPath
        path.startsWith(prefix) -> newPrefix + path.removePrefix(prefix)
        else -> null
      }
    }
    folders.removeAll { it == oldPath || it.startsWith(prefix) }
    folders.addAll(moved)
    for ((id, entry) in files.toList()) {
      val folder = entry.first.folder
      val mapped =
        when {
          folder == oldPath -> newPath
          folder.startsWith(prefix) -> newPrefix + folder.removePrefix(prefix)
          else -> null
        } ?: continue
      files[id] = entry.first.copy(folder = mapped) to entry.second
    }
    return true
  }

  fun contentFor(noteId: String): String? = files.values.firstOrNull { it.first.noteId == noteId }?.second
}

class McpServerTest {
  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  private fun obj(text: String): JsonObject = json.parseToJsonElement(text).jsonObject

  @Test
  fun `create note writes pageport markdown with front matter and note id`() = runTest {
    val remote = FakeRemoteStore()
    val tools = NoteTools(remoteFactory = { remote }, clock = { 1_800_000_000_000L }, newId = { "note-task-1" })

    val created = obj(tools.createNote("Review nodo3", "Body text", "ops/runbooks", listOf("Ops", "#urgent"), "in-progress"))

    assertEquals("note-task-1", created["id"]!!.jsonPrimitive.content)
    assertEquals("Review nodo3", created["title"]!!.jsonPrimitive.content)
    assertEquals("ops/runbooks", created["folder"]!!.jsonPrimitive.content)
    assertEquals("in-progress", created["status"]!!.jsonPrimitive.content)
    assertEquals(listOf("ops", "urgent"), created["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
    assertTrue("ops" in remote.folders && "ops/runbooks" in remote.folders)

    val file = remote.files.values.single()
    assertEquals("note-task-1", file.first.noteId)
    assertEquals("ops/runbooks", file.first.folder)
    assertTrue(file.first.name.startsWith("review-nodo3-"))
    assertTrue(file.first.name.endsWith(".md"))
    val doc = NoteFormat.decode(file.second)!!
    assertEquals("note-task-1", doc.id)
    assertEquals("Review nodo3", doc.title)
    assertEquals("Body text", doc.body)
    assertEquals(listOf("ops", "urgent"), doc.tags)
    assertEquals("in-progress", doc.status)
  }

  @Test
  fun `read update list search and folders work end to end`() = runTest {
    val remote = FakeRemoteStore()
    var idCounter = 0
    var now = 1_800_000_000_000L
    val tools = NoteTools(remoteFactory = { remote }, clock = { now++ }, newId = { "n${++idCounter}" })

    val first = obj(tools.createNote("Alpha task", "Fix the LDAP login", "ops", listOf("ldap"), "todo"))
    val second = obj(tools.createNote("Beta note", "Shopping list", "personal", emptyList(), ""))
    val firstId = first["id"]!!.jsonPrimitive.content
    val secondId = second["id"]!!.jsonPrimitive.content

    val read = obj(tools.readNote(firstId))
    assertEquals("Fix the LDAP login", read["body"]!!.jsonPrimitive.content)
    assertEquals("todo", read["status"]!!.jsonPrimitive.content)
    val created = read["created"]!!.jsonPrimitive.content

    val updated =
      obj(
        tools.updateNote(
          id = firstId,
          title = "Alpha task done",
          folder = "ops/archive",
          tags = listOf("ldap", "done"),
          status = "done",
        )
      )
    assertEquals("Alpha task done", updated["title"]!!.jsonPrimitive.content)
    assertEquals("ops/archive", updated["folder"]!!.jsonPrimitive.content)
    assertEquals("done", updated["status"]!!.jsonPrimitive.content)
    assertEquals(listOf("ldap", "done"), updated["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
    assertEquals(created, updated["created"]!!.jsonPrimitive.content)
    // Body was not provided in the update, so it is kept.
    assertEquals("Fix the LDAP login", updated["body"]!!.jsonPrimitive.content)

    val all = obj(tools.listNotes())
    assertEquals(2, all["count"]!!.jsonPrimitive.int)
    val ops = obj(tools.listNotes(folder = "ops"))
    assertEquals(1, ops["count"]!!.jsonPrimitive.int)
    assertEquals(firstId, ops["notes"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
    val done = obj(tools.listNotes(status = "done"))
    assertEquals(1, done["count"]!!.jsonPrimitive.int)
    val tagged = obj(tools.listNotes(tag = "#ldap"))
    assertEquals(1, tagged["count"]!!.jsonPrimitive.int)

    val search = obj(tools.searchNotes(query = "shopping"))
    assertEquals(1, search["total"]!!.jsonPrimitive.int)
    assertEquals(secondId, search["notes"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
    assertNotNull(search["notes"]!!.jsonArray.single().jsonObject["snippet"])

    val folders = obj(tools.listFolders())
    assertTrue(folders["folders"]!!.jsonArray.map { it.jsonPrimitive.content }.containsAll(listOf("ops", "ops/archive", "personal")))

    // Clearing status removes the note from the task board (status becomes "").
    val cleared = obj(tools.updateNote(id = firstId, status = ""))
    assertEquals("", cleared["status"]!!.jsonPrimitive.content)
  }

  @Test
  fun `invalid status and missing notes are rejected`() = runTest {
    val remote = FakeRemoteStore()
    val tools = NoteTools(remoteFactory = { remote }, newId = { "n1" })
    try {
      tools.createNote("Task", status = "doing-something")
      fail("expected invalid status")
    } catch (e: NoteToolException) {
      assertTrue(e.message!!.contains("todo"))
    }
    try {
      tools.readNote("does-not-exist")
      fail("expected not found")
    } catch (e: NoteToolException) {
      assertTrue(e.message!!.contains("Note not found"))
    }
    try {
      tools.updateNote("does-not-exist", title = "x")
      fail("expected not found")
    } catch (e: NoteToolException) {
      assertTrue(e.message!!.contains("Note not found"))
    }
  }

  @Test
  fun `mcp protocol handles initialize notifications tools list and tools call`() = runTest {
    val remote = FakeRemoteStore()
    val tools = NoteTools(remoteFactory = { remote }, clock = { 1_800_000_000_000L }, newId = { "abc" })
    val server = McpServer(tools)

    val init =
      server.handle(
        obj("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""")
      )!!
    assertEquals("2.0", init["jsonrpc"]!!.jsonPrimitive.content)
    assertEquals(1, init["id"]!!.jsonPrimitive.int)
    val initResult = init["result"]!!.jsonObject
    assertEquals("2025-03-26", initResult["protocolVersion"]!!.jsonPrimitive.content)
    assertEquals("pageport-mcp", initResult["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    assertTrue(initResult["capabilities"]!!.jsonObject.containsKey("tools"))

    // Unknown protocol version falls back to the default one.
    val initFallback =
      server.handle(obj("""{"jsonrpc":"2.0","id":2,"method":"initialize","params":{"protocolVersion":"9999-01-01"}}"""))!!
    assertEquals(McpServer.DEFAULT_PROTOCOL_VERSION, initFallback["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)

    // Notifications never get a response.
    assertNull(server.handle(obj("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")))
    assertNull(server.handle(obj("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":1}}""")))

    val list = server.handle(obj("""{"jsonrpc":"2.0","id":3,"method":"tools/list"}"""))!!
    val toolNames = list["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
    assertEquals(listOf("list_notes", "search_notes", "read_note", "create_note", "update_note", "list_folders"), toolNames)

    val create =
      server.handle(
        obj(
          """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"create_note","arguments":{"title":"From agent","body":"hello","status":"todo","tags":["ai"]}}}"""
        )
      )!!
    val createResult = create["result"]!!.jsonObject
    assertFalse(createResult["isError"]!!.jsonPrimitive.boolean)
    val createdNote = obj(createResult["content"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
    val noteId = createdNote["id"]!!.jsonPrimitive.content
    assertEquals("abc", noteId)

    val read =
      server.handle(
        obj("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"read_note","arguments":{"id":"abc"}}}""")
      )!!
    val readText = read["result"]!!.jsonObject["content"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content
    assertEquals("hello", obj(readText)["body"]!!.jsonPrimitive.content)

    // Tool failures come back as isError results, not protocol errors.
    val missing =
      server.handle(
        obj("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"read_note","arguments":{"id":"nope"}}}""")
      )!!
    val missingResult = missing["result"]!!.jsonObject
    assertTrue(missingResult["isError"]!!.jsonPrimitive.boolean)
    assertTrue(missingResult["content"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content.contains("Note not found"))

    val unknown = server.handle(obj("""{"jsonrpc":"2.0","id":7,"method":"does/not/exist"}"""))!!
    assertEquals(-32601, unknown["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
  }
}
