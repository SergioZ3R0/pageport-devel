package com.pageport.notes.data.auth

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.pageport.notes.R
import com.pageport.notes.data.DiagLog
import com.pageport.notes.data.Settings
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Owns the Google authorization for the `drive.file` scope on Android.
 *
 * Two modes coexist:
 *  1. **Bring-your-own OAuth client (preferred):** the user creates an OAuth client of type
 *     "Desktop app" in their own Google Cloud project and pastes the Client ID/secret into the
 *     app. Sign-in uses the shared [LoopbackOAuth] flow (Authorization Code + PKCE + loopback
 *     redirect in Chrome Custom Tabs) and background sync uses the stored refresh token.
 *  2. **Legacy Google Play sign-in:** the original AuthorizationClient flow bound to the
 *     developer's Android OAuth client (package + SHA-1). Kept as a fallback for installs that
 *     already used it.
 */
class GoogleAuthManager(private val context: Context, private val settings: Settings) {

  private val legacyClient by lazy { Identity.getAuthorizationClient(context) }
  private val loopback by lazy { LoopbackOAuth(AndroidBrowserLauncher(context)) }

  @Volatile private var cachedLegacyToken: CachedLegacyToken? = null
  @Volatile private var byoAccessToken: ByoToken? = null
  @Volatile private var pendingOAuth: LoopbackOAuth.PendingExchange? = null

  private data class CachedLegacyToken(val value: String, val obtainedAt: Long)

  private data class ByoToken(val value: String, val expiresAt: Long)

  sealed interface AuthOutcome {
    data class Success(val accessToken: String, val email: String?) : AuthOutcome
    data class NeedsResolution(val pendingIntent: PendingIntent) : AuthOutcome
    data class Failure(val message: String) : AuthOutcome

    /** The user authorized in the browser; the token exchange could not run yet and must be retried in foreground. */
    data object AwaitingForeground : AuthOutcome
  }

  fun isConnected(): Boolean = settings.driveConnected

  /** True when the user has saved credentials of their own Desktop-app OAuth client. */
  fun hasByoClient(): Boolean =
    !settings.oauthClientId.isNullOrBlank() && !settings.oauthClientSecret.isNullOrBlank()

  /** True when background sync should use the user's own OAuth client (refresh token stored). */
  fun usesByo(): Boolean = hasByoClient() && !settings.oauthRefreshToken.isNullOrBlank()

  // ---- Bring-your-own OAuth client (loopback + PKCE) --------------------------------------

  /**
   * Saves the client credentials and runs the loopback + PKCE sign-in in the system browser.
   * On success the refresh token is stored and the app is connected.
   */
  suspend fun signInWithOAuthClient(clientId: String, clientSecret: String): AuthOutcome {
    val id = LoopbackOAuth.sanitizeCredential(clientId)
    val secret = LoopbackOAuth.sanitizeCredential(clientSecret)
    if (!LoopbackOAuth.isValidClientId(id)) {
      DiagLog.log("Auth", "BYO OAuth: rejected client id with invalid format (len=${id.length}, tail=${id.takeLast(10)})")
      return AuthOutcome.Failure(context.getString(R.string.err_oauth_client_id_format))
    }
    if (secret.isEmpty()) {
      return AuthOutcome.Failure(context.getString(R.string.err_oauth_invalid_client))
    }
    return when (val result = loopback.authorize(id, secret)) {
      is LoopbackOAuth.Result.Success -> applyTokens(id, secret, result.tokens)
      is LoopbackOAuth.Result.Deferred -> {
        pendingOAuth = result.pending
        DiagLog.log("Auth", "BYO OAuth awaiting token exchange in foreground")
        AuthOutcome.AwaitingForeground
      }
      is LoopbackOAuth.Result.Failure -> AuthOutcome.Failure(oauthError(result.error, result.detail))
    }
  }

  fun hasPendingOAuth(): Boolean = pendingOAuth != null

  /**
   * Retries the token exchange of a deferred sign-in. Must be called while the app is in the
   * foreground (browsers keep the app backgrounded, where some devices block network/DNS).
   */
  suspend fun completePendingSignIn(): AuthOutcome {
    val pending = pendingOAuth ?: return AuthOutcome.Failure(context.getString(R.string.err_auth_cancelled))
    return when (val result = loopback.completeExchange(pending)) {
      is LoopbackOAuth.Result.Success -> {
        pendingOAuth = null
        applyTokens(pending.clientId, pending.clientSecret, result.tokens)
      }
      is LoopbackOAuth.Result.Failure -> {
        if (!result.retryable) pendingOAuth = null
        AuthOutcome.Failure(oauthError(result.error, result.detail))
      }
      is LoopbackOAuth.Result.Deferred -> AuthOutcome.AwaitingForeground
    }
  }

  private fun applyTokens(id: String, secret: String, tokens: LoopbackOAuth.Tokens): AuthOutcome {
    settings.oauthClientId = id
    settings.oauthClientSecret = secret
    val refresh = tokens.refreshToken ?: settings.oauthRefreshToken
    settings.oauthRefreshToken = refresh
    byoAccessToken = ByoToken(tokens.accessToken, System.currentTimeMillis() + ttlMillis(tokens.expiresInSeconds))
    settings.driveConnected = true
    DiagLog.log("Auth", "BYO OAuth sign-in succeeded (refreshToken=${if (refresh.isNullOrBlank()) "missing" else "present"})")
    return AuthOutcome.Success(tokens.accessToken, null)
  }

  private fun oauthError(error: OAuthError, detail: String?): String =
    when (error) {
      OAuthError.INVALID_CLIENT_ID_FORMAT -> context.getString(R.string.err_oauth_client_id_format)
      OAuthError.INVALID_CLIENT -> context.getString(R.string.err_oauth_invalid_client)
      OAuthError.INVALID_GRANT -> context.getString(R.string.err_oauth_invalid_grant)
      OAuthError.REDIRECT_URI_MISMATCH -> context.getString(R.string.err_oauth_redirect)
      OAuthError.ACCESS_DENIED -> context.getString(R.string.err_auth_denied)
      OAuthError.TIMEOUT -> context.getString(R.string.err_auth_timeout)
      OAuthError.STATE_MISMATCH -> context.getString(R.string.err_auth_state)
      OAuthError.CANCELLED -> context.getString(R.string.err_auth_cancelled)
      OAuthError.NETWORK -> context.getString(R.string.err_oauth_network)
      OAuthError.NO_TOKEN -> context.getString(R.string.err_oauth_no_token)
      OAuthError.GENERIC -> context.getString(R.string.err_oauth_generic, detail?.take(60) ?: "error")
    }

  // ---- Legacy Google Play sign-in ---------------------------------------------------------

  /**
   * Tries to obtain an access token with the legacy AuthorizationClient API. May return
   * [AuthOutcome.NeedsResolution] when the user has to pick an account or grant consent.
   */
  suspend fun authorize(): AuthOutcome {
    val request =
      AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
        .build()
    return try {
      outcomeFrom(legacyClient.authorize(request).await())
    } catch (e: ApiException) {
      DiagLog.log("Auth", "authorize() ApiException status=${e.statusCode} message=${e.message}")
      AuthOutcome.Failure(context.getString(R.string.err_google_code, e.statusCode))
    } catch (e: Exception) {
      DiagLog.log("Auth", "authorize() failed: ${e.message}")
      AuthOutcome.Failure(context.getString(R.string.err_cannot_connect_google))
    }
  }

  /** Interactive legacy connection from the UI (may ask for account / consent). */
  suspend fun connect(): AuthOutcome = authorize()

  /** Call from the Activity result once the legacy consent screen finishes. */
  fun fromResolutionIntent(data: Intent): AuthOutcome =
    try {
      outcomeFrom(legacyClient.getAuthorizationResultFromIntent(data))
    } catch (e: Exception) {
      AuthOutcome.Failure(context.getString(R.string.err_auth_cancelled))
    }

  private fun outcomeFrom(result: AuthorizationResult): AuthOutcome {
    if (result.hasResolution()) {
      val pendingIntent = result.pendingIntent
      DiagLog.log("Auth", "authorization needs user resolution (pendingIntent=${pendingIntent != null})")
      return if (pendingIntent != null) {
        AuthOutcome.NeedsResolution(pendingIntent)
      } else {
        AuthOutcome.Failure(context.getString(R.string.msg_needs_extra_permissions))
      }
    }
    val token = result.accessToken ?: run {
      DiagLog.log("Auth", "authorization finished without access token; scopes=${result.grantedScopes}")
      return AuthOutcome.Failure(context.getString(R.string.err_no_access_token))
    }
    val email = result.toGoogleSignInAccount()?.email
    rememberLegacyToken(token, email)
    return AuthOutcome.Success(token, email)
  }

  private fun rememberLegacyToken(token: String, email: String?) {
    cachedLegacyToken = CachedLegacyToken(token, System.currentTimeMillis())
    // Being connected does not depend on knowing the email: the token is what matters.
    settings.driveConnected = true
    settings.legacyAvailable = true
    if (!email.isNullOrBlank()) settings.accountEmail = email
    DiagLog.log("Auth", "legacy access token obtained (email=${if (email.isNullOrBlank()) "unknown" else "known"})")
  }

  // ---- Token access for sync ---------------------------------------------------------------

  /**
   * Non-interactive access token for sync. Returns null when the user needs to re-authorize
   * from the UI.
   */
  suspend fun accessToken(forceRefresh: Boolean = false): String? {
    if (usesByo()) return byoAccessToken(forceRefresh)
    return legacyAccessToken(forceRefresh)
  }

  private suspend fun byoAccessToken(forceRefresh: Boolean): String? {
    val cached = byoAccessToken
    if (!forceRefresh && cached != null && System.currentTimeMillis() < cached.expiresAt) return cached.value
    byoAccessToken = null
    val id = settings.oauthClientId ?: return null
    val secret = settings.oauthClientSecret ?: return null
    val refresh = settings.oauthRefreshToken ?: return null
    val tokens = loopback.refresh(id, secret, refresh) ?: return null
    byoAccessToken = ByoToken(tokens.accessToken, System.currentTimeMillis() + ttlMillis(tokens.expiresInSeconds))
    if (!tokens.refreshToken.isNullOrBlank()) settings.oauthRefreshToken = tokens.refreshToken
    DiagLog.log("Auth", "BYO access token refreshed")
    return tokens.accessToken
  }

  private suspend fun legacyAccessToken(forceRefresh: Boolean): String? {
    val cached = cachedLegacyToken
    if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.obtainedAt < LEGACY_TOKEN_TTL_MS) {
      return cached.value
    }
    cachedLegacyToken = null
    return when (val outcome = authorize()) {
      is AuthOutcome.Success -> outcome.accessToken
      else -> null
    }
  }

  fun disconnect() {
    cachedLegacyToken = null
    byoAccessToken = null
    pendingOAuth = null
    settings.driveConnected = false
    settings.accountEmail = null
    settings.oauthRefreshToken = null
  }

  private fun ttlMillis(expiresInSeconds: Long): Long = (expiresInSeconds - 60).coerceAtLeast(60) * 1000L

  companion object {
    const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    private const val LEGACY_TOKEN_TTL_MS = 45 * 60 * 1000L
  }
}

/** Bridges Google Play Services `Task` into coroutines without extra dependencies. */
suspend fun <T> Task<T>.await(): T =
  suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value -> if (continuation.isActive) continuation.resume(value) }
    addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
    addOnCanceledListener { if (continuation.isActive) continuation.cancel() }
  }
