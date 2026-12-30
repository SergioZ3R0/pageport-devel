package com.pageport.notes.data.drive

import com.pageport.notes.core.AuthRequiredException
import com.pageport.notes.core.PageportLog
import com.pageport.notes.core.RemoteNote
import com.pageport.notes.core.RemoteNoteStore
import com.pageport.notes.core.SyncException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Google Drive REST v3 implementation of [RemoteNoteStore] shared by Android and desktop.
 *
 * Layout in the user's Drive:
 *   My Drive/
 *     Pageport/                      <- root folder created by the app (appProperties.pageportRoot=true)
 *       lista-de-la-compra-550e8400.md
 *       Recetas/
 *         tarta-de-queso-1a2b3c4d.md
 *
 * Folders are plain Drive folders named after the local folder path segments. Each file
 * carries `appProperties.noteId` with the note UUID (only visible to this app), which is how
 * local notes and Drive files are matched even if the title or folder changes.
 * The app only uses the `drive.file` scope, so it can only see files and folders it created.
 */
class GoogleDriveRemoteStore(
  private val tokenProvider: suspend (forceRefresh: Boolean) -> String?,
  private val client: OkHttpClient = defaultClient(),
) : RemoteNoteStore {

  /** Folder path ("" = Pageport root, "Work/2026", ...) -> Drive folder id. */
  private val folderIds = mutableMapOf<String, String>()

  /** Drive file id -> id of the folder that contains it. */
  private val knownParents = mutableMapOf<String, String>()

  private var treeLoaded = false

  private class UnauthorizedException : Exception()

  override suspend fun listNotes(): List<RemoteNote> = withContext(Dispatchers.IO) {
    val rootId = rootFolderId()
    loadFolderTree(rootId)
    val result = ArrayList<RemoteNote>()
    for ((path, folderId) in folderIds.toList()) {
      var pageToken: String? = null
      do {
        val urlBuilder =
          FILES_URL.newBuilder()
            .addQueryParameter("q", "'$folderId' in parents and trashed = false")
            .addQueryParameter("fields", "nextPageToken,files(id,name,modifiedTime,mimeType,appProperties)")
            .addQueryParameter("pageSize", "1000")
            .addQueryParameter("spaces", "drive")
        pageToken?.let { urlBuilder.addQueryParameter("pageToken", it) }
        val json = withAuth { token -> execute(getRequest(urlBuilder.build(), token)) }
        val obj = JSON.parseToJsonElement(json).jsonObject
        val files = obj["files"]?.jsonArray
        if (files != null) {
          for (element in files) {
            val file = element.jsonObject
            if (file.str("mimeType") == FOLDER_MIME) continue
            val fileId = file.str("id") ?: continue
            val noteId = file["appProperties"]?.jsonObject?.get("noteId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            knownParents[fileId] = folderId
            result +=
              RemoteNote(
                id = fileId,
                name = file.str("name").orEmpty(),
                modifiedAt = parseTime(file.str("modifiedTime")),
                noteId = noteId,
                folder = path,
              )
          }
        }
        pageToken = obj.str("nextPageToken")?.takeIf { it.isNotBlank() }
      } while (pageToken != null)
    }
    result
  }

  override suspend fun download(fileId: String): String = withContext(Dispatchers.IO) {
    val url = FILES_URL.newBuilder().addPathSegment(fileId).addQueryParameter("alt", "media").build()
    withAuth { token -> execute(getRequest(url, token)) }
  }

  override suspend fun create(name: String, markdown: String, noteId: String, folder: String): RemoteNote =
    withContext(Dispatchers.IO) {
      val normalized = normalizeFolder(folder)
      val parentId = ensureFolderPath(normalized)
      val metadata =
        buildJsonObject {
          put("name", name)
          putJsonArray("parents") { add(parentId) }
          put("mimeType", MARKDOWN_MIME)
          putJsonObject("appProperties") { put("noteId", noteId) }
        }.toString()
      val url =
        UPLOAD_URL.newBuilder()
          .addQueryParameter("uploadType", "multipart")
          .addQueryParameter("fields", RESULT_FIELDS)
          .build()
      val json = withAuth { token -> execute(multipartRequest(token, "POST", url.toString(), metadata, markdown)) }
      val note = parseNote(json, noteId).copy(folder = normalized)
      knownParents[note.id] = parentId
      note
    }

  override suspend fun update(fileId: String, name: String, markdown: String, noteId: String, folder: String): RemoteNote =
    withContext(Dispatchers.IO) {
      val normalized = normalizeFolder(folder)
      val newParent = ensureFolderPath(normalized)
      val oldParent = knownParents[fileId] ?: fetchParentFolderId(fileId)
      val metadata =
        buildJsonObject {
          put("name", name)
          putJsonObject("appProperties") { put("noteId", noteId) }
        }.toString()
      val urlBuilder =
        UPLOAD_URL.newBuilder()
          .addPathSegment(fileId)
          .addQueryParameter("uploadType", "multipart")
          .addQueryParameter("fields", RESULT_FIELDS)
      if (oldParent != null && oldParent != newParent) {
        // Moving between folders: reparent the file in the same request.
        urlBuilder.addQueryParameter("addParents", newParent).addQueryParameter("removeParents", oldParent)
      }
      val json = withAuth { token -> execute(multipartRequest(token, "PATCH", urlBuilder.build().toString(), metadata, markdown)) }
      knownParents[fileId] = newParent
      parseNote(json, noteId).copy(folder = normalized)
    }

  override suspend fun trash(fileId: String) {
    withContext(Dispatchers.IO) {
      val url = FILES_URL.newBuilder().addPathSegment(fileId).addQueryParameter("fields", "id").build()
      val body = buildJsonObject { put("trashed", true) }.toString()
      withAuth { token -> execute(jsonRequest(url.toString(), token, "PATCH", body)) }
    }
  }

  override suspend fun listFolders(): List<String> =
    withContext(Dispatchers.IO) {
      val rootId = rootFolderId()
      loadFolderTree(rootId)
      folderIds.keys.filter { it.isNotEmpty() }.sorted()
    }

  override suspend fun ensureFolder(folder: String) {
    withContext(Dispatchers.IO) { ensureFolderPath(folder) }
  }

  override suspend fun trashFolder(folder: String) {
    withContext(Dispatchers.IO) {
      val normalized = normalizeFolder(folder)
      if (normalized.isEmpty()) return@withContext
      val rootId = rootFolderId()
      loadFolderTree(rootId)
      val id = folderIds[normalized] ?: return@withContext
      val url = FILES_URL.newBuilder().addPathSegment(id).addQueryParameter("fields", "id").build()
      val body = buildJsonObject { put("trashed", true) }.toString()
      withAuth { token -> execute(jsonRequest(url.toString(), token, "PATCH", body)) }
      val prefix = "$normalized/"
      folderIds.keys.filter { it == normalized || it.startsWith(prefix) }.forEach { folderIds.remove(it) }
      PageportLog.log("Drive", "folder trashed: $normalized (id=${id.take(8)})")
    }
  }

  override suspend fun moveFolder(oldPath: String, newPath: String): Boolean =
    withContext(Dispatchers.IO) {
      val old = normalizeFolder(oldPath)
      val new = normalizeFolder(newPath)
      if (old.isEmpty() || new.isEmpty() || old == new) return@withContext false
      val rootId = rootFolderId()
      loadFolderTree(rootId)
      val folderId = folderIds[old] ?: return@withContext false
      // Drive allows duplicate folder names, which would make path lookups ambiguous: treat an
      // already existing destination as "cannot move here" and let the caller fall back.
      if (folderIds.containsKey(new)) return@withContext false
      val oldParentPath = old.substringBeforeLast('/', "")
      val newParentPath = new.substringBeforeLast('/', "")
      val oldParentId = folderIds[oldParentPath] ?: return@withContext false
      val newParentId = ensureFolderPath(newParentPath)
      val newName = new.substringAfterLast('/')
      val metadata = buildJsonObject { put("name", newName) }.toString()
      val urlBuilder =
        FILES_URL.newBuilder()
          .addPathSegment(folderId)
          .addQueryParameter("fields", "id")
      if (oldParentId != newParentId) {
        urlBuilder.addQueryParameter("addParents", newParentId).addQueryParameter("removeParents", oldParentId)
      }
      withAuth { token -> execute(jsonRequest(urlBuilder.build().toString(), token, "PATCH", metadata)) }
      // Paths changed: force a tree reload on the next call. File->folder ids stay valid because
      // moving a folder keeps its Drive id (and the ids of its descendants).
      treeLoaded = false
      folderIds.clear()
      PageportLog.log("Drive", "folder moved: $old -> $new (id=${folderId.take(8)})")
      true
    }

  // ---- Folders -------------------------------------------------------------------------

  private suspend fun rootFolderId(): String {
    folderIds[""]?.let { return it }
    val id = withAuth { token -> findOrCreateRootFolder(token) }
    folderIds[""] = id
    return id
  }

  private fun findOrCreateRootFolder(token: String): String {
    val query =
      "name = 'Pageport' and mimeType = '$FOLDER_MIME' and trashed = false " +
        "and appProperties has { key='pageportRoot' and value='true' }"
    val url =
      FILES_URL.newBuilder()
        .addQueryParameter("q", query)
        .addQueryParameter("spaces", "drive")
        .addQueryParameter("fields", "files(id,name)")
        .addQueryParameter("pageSize", "10")
        .build()
    val files = parseObject(execute(getRequest(url, token)))["files"]?.jsonArray
    if (files != null && files.isNotEmpty()) return files.first().jsonObject.str("id") ?: ""
    val metadata =
      buildJsonObject {
        put("name", "Pageport")
        put("mimeType", FOLDER_MIME)
        putJsonArray("parents") { add("root") }
        putJsonObject("appProperties") { put("pageportRoot", "true") }
      }.toString()
    val created = execute(jsonRequest(FILES_URL.toString(), token, "POST", metadata))
    return parseObject(created).str("id") ?: throw SyncException("Google Drive returned a folder without id")
  }

  /** Discovers all folders under the root (breadth first) and fills [folderIds]. */
  private suspend fun loadFolderTree(rootId: String) {
    if (treeLoaded) return
    folderIds.clear()
    folderIds[""] = rootId
    val queue = ArrayDeque<Pair<String, String>>() // (folder id, folder path)
    queue.add(rootId to "")
    while (queue.isNotEmpty()) {
      val (parentId, parentPath) = queue.removeFirst()
      var pageToken: String? = null
      do {
        val urlBuilder =
          FILES_URL.newBuilder()
            .addQueryParameter("q", "'$parentId' in parents and mimeType = '$FOLDER_MIME' and trashed = false")
            .addQueryParameter("fields", "nextPageToken,files(id,name)")
            .addQueryParameter("pageSize", "1000")
            .addQueryParameter("spaces", "drive")
        pageToken?.let { urlBuilder.addQueryParameter("pageToken", it) }
        val json = withAuth { token -> execute(getRequest(urlBuilder.build(), token)) }
        val obj = parseObject(json)
        val files = obj["files"]?.jsonArray
        if (files != null) {
          for (element in files) {
            val folder = element.jsonObject
            val name = folder.str("name").orEmpty()
            if (name.isBlank()) continue
            val childPath = if (parentPath.isEmpty()) name else "$parentPath/$name"
            if (folderIds.containsKey(childPath)) continue
            val childId = folder.str("id") ?: continue
            folderIds[childPath] = childId
            queue.add(childId to childPath)
          }
        }
        pageToken = obj.str("nextPageToken")?.takeIf { it.isNotBlank() }
      } while (pageToken != null)
    }
    treeLoaded = true
  }

  /** Returns the Drive id of the folder for [folder], creating the chain if needed. */
  private suspend fun ensureFolderPath(folder: String): String {
    val normalized = normalizeFolder(folder)
    if (normalized.isEmpty()) return rootFolderId()
    folderIds[normalized]?.let { return it }
    val parentPath = normalized.substringBeforeLast('/', "")
    val name = normalized.substringAfterLast('/')
    val parentId = ensureFolderPath(parentPath)
    val query =
      "name = '${escapeQuery(name)}' and mimeType = '$FOLDER_MIME' and trashed = false and '$parentId' in parents"
    val url =
      FILES_URL.newBuilder()
        .addQueryParameter("q", query)
        .addQueryParameter("spaces", "drive")
        .addQueryParameter("fields", "files(id,name)")
        .addQueryParameter("pageSize", "10")
        .build()
    val files = parseObject(withAuth { token -> execute(getRequest(url, token)) })["files"]?.jsonArray
    val id =
      if (files != null && files.isNotEmpty()) {
        files.first().jsonObject.str("id") ?: ""
      } else {
        val metadata =
          buildJsonObject {
            put("name", name)
            put("mimeType", FOLDER_MIME)
            putJsonArray("parents") { add(parentId) }
          }.toString()
        val created = withAuth { token -> execute(jsonRequest(FILES_URL.toString(), token, "POST", metadata)) }
        parseObject(created).str("id") ?: ""
      }
    folderIds[normalized] = id
    return id
  }

  private suspend fun fetchParentFolderId(fileId: String): String? {
    val url = FILES_URL.newBuilder().addPathSegment(fileId).addQueryParameter("fields", "parents").build()
    return try {
      val json = withAuth { token -> execute(getRequest(url, token)) }
      parseObject(json)["parents"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    } catch (e: SyncException) {
      null
    }
  }

  // ---- Plumbing ------------------------------------------------------------------------

  private suspend fun <T> withAuth(block: (String) -> T): T {
    val token = tokenProvider(false) ?: throw AuthRequiredException()
    return try {
      block(token)
    } catch (_: UnauthorizedException) {
      val fresh = tokenProvider(true) ?: throw AuthRequiredException()
      try {
        block(fresh)
      } catch (_: UnauthorizedException) {
        throw AuthRequiredException("Google no longer authorizes Drive access")
      }
    }
  }

  private fun getRequest(url: HttpUrl, token: String): Request =
    Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()

  private fun jsonRequest(url: String, token: String, method: String, json: String): Request =
    Request.Builder()
      .url(url)
      .header("Authorization", "Bearer $token")
      .method(method, json.toRequestBody(JSON_MEDIA))
      .build()

  private fun multipartRequest(token: String, method: String, url: String, metadataJson: String, markdown: String): Request {
    val boundary = "pageport-" + UUID.randomUUID().toString().replace("-", "")
    val payload =
      buildString {
          append("--").append(boundary).append("\r\n")
          append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
          append(metadataJson).append("\r\n")
          append("--").append(boundary).append("\r\n")
          append("Content-Type: text/markdown; charset=UTF-8\r\n\r\n")
          append(markdown).append("\r\n")
          append("--").append(boundary).append("--\r\n")
        }
        .toByteArray(Charsets.UTF_8)
    return Request.Builder()
      .url(url)
      .header("Authorization", "Bearer $token")
      .method(method, payload.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
      .build()
  }

  private fun execute(request: Request): String {
    client.newCall(request).execute().use { response ->
      val text = response.body?.string().orEmpty()
      if (response.code == 401) throw UnauthorizedException()
      if (!response.isSuccessful) {
        val detail =
          runCatching {
            parseObject(text)["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
          }.getOrNull()
        throw SyncException("Google Drive returned HTTP ${response.code}" + if (!detail.isNullOrBlank()) ": $detail" else "")
      }
      return text
    }
  }

  private fun parseNote(json: String, fallbackNoteId: String): RemoteNote {
    val obj = parseObject(json)
    val noteId = obj["appProperties"]?.jsonObject?.get("noteId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackNoteId
    return RemoteNote(
      id = obj.str("id") ?: "",
      name = obj.str("name").orEmpty(),
      modifiedAt = parseTime(obj.str("modifiedTime")),
      noteId = noteId,
    )
  }

  private fun parseObject(text: String): JsonObject = JSON.parseToJsonElement(text).jsonObject

  private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

  private fun parseTime(value: String?): Long =
    try {
      value?.let { Instant.parse(it).toEpochMilli() }
    } catch (_: Exception) {
      0L
    } ?: 0L

  private fun normalizeFolder(path: String): String =
    path.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")

  private fun escapeQuery(value: String): String = value.replace("\\", "\\\\").replace("'", "\\'")

  companion object {
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val FOLDER_MIME = "application/vnd.google-apps.folder"
    private const val MARKDOWN_MIME = "text/markdown"
    private const val RESULT_FIELDS = "id,name,modifiedTime,appProperties"
    private val FILES_URL: HttpUrl = "https://www.googleapis.com/drive/v3/files".toHttpUrl()
    private val UPLOAD_URL: HttpUrl = "https://www.googleapis.com/upload/drive/v3/files".toHttpUrl()
    private val JSON_MEDIA = "application/json; charset=UTF-8".toMediaType()

    fun defaultClient(): OkHttpClient =
      OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
  }
}
