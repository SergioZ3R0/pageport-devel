package com.pageport.notes.core

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** A downloadable file attached to a GitHub release. */
data class UpdateAsset(
  val name: String,
  val downloadUrl: String,
  val size: Long = 0L,
)

/** Latest GitHub release of Pageport, if a newer version than the installed one exists. */
data class AvailableUpdate(
  /** Normalized version, e.g. "0.11.0". */
  val version: String,
  /** Original release tag, e.g. "v0.11.0". */
  val tagName: String,
  val releaseName: String?,
  val releaseUrl: String,
  val assets: List<UpdateAsset> = emptyList(),
)

/** Result of checking GitHub: [latest] is the newest published release (if reachable). */
data class UpdateCheck(val latest: AvailableUpdate? = null, val failed: Boolean = false) {
  /** Returns the release only when it is newer than [currentVersion]. */
  fun availableUpdate(currentVersion: String): AvailableUpdate? =
    latest?.takeIf { UpdateChecker.compareVersions(it.tagName, currentVersion) > 0 }
}

/**
 * Checks the project's public GitHub releases for a newer version.
 *
 * Uses the public GitHub releases API of the repository. If the request fails (offline, rate
 * limit, repository not public...) the check fails silently ([UpdateCheck.failed] = true).
 */
class UpdateChecker(
  private val client: OkHttpClient = defaultClient(),
  private val repo: String = DEFAULT_REPO,
) {
  suspend fun check(currentVersion: String): UpdateCheck =
    withContext(Dispatchers.IO) {
      try {
        val request =
          Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Pageport")
            .build()
        client.newCall(request).execute().use { response ->
          if (!response.isSuccessful) return@withContext UpdateCheck(failed = true)
          val update = parseReleaseJson(response.body?.string().orEmpty())
          if (update == null) UpdateCheck(failed = true) else UpdateCheck(update)
        }
      } catch (_: Exception) {
        UpdateCheck(failed = true)
      }
    }

  companion object {
    const val DEFAULT_REPO = "SergioZ3R0/pageport-devel"
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Parses the subset of a GitHub release JSON needed for update prompts. */
    fun parseReleaseJson(json: String): AvailableUpdate? {
      val obj = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
      val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val url = obj["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      if (tag.isEmpty() || url.isEmpty()) return null
      val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
      val assets =
        runCatching {
          obj["assets"]?.jsonArray.orEmpty().mapNotNull { element ->
            val asset = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val assetName = asset["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val downloadUrl = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (assetName.isEmpty() || downloadUrl.isEmpty()) return@mapNotNull null
            val size = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            UpdateAsset(assetName, downloadUrl, size)
          }
        }.getOrElse { emptyList() }
      return AvailableUpdate(
        version = normalizeVersion(tag),
        tagName = tag,
        releaseName = name,
        releaseUrl = url,
        assets = assets,
      )
    }

    /** "v0.11.0" -> "0.11.0"; drops pre-release/build suffixes used only for display. */
    fun normalizeVersion(raw: String): String =
      raw.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+').trim()

    private fun parts(raw: String): List<Int> =
      normalizeVersion(raw).split('.').map { it.trim().toIntOrNull() ?: 0 }

    /** Numeric dotted comparison: negative if [a] is older than [b], 0 if equal, positive if newer. */
    fun compareVersions(a: String, b: String): Int {
      val left = parts(a)
      val right = parts(b)
      val size = maxOf(left.size, right.size)
      for (i in 0 until size) {
        val l = left.getOrElse(i) { 0 }
        val r = right.getOrElse(i) { 0 }
        if (l != r) return l.compareTo(r)
      }
      return 0
    }

    /**
     * Whether to show the update prompt: the release must be newer than the current version and
     * the user must not have dismissed this exact release before. A later release shows again.
     */
    fun shouldOfferUpdate(latestVersion: String, currentVersion: String, skippedVersion: String?): Boolean {
      if (compareVersions(latestVersion, currentVersion) <= 0) return false
      val skipped = normalizeVersion(skippedVersion.orEmpty())
      return skipped.isEmpty() || skipped != normalizeVersion(latestVersion)
    }

    /** Picks the Android APK asset for stable or devel builds. */
    fun apkAsset(update: AvailableUpdate, devel: Boolean): UpdateAsset? {
      val apks = update.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
      if (apks.isEmpty()) return null
      val develApk = apks.firstOrNull { it.name.contains("devel", ignoreCase = true) }
      val stableApk = apks.firstOrNull { !it.name.contains("devel", ignoreCase = true) }
      return if (devel) develApk ?: apks.first() else stableApk ?: apks.first()
    }

    fun defaultClient(): OkHttpClient =
      OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
  }
}
