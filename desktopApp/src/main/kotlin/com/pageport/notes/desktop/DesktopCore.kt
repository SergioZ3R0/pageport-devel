package com.pageport.notes.desktop

import com.pageport.notes.core.AuthRequiredException
import com.pageport.notes.core.PageportLog
import com.pageport.notes.core.SyncEngine
import com.pageport.notes.core.SyncException
import com.pageport.notes.core.SyncSummary
import com.pageport.notes.data.auth.BrowserLauncher
import com.pageport.notes.data.auth.LoopbackOAuth
import com.pageport.notes.data.auth.OAuthError
import com.pageport.notes.data.drive.DriveAccount
import com.pageport.notes.data.drive.GoogleDriveRemoteStore
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Settings stored in `<data dir>/settings.properties` (client credentials, refresh token, account). */
class DesktopSettings(file: Path) {
  private val file: Path = file
  private val props = Properties()

  init {
    if (Files.exists(file)) {
      Files.newInputStream(file).use { props.load(it) }
    }
  }

  private fun save() {
    file.parent?.let { Files.createDirectories(it) }
    Files.newOutputStream(file).use { props.store(it, "Pageport settings") }
  }

  private fun setOrRemove(key: String, value: String?) {
    if (value == null) props.remove(key) else props.setProperty(key, value)
    save()
  }

  var oauthClientId: String?
    get() = props.getProperty("oauth.clientId")
    set(value) = setOrRemove("oauth.clientId", value)

  var oauthClientSecret: String?
    get() = props.getProperty("oauth.clientSecret")
    set(value) = setOrRemove("oauth.clientSecret", value)

  var oauthRefreshToken: String?
    get() = props.getProperty("oauth.refreshToken")
    set(value) = setOrRemove("oauth.refreshToken", value)

  var accountEmail: String?
    get() = props.getProperty("account.email")
    set(value) = setOrRemove("account.email", value)

  var driveConnected: Boolean
    get() = props.getProperty("drive.connected") == "true"
    set(value) {
      props.setProperty("drive.connected", value.toString())
      save()
    }

  var lastSyncAt: Long
    get() = props.getProperty("sync.lastAt")?.toLongOrNull() ?: 0L
    set(value) {
      props.setProperty("sync.lastAt", value.toString())
      save()
    }

  /** Path of the "Local docs folder" bridge (null = disabled). */
  var localFolder: String?
    get() = props.getProperty("local.folder")
    set(value) = setOrRemove("local.folder", value)

  /**
   * Pageport folder the local docs folder maps to ("" = the Pageport root, which is also what
   * installs created before this setting existed keep using).
   */
  var localFolderTarget: String
    get() = props.getProperty("local.folderTarget").orEmpty()
    set(value) {
      props.setProperty("local.folderTarget", value)
      save()
    }
}

/** Best effort detection of the OS light/dark preference (Windows registry, macOS defaults, GNOME). */
fun systemPrefersDark(): Boolean =
  try {
    val os = System.getProperty("os.name").lowercase()
    val command =
      when {
        os.contains("win") ->
          listOf("reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme")
        os.contains("mac") -> listOf("defaults", "read", "-g", "AppleInterfaceStyle")
        else -> listOf("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")
      }
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    process.waitFor()
    when {
      os.contains("win") -> output.contains("0x0")
      os.contains("mac") -> output.contains("Dark", ignoreCase = true)
      else -> output.contains("dark", ignoreCase = true)
    }
  } catch (_: Exception) {
    false
  }

/** Bring-your-own OAuth client (Desktop app client) with the shared loopback + PKCE flow. */
class DesktopAuth(private val settings: DesktopSettings, private val oauth: LoopbackOAuth) {
  private data class Access(val token: String, val expiresAt: Long)

  @Volatile private var access: Access? = null

  data class Result(val ok: Boolean, val message: String? = null)

  fun hasClient(): Boolean = !settings.oauthClientId.isNullOrBlank() && !settings.oauthClientSecret.isNullOrBlank()

  fun usesByo(): Boolean = hasClient() && !settings.oauthRefreshToken.isNullOrBlank()

  suspend fun signIn(clientIdRaw: String, clientSecretRaw: String): Result {
    val id = LoopbackOAuth.sanitizeCredential(clientIdRaw)
    val secret = LoopbackOAuth.sanitizeCredential(clientSecretRaw)
    if (!LoopbackOAuth.isValidClientId(id)) return Result(false, errorMessage(OAuthError.INVALID_CLIENT_ID_FORMAT))
    if (secret.isEmpty()) return Result(false, errorMessage(OAuthError.INVALID_CLIENT))
    var result = oauth.authorize(id, secret)
    if (result is LoopbackOAuth.Result.Deferred) {
      // Desktop apps are in the foreground while the browser opens; retry the exchange right away.
      result = oauth.completeExchange(result.pending)
    }
    return when (result) {
      is LoopbackOAuth.Result.Success -> {
        applyTokens(id, secret, result.tokens)
        Result(true)
      }
      is LoopbackOAuth.Result.Failure -> Result(false, errorMessage(result.error, result.detail))
      is LoopbackOAuth.Result.Deferred -> Result(false, errorMessage(OAuthError.NETWORK))
    }
  }

  private fun applyTokens(id: String, secret: String, tokens: LoopbackOAuth.Tokens) {
    settings.oauthClientId = id
    settings.oauthClientSecret = secret
    val refresh = tokens.refreshToken ?: settings.oauthRefreshToken
    settings.oauthRefreshToken = refresh
    access = Access(tokens.accessToken, System.currentTimeMillis() + ttlMillis(tokens.expiresInSeconds))
    settings.driveConnected = true
    PageportLog.log("Auth", "BYO OAuth sign-in succeeded (refreshToken=${if (refresh.isNullOrBlank()) "missing" else "present"})")
  }

  suspend fun accessToken(forceRefresh: Boolean): String? {
    val cached = access
    if (!forceRefresh && cached != null && System.currentTimeMillis() < cached.expiresAt) return cached.token
    access = null
    val id = settings.oauthClientId ?: return null
    val secret = settings.oauthClientSecret ?: return null
    val refresh = settings.oauthRefreshToken ?: return null
    val tokens = oauth.refresh(id, secret, refresh) ?: return null
    access = Access(tokens.accessToken, System.currentTimeMillis() + ttlMillis(tokens.expiresInSeconds))
    if (!tokens.refreshToken.isNullOrBlank()) settings.oauthRefreshToken = tokens.refreshToken
    PageportLog.log("Auth", "BYO access token refreshed")
    return tokens.accessToken
  }

  fun disconnect() {
    access = null
    settings.driveConnected = false
    settings.accountEmail = null
    settings.oauthRefreshToken = null
  }

  private fun ttlMillis(expiresInSeconds: Long): Long = (expiresInSeconds - 60).coerceAtLeast(60) * 1000L

  private fun errorMessage(error: OAuthError, detail: String? = null): String =
    when (error) {
      OAuthError.INVALID_CLIENT_ID_FORMAT ->
        "That Client ID doesn't look like a Google OAuth client ID. Copy the complete value from the Desktop client (it starts with the project number and ends with .apps.googleusercontent.com)."
      OAuthError.INVALID_CLIENT -> "Google rejected the Client ID or Client secret."
      OAuthError.INVALID_GRANT -> "The authorization expired or was revoked. Try signing in again."
      OAuthError.REDIRECT_URI_MISMATCH -> "The OAuth client must be of type “Desktop app”."
      OAuthError.ACCESS_DENIED -> "Access denied."
      OAuthError.TIMEOUT -> "Timed out waiting for the browser."
      OAuthError.STATE_MISMATCH -> "Invalid sign-in response. Please try again."
      OAuthError.CANCELLED -> "Sign-in cancelled."
      OAuthError.NETWORK -> "Could not reach Google. Check your internet connection and try again."
      OAuthError.NO_TOKEN -> "Google did not return an access token."
      OAuthError.GENERIC -> "Google rejected the request (${detail?.take(60) ?: "error"})."
    }
}

sealed interface DesktopSyncState {
  data object Idle : DesktopSyncState

  data object Syncing : DesktopSyncState

  data class Success(val summary: SyncSummary, val at: Long) : DesktopSyncState

  data class Error(val message: String) : DesktopSyncState
}

/** Serializes sync runs for the desktop client using the shared [SyncEngine]. */
class DesktopSyncManager(
  private val store: DesktopStore,
  private val settings: DesktopSettings,
  private val auth: DesktopAuth,
) {
  private val mutex = Mutex()
  private val _state = MutableStateFlow<DesktopSyncState>(DesktopSyncState.Idle)
  val state: StateFlow<DesktopSyncState> = _state

  suspend fun sync(): DesktopSyncState =
    mutex.withLock {
      if (!settings.driveConnected || !auth.usesByo()) {
        _state.value = DesktopSyncState.Error("Not connected to Google Drive")
        return _state.value
      }
      _state.value = DesktopSyncState.Syncing
      val result: DesktopSyncState =
        try {
          val remote = GoogleDriveRemoteStore(tokenProvider = { force -> auth.accessToken(force) })
          val summary = SyncEngine(local = store, remote = remote, logger = { message -> PageportLog.log("Sync", message) }).sync()
          val now = System.currentTimeMillis()
          settings.lastSyncAt = now
          if (settings.accountEmail.isNullOrBlank()) {
            auth.accessToken(false)?.let { token -> DriveAccount.fetchEmail(token) }?.let { email -> settings.accountEmail = email }
          }
          PageportLog.log("Sync", "OK $summary")
          DesktopSyncState.Success(summary, now)
        } catch (e: AuthRequiredException) {
          PageportLog.log("Sync", "needs authorization: ${e.message}")
          DesktopSyncState.Error("Google Drive access expired. Sign in again from Google Cloud OAuth setup.")
        } catch (e: IOException) {
          PageportLog.log("Sync", "network error: ${e.message}")
          DesktopSyncState.Error("No connection to Google Drive")
        } catch (e: SyncException) {
          PageportLog.log("Sync", "error: ${e.message}")
          DesktopSyncState.Error(e.message ?: "Sync error")
        } catch (e: CancellationException) {
          _state.value = DesktopSyncState.Idle
          throw e
        } catch (e: Exception) {
          PageportLog.log("Sync", "unexpected error: ${e.javaClass.simpleName}: ${e.message}")
          DesktopSyncState.Error(e.message ?: "Unexpected sync error")
        }
      _state.value = result
      result
    }
}

/** Opens the system browser on Windows, Linux or macOS. */
class DesktopBrowserLauncher : BrowserLauncher {
  override suspend fun open(url: String) {
    withContext(Dispatchers.IO) {
      try {
        if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
          java.awt.Desktop.getDesktop().browse(URI(url))
          return@withContext
        }
      } catch (_: Exception) {
        // fall through to the command line launcher
      }
      val os = System.getProperty("os.name").lowercase()
      val command =
        when {
          os.contains("win") -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
          os.contains("mac") -> listOf("open", url)
          else -> listOf("xdg-open", url)
        }
      ProcessBuilder(command).start()
    }
  }
}

/** Dependency holder for one profile of the desktop client. */
class DesktopContainer(profileDir: Path) {
  val dataDir: Path = profileDir
  val settings = DesktopSettings(dataDir.resolve("settings.properties"))
  val store = DesktopStore(dataDir.resolve("pageport.db"))
  val bridge = LocalFolderBridge(store, dataDir.resolve("local_bridge.properties"))
  val auth = DesktopAuth(settings, LoopbackOAuth(DesktopBrowserLauncher()))
  val syncManager = DesktopSyncManager(store, settings, auth)

  init {
    // One-time repair after adding the task status field: notes pulled by older versions did not
    // read `status:` from Drive. Clear their remote timestamps so the next sync re-downloads the
    // clean notes once and recovers any missing task status.
    val marker = dataDir.resolve(".status-sync-v1")
    if (!Files.exists(marker)) {
      runCatching { store.resetCleanRemoteTimestamps() }
      runCatching {
        Files.createDirectories(dataDir)
        Files.writeString(marker, "done")
      }
    }
  }
}
