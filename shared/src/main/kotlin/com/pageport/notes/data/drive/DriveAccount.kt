package com.pageport.notes.data.drive

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Reads basic information about the connected Google account. */
object DriveAccount {
  private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

  private val aboutUrl =
    "https://www.googleapis.com/drive/v3/about"
      .toHttpUrl()
      .newBuilder()
      .addQueryParameter("fields", "user(emailAddress,displayName)")
      .build()

  /** Best effort: returns null when it cannot be read. */
  suspend fun fetchEmail(token: String, client: OkHttpClient = GoogleDriveRemoteStore.defaultClient()): String? =
    withContext(Dispatchers.IO) {
      try {
        val request = Request.Builder().url(aboutUrl).header("Authorization", "Bearer $token").get().build()
        client.newCall(request).execute().use { response ->
          if (!response.isSuccessful) return@withContext null
          val body = response.body?.string().orEmpty()
          return@withContext JSON.parseToJsonElement(body).jsonObject["user"]?.jsonObject?.get("emailAddress")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
      } catch (_: IOException) {
        null
      } catch (_: Exception) {
        null
      }
    }
}
