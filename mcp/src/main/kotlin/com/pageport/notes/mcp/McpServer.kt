package com.pageport.notes.mcp

import com.pageport.notes.core.TaskStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Minimal MCP (Model Context Protocol) server over stdio: JSON-RPC 2.0 with `initialize`,
 * `ping`, `tools/list` and `tools/call`. Tools are implemented in [NoteTools].
 */
class McpServer(
  private val tools: NoteTools,
  private val version: String = SERVER_VERSION,
) {
  suspend fun handle(request: JsonObject): JsonObject? {
    val method = request.str("method")
    val hasId = request.containsKey("id")
    val id = request["id"]
    if (method == null) {
      return if (!hasId) null else errorResponse(id, -32600, "Invalid Request: missing method")
    }
    // Notifications (no id), e.g. notifications/initialized, never get a response.
    if (!hasId) return null
    return try {
      val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
      when (method) {
        "initialize" -> okResponse(id, initializeResult(params))
        "ping" -> okResponse(id, buildJsonObject {})
        "tools/list" -> okResponse(id, buildJsonObject { put("tools", toolDefinitions()) })
        "tools/call" -> okResponse(id, callTool(params))
        else -> errorResponse(id, -32601, "Method not found: $method")
      }
    } catch (e: Exception) {
      errorResponse(id, -32603, e.message ?: "Internal error")
    }
  }

  private fun initializeResult(params: JsonObject): JsonObject {
    val requested = params.str("protocolVersion")
    val protocol = if (requested != null && requested in SUPPORTED_PROTOCOL_VERSIONS) requested else DEFAULT_PROTOCOL_VERSION
    return buildJsonObject {
      put("protocolVersion", protocol)
      put(
        "capabilities",
        buildJsonObject { put("tools", buildJsonObject { put("listChanged", false) }) },
      )
      put(
        "serverInfo",
        buildJsonObject {
          put("name", "pageport-mcp")
          put("version", version)
        },
      )
      put(
        "instructions",
        "Pageport notes are Markdown files in the user's Google Drive 'Pageport' folder (with YAML front matter). " +
          "Use list_notes/search_notes to find notes, read_note to read one and create_note/update_note to write. " +
          "Task statuses are todo, in-progress, on-hold and done; folders are paths like 'Work/2026'. " +
          "Changes are written straight to Drive and appear in Pageport apps on their next sync.",
      )
    }
  }

  private suspend fun callTool(params: JsonObject): JsonObject {
    val name = params.str("name") ?: throw NoteToolException("Missing tool name")
    val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
    val result: Pair<String, Boolean> =
      try {
        val text =
          when (name) {
            "list_notes" -> tools.listNotes(folder = args.str("folder"), status = args.str("status"), tag = args.str("tag"))
            "search_notes" ->
              tools.searchNotes(
                query = args.str("query").orEmpty(),
                folder = args.str("folder"),
                status = args.str("status"),
                tag = args.str("tag"),
                limit = args.int("limit") ?: 50,
              )
            "read_note" -> tools.readNote(args.requireStr("id"))
            "create_note" ->
              tools.createNote(
                title = args.requireStr("title"),
                body = args.str("body").orEmpty(),
                folder = args.str("folder").orEmpty(),
                tags = args.stringList("tags").orEmpty(),
                status = args.str("status").orEmpty(),
              )
            "update_note" ->
              tools.updateNote(
                id = args.requireStr("id"),
                title = args.str("title"),
                body = args.str("body"),
                folder = args.str("folder"),
                tags = args.stringList("tags"),
                status = args.str("status"),
              )
            "list_folders" -> tools.listFolders()
            else -> throw NoteToolException("Unknown tool: $name")
          }
        text to false
      } catch (e: Exception) {
        (e.message ?: e.javaClass.simpleName) to true
      }
    val (text, isError) = result
    return buildJsonObject {
      put(
        "content",
        buildJsonArray {
          add(
            buildJsonObject {
              put("type", "text")
              put("text", text)
            }
          )
        },
      )
      put("isError", isError)
    }
  }

  private fun toolDefinitions(): JsonArray =
    buildJsonArray {
      add(
        tool(
          name = "list_notes",
          description = "List notes (metadata only: id, title, folder, tags, status, created, updated, fileName). Optional filters by folder (including subfolders), task status or tag.",
          properties =
            buildJsonObject {
              put("folder", stringProp("Only notes in this folder or its subfolders, e.g. 'Work/2026'."))
              put("status", statusProp())
              put("tag", stringProp("Only notes with this tag (without #)."))
            },
        )
      )
      add(
        tool(
          name = "search_notes",
          description = "Search notes by text in title, body, tags or status. Returns matching notes with metadata and a snippet, newest first.",
          properties =
            buildJsonObject {
              put("query", stringProp("Text to search for (case-insensitive). Empty returns all notes matching the other filters."))
              put("folder", stringProp("Restrict to this folder and its subfolders."))
              put("status", statusProp())
              put("tag", stringProp("Restrict to notes with this tag (without #)."))
              put("limit", intProp("Maximum results (1-200, default 50)."))
            },
        )
      )
      add(
        tool(
          name = "read_note",
          description = "Read a note by its id. Returns the full JSON object with title, body, folder, tags, status, created and updated timestamps.",
          properties = buildJsonObject { put("id", stringProp("Note id (UUID from list_notes/search_notes).")) },
          required = listOf("id"),
        )
      )
      add(
        tool(
          name = "create_note",
          description = "Create a new note in the user's Pageport folder in Google Drive. Returns the created note (including its new id). Set a status to add it to the task board.",
          properties =
            buildJsonObject {
              put("title", stringProp("Note title (required). Also used for the Markdown file name."))
              put("body", stringProp("Markdown body."))
              put("folder", stringProp("Folder path relative to Pageport, e.g. 'Work/2026'. Empty or omitted for the root."))
              put("tags", stringArrayProp("Tags (without #)."))
              put("status", statusProp())
            },
          required = listOf("title"),
        )
      )
      add(
        tool(
          name = "update_note",
          description = "Update an existing note by id. Only the provided fields change; other fields (title, body, folder, tags, status) are kept. Returns the updated note.",
          properties =
            buildJsonObject {
              put("id", stringProp("Note id (required)."))
              put("title", stringProp("New title. The Drive file is renamed to match."))
              put("body", stringProp("New Markdown body."))
              put("folder", stringProp("Move the note to this folder (empty string moves it to the Pageport root)."))
              put("tags", stringArrayProp("Replace all tags (without #)."))
              put("status", statusProp())
            },
          required = listOf("id"),
        )
      )
      add(
        tool(
          name = "list_folders",
          description = "List all folder paths that exist under the Pageport folder in Google Drive.",
        )
      )
    }

  private fun tool(
    name: String,
    description: String,
    properties: JsonObject = JsonObject(emptyMap()),
    required: List<String> = emptyList(),
  ): JsonObject =
    buildJsonObject {
      put("name", name)
      put("description", description)
      put(
        "inputSchema",
        buildJsonObject {
          put("type", "object")
          put("properties", properties)
          if (required.isNotEmpty()) {
            put("required", buildJsonArray { required.forEach { add(it) } })
          }
        },
      )
    }

  private fun stringProp(description: String): JsonObject =
    buildJsonObject {
      put("type", "string")
      put("description", description)
    }

  private fun intProp(description: String): JsonObject =
    buildJsonObject {
      put("type", "integer")
      put("description", description)
    }

  private fun stringArrayProp(description: String): JsonObject =
    buildJsonObject {
      put("type", "array")
      put("description", description)
      put("items", buildJsonObject { put("type", "string") })
    }

  private fun statusProp(): JsonObject =
    buildJsonObject {
      put("type", "string")
      put("description", "Task status; use an empty string to remove the task status.")
      put(
        "enum",
        buildJsonArray {
          TaskStatus.ALL.forEach { add(it) }
          add("")
        },
      )
    }

  private fun okResponse(id: JsonElement?, result: JsonObject): JsonObject =
    buildJsonObject {
      put("jsonrpc", "2.0")
      if (id == null) put("id", JsonNull) else put("id", id)
      put("result", result)
    }

  private fun errorResponse(id: JsonElement?, code: Int, message: String): JsonObject =
    buildJsonObject {
      put("jsonrpc", "2.0")
      if (id == null) put("id", JsonNull) else put("id", id)
      put(
        "error",
        buildJsonObject {
          put("code", code)
          put("message", message)
        },
      )
    }

  private fun JsonObject.str(name: String): String? {
    val element = this[name] ?: return null
    if (element is JsonNull) return null
    return (element as? JsonPrimitive)?.content ?: element.toString()
  }

  private fun JsonObject.requireStr(name: String): String =
    str(name)?.takeIf { it.isNotBlank() } ?: throw NoteToolException("Missing required argument: $name")

  private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.content?.toIntOrNull()

  private fun JsonObject.stringList(name: String): List<String>? {
    val element = this[name] ?: return null
    if (element is JsonNull) return null
    val array = element as? JsonArray ?: return null
    return array.mapNotNull { (it as? JsonPrimitive)?.content }
  }

  companion object {
    const val SERVER_VERSION = "1.1.3"
    const val DEFAULT_PROTOCOL_VERSION = "2024-11-05"
    val SUPPORTED_PROTOCOL_VERSIONS = listOf("2024-11-05", "2025-03-26", "2025-06-18")
  }
}
