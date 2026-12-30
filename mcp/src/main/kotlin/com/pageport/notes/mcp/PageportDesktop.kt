package com.pageport.notes.mcp

import com.pageport.notes.data.auth.BrowserLauncher
import com.pageport.notes.data.auth.LoopbackOAuth
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties

/**
 * Resolves the Pageport desktop profile the MCP server should use. It reads the same data
 * directory and `profiles.properties` as the desktop app so the user does not need to sign in
 * again: whatever active profile is connected in Pageport desktop (or the profile selected with
 * `PAGEPORT_PROFILE`) provides the OAuth client and refresh token.
 */
object PageportDesktop {
  const val DEFAULT_PROFILE_ID = "default"

  fun dataDir(): Path {
    val os = System.getProperty("os.name").lowercase()
    val base =
      when {
        os.contains("win") ->
          System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: Paths.get(System.getProperty("user.home"), "AppData", "Roaming")
        os.contains("mac") -> Paths.get(System.getProperty("user.home"), "Library", "Application Support")
        else ->
          System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: Paths.get(System.getProperty("user.home"), ".config")
      }
    return base.resolve("Pageport")
  }

  fun profileDirFor(dataDir: Path, profileId: String): Path =
    if (profileId == DEFAULT_PROFILE_ID) dataDir else dataDir.resolve("profiles").resolve(profileId)

  fun resolveProfileDir(
    env: Map<String, String> = System.getenv(),
    defaultDataDir: Path = dataDir(),
  ): Path {
    val dataDir =
      env["PAGEPORT_DATA_DIR"]?.trim()?.takeIf { it.isNotEmpty() }?.let { Paths.get(it) } ?: defaultDataDir
    val profiles = readProperties(dataDir.resolve("profiles.properties"))
    val ids =
      profiles.getProperty("order").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        .ifEmpty { listOf(DEFAULT_PROFILE_ID) }
    fun nameOf(id: String) = profiles.getProperty("name.$id")?.takeIf { it.isNotBlank() } ?: id

    val requested = env["PAGEPORT_PROFILE"]?.trim()?.takeIf { it.isNotEmpty() }
    val id =
      when {
        requested == null -> profiles.getProperty("active")?.takeIf { it in ids } ?: ids.first()
        requested in ids -> requested
        else -> ids.firstOrNull { nameOf(it).equals(requested, ignoreCase = true) } ?: requested
      }
    return profileDirFor(dataDir, id)
  }

  fun readSettings(profileDir: Path): Map<String, String> {
    val props = readProperties(profileDir.resolve("settings.properties"))
    return props.stringPropertyNames().associateWith { props.getProperty(it) }
  }

  private fun readProperties(file: Path): Properties {
    val props = Properties()
    if (Files.exists(file)) {
      runCatching { Files.newInputStream(file).use { props.load(it) } }
    }
    return props
  }
}

/** Provides Google access tokens using the refresh token stored by Pageport desktop. */
class PageportAuth(
  private val profileDir: Path,
  private val env: Map<String, String> = System.getenv(),
  private val oauth: LoopbackOAuth = LoopbackOAuth(noInteractiveBrowser()),
) {
  private data class Cached(val token: String, val expiresAt: Long)

  @Volatile private var cached: Cached? = null

  private fun credentials(): Triple<String, String, String>? {
    val settings = PageportDesktop.readSettings(profileDir)
    val id = env["PAGEPORT_CLIENT_ID"]?.takeIf { it.isNotBlank() } ?: settings["oauth.clientId"]
    val secret = env["PAGEPORT_CLIENT_SECRET"]?.takeIf { it.isNotBlank() } ?: settings["oauth.clientSecret"]
    val refresh = env["PAGEPORT_REFRESH_TOKEN"]?.takeIf { it.isNotBlank() } ?: settings["oauth.refreshToken"]
    return if (!id.isNullOrBlank() && !secret.isNullOrBlank() && !refresh.isNullOrBlank()) {
      Triple(id, secret, refresh)
    } else {
      null
    }
  }

  /** Returns a fresh access token or null when the profile has not been connected yet. */
  suspend fun accessToken(forceRefresh: Boolean = false): String? {
    val now = System.currentTimeMillis()
    val current = cached
    if (!forceRefresh && current != null && now < current.expiresAt) return current.token
    cached = null
    val (id, secret, refresh) = credentials() ?: return null
    val tokens = oauth.refresh(id, secret, refresh) ?: return null
    val ttl = (tokens.expiresInSeconds - 60).coerceAtLeast(60) * 1000L
    cached = Cached(tokens.accessToken, now + ttl)
    return tokens.accessToken
  }

  fun accountEmail(): String? = PageportDesktop.readSettings(profileDir)["account.email"]

  fun profileDir(): Path = profileDir

  private companion object {
    fun noInteractiveBrowser(): BrowserLauncher =
      BrowserLauncher {
        throw IllegalStateException(
          "Interactive Google sign-in is not available from the MCP server. Sign in once in Pageport desktop " +
            "(or provide PAGEPORT_CLIENT_ID, PAGEPORT_CLIENT_SECRET and PAGEPORT_REFRESH_TOKEN)."
        )
      }
  }
}
