package com.pageport.notes.mcp

import com.pageport.notes.data.drive.GoogleDriveRemoteStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

private data class CliArgs(
  val showHelp: Boolean = false,
  val showVersion: Boolean = false,
  val profile: String? = null,
  val dataDir: String? = null,
)

fun main(args: Array<String>) {
  val cli = parseArgs(args)
  if (cli.showHelp) {
    printUsage()
    return
  }
  if (cli.showVersion) {
    println("pageport-mcp ${McpServer.SERVER_VERSION}")
    return
  }

  val env = System.getenv().toMutableMap()
  cli.dataDir?.let { env["PAGEPORT_DATA_DIR"] = it }
  cli.profile?.let { env["PAGEPORT_PROFILE"] = it }

  val profileDir = PageportDesktop.resolveProfileDir(env)
  val auth = PageportAuth(profileDir, env)
  val tools = NoteTools(remoteFactory = { GoogleDriveRemoteStore(tokenProvider = { force -> auth.accessToken(force) }) })
  val server = McpServer(tools)
  System.err.println(
    "Pageport MCP server ${McpServer.SERVER_VERSION} · profile dir: $profileDir" +
      (auth.accountEmail()?.let { " · account: $it" } ?: " · account: not connected")
  )

  val json = Json { ignoreUnknownKeys = true; isLenient = true }
  runBlocking {
    while (true) {
      val line = readlnOrNull() ?: break
      if (line.isBlank()) continue
      val response =
        try {
          server.handle(json.parseToJsonElement(line).jsonObject)
        } catch (e: Exception) {
          buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", JsonNull)
            put(
              "error",
              buildJsonObject {
                put("code", -32700)
                put("message", "Parse error: ${e.message ?: "invalid JSON"}")
              },
            )
          }
        }
      if (response != null) {
        println(response.toString())
        System.out.flush()
      }
    }
  }
}

private fun parseArgs(args: Array<String>): CliArgs {
  var showHelp = false
  var showVersion = false
  var profile: String? = null
  var dataDir: String? = null
  var i = 0
  while (i < args.size) {
    when (args[i]) {
      "-h", "--help" -> showHelp = true
      "-v", "--version" -> showVersion = true
      "--profile" -> {
        profile = args.getOrNull(i + 1)?.takeIf { it.isNotBlank() }
        i++
      }
      "--data-dir" -> {
        dataDir = args.getOrNull(i + 1)?.takeIf { it.isNotBlank() }
        i++
      }
    }
    i++
  }
  return CliArgs(showHelp, showVersion, profile, dataDir)
}

private fun printUsage() {
  println(
    """
    pageport-mcp ${McpServer.SERVER_VERSION} - MCP server for Pageport notes in Google Drive.

    Usage (normally launched by your MCP client):
      java -jar pageport-mcp-${McpServer.SERVER_VERSION}.jar [options]

    Options:
      --profile <id|name>   Desktop profile to use (default: active profile in Pageport desktop)
      --data-dir <path>     Pageport data dir (default: %APPDATA%\Pageport or ~/.config/Pageport)
      -v, --version         Print version
      -h, --help            Show this help

    Environment variables (override profile settings):
      PAGEPORT_PROFILE, PAGEPORT_DATA_DIR
      PAGEPORT_CLIENT_ID, PAGEPORT_CLIENT_SECRET, PAGEPORT_REFRESH_TOKEN

    The server speaks MCP over stdio (JSON-RPC 2.0, newline-delimited). It reuses the OAuth
    client and refresh token of the connected Pageport desktop profile, so sign in there once.
    """.trimIndent()
  )
}
