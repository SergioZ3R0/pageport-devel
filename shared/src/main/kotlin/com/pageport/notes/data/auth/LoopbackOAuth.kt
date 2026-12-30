package com.pageport.notes.data.auth

import com.pageport.notes.core.PageportLog
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Platform independent OAuth errors; each client maps them to localized messages. */
enum class OAuthError {
  INVALID_CLIENT_ID_FORMAT,
  INVALID_CLIENT,
  INVALID_GRANT,
  REDIRECT_URI_MISMATCH,
  ACCESS_DENIED,
  TIMEOUT,
  STATE_MISMATCH,
  CANCELLED,
  NETWORK,
  NO_TOKEN,
  GENERIC,
}

/**
 * OAuth 2.0 Authorization Code + PKCE flow for a "Desktop app" OAuth client, using the
 * system browser and a loopback redirect on 127.0.0.1. Shared by the Android app and the
 * desktop client: the OAuth client credentials belong to the user's own Google Cloud project.
 *
 * Token exchange can be deferred: if the app has no network access while the browser is in
 * the foreground (background data restrictions), [authorize] returns [Result.Deferred] and
 * the caller later retries with [completeExchange] once the app is in the foreground.
 */
class LoopbackOAuth(
  private val browser: BrowserLauncher,
  private val client: OkHttpClient = defaultClient(),
) {
  data class Tokens(
    val accessToken: String,
    val refreshToken: String?,
    val expiresInSeconds: Long,
  )

  /** An authorization code waiting to be exchanged for tokens. */
  data class PendingExchange(
    val clientId: String,
    val clientSecret: String,
    val code: String,
    val verifier: String,
    val redirectUri: String,
  )

  sealed interface Result {
    data class Success(val tokens: Tokens) : Result

    data class Deferred(val pending: PendingExchange) : Result

    /** [retryable] is true for transport errors, where resending the same code is safe. */
    data class Failure(val error: OAuthError, val detail: String? = null, val retryable: Boolean = false) : Result
  }

  private class AuthFlowException(val error: OAuthError, val detail: String? = null) : Exception(detail ?: error.name)

  private sealed interface Callback {
    data class Code(val code: String) : Callback

    data class Error(val reason: String) : Callback
  }

  private data class Connection(val socket: Socket, val callback: Callback)

  private enum class Page {
    SUCCESS,
    PENDING,
    FAILED,
  }

  suspend fun authorize(clientId: String, clientSecret: String): Result {
    val verifier = randomUrlSafe(32)
    val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    val state = randomUrlSafe(16)
    val server = withContext(Dispatchers.IO) { ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) }
    val port = server.localPort
    val redirectUri = "http://127.0.0.1:$port/callback"
    return try {
      val url =
        AUTH_ENDPOINT.toHttpUrl()
          .newBuilder()
          .addQueryParameter("client_id", clientId)
          .addQueryParameter("redirect_uri", redirectUri)
          .addQueryParameter("response_type", "code")
          .addQueryParameter("scope", SCOPE)
          .addQueryParameter("access_type", "offline")
          // select_account: with profiles, the same OAuth client is used for several Google
          // accounts on the same browser; always let the user pick which account to sign in.
          .addQueryParameter("prompt", "consent select_account")
          .addQueryParameter("code_challenge", challenge)
          .addQueryParameter("code_challenge_method", "S256")
          .addQueryParameter("state", state)
          .build()
          .toString()
      PageportLog.log(
        "Auth",
        "loopback OAuth: client_id=$clientId (len=${clientId.length}), listening on 127.0.0.1:$port, opening browser",
      )
      browser.open(url)
      val connection = awaitCallback(server, state)
      if (connection == null) {
        PageportLog.log("Auth", "loopback OAuth callback error: timeout")
        return Result.Failure(OAuthError.TIMEOUT)
      }
      connection.socket.use { socket ->
        when (val callback = connection.callback) {
          is Callback.Error -> {
            PageportLog.log("Auth", "loopback OAuth callback error: ${callback.reason}")
            runCatching { respond(socket, Page.FAILED) }
            Result.Failure(callbackError(callback.reason))
          }
          is Callback.Code -> {
            PageportLog.log("Auth", "loopback OAuth: authorization code received, exchanging tokens")
            val pending = PendingExchange(clientId, clientSecret, callback.code, verifier, redirectUri)
            when (val result = completeExchange(pending)) {
              is Result.Success -> {
                runCatching { respond(socket, Page.SUCCESS) }
                result
              }
              is Result.Failure -> {
                if (result.retryable) {
                  PageportLog.log("Auth", "loopback OAuth: token exchange deferred until the app is in foreground")
                  runCatching { respond(socket, Page.PENDING) }
                  Result.Deferred(pending)
                } else {
                  runCatching { respond(socket, Page.FAILED) }
                  result
                }
              }
              is Result.Deferred -> Result.Deferred(pending)
            }
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: IOException) {
      PageportLog.log("Auth", "loopback OAuth network error: ${e.message}")
      Result.Failure(OAuthError.NETWORK, e.message)
    } catch (e: AuthFlowException) {
      PageportLog.log("Auth", "loopback OAuth failed: ${e.message}")
      Result.Failure(e.error, e.detail)
    } catch (e: Exception) {
      PageportLog.log("Auth", "loopback OAuth failed: ${e.javaClass.simpleName}: ${e.message}")
      Result.Failure(OAuthError.GENERIC, e.message)
    } finally {
      runCatching { server.close() }
    }
  }

  /** Exchanges a received authorization code for tokens. Safe to call again after transport errors. */
  suspend fun completeExchange(pending: PendingExchange): Result =
    withContext(Dispatchers.IO) {
      try {
        val form =
          FormBody.Builder()
            .add("code", pending.code)
            .add("client_id", pending.clientId)
            .add("client_secret", pending.clientSecret)
            .add("redirect_uri", pending.redirectUri)
            .add("grant_type", "authorization_code")
            .add("code_verifier", pending.verifier)
            .build()
        val tokens = postTokenWithFallback(form)
        PageportLog.log(
          "Auth",
          "loopback OAuth: tokens obtained (refreshToken=${if (tokens.refreshToken.isNullOrBlank()) "missing" else "present"})",
        )
        Result.Success(tokens)
      } catch (e: CancellationException) {
        throw e
      } catch (e: AuthFlowException) {
        PageportLog.log("Auth", "loopback OAuth token exchange failed: ${e.message}")
        Result.Failure(e.error, e.detail)
      } catch (e: IOException) {
        PageportLog.log("Auth", "loopback OAuth token exchange network error: ${e.message}")
        Result.Failure(OAuthError.NETWORK, e.message, retryable = true)
      } catch (e: Exception) {
        PageportLog.log("Auth", "loopback OAuth token exchange failed: ${e.javaClass.simpleName}: ${e.message}")
        Result.Failure(OAuthError.GENERIC, e.message)
      }
    }

  /** Exchanges a stored refresh token for a new access token. Returns null on failure. */
  suspend fun refresh(clientId: String, clientSecret: String, refreshToken: String): Tokens? =
    withContext(Dispatchers.IO) {
      try {
        val form =
          FormBody.Builder()
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        postTokenWithFallback(form)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        PageportLog.log("Auth", "token refresh failed: ${e.message}")
        null
      }
    }

  /**
   * Tries the standard token endpoint first and falls back to other official Google token
   * endpoints when a host cannot be reached/resolved; transport errors happen before Google
   * sees the request, so trying another host is safe.
   */
  private fun postTokenWithFallback(form: FormBody): Tokens {
    var lastError: IOException? = null
    for (endpoint in TOKEN_ENDPOINTS) {
      try {
        return postToken(endpoint, form)
      } catch (e: IOException) {
        PageportLog.log("Auth", "token request to ${endpoint.substringAfter("://").substringBefore("/")} failed: ${e.message}")
        lastError = e
      }
    }
    throw lastError ?: IOException("token request failed")
  }

  private fun postToken(endpoint: String, form: FormBody): Tokens {
    val request = Request.Builder().url(endpoint).post(form).build()
    client.newCall(request).execute().use { response ->
      val body = response.body?.string().orEmpty()
      if (!response.isSuccessful) {
        val json = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull()
        val error = json?.get("error")?.jsonPrimitive?.contentOrNull.orEmpty()
        val description = json?.get("error_description")?.jsonPrimitive?.contentOrNull.orEmpty()
        PageportLog.log("Auth", "token endpoint HTTP ${response.code}: $error ($description)")
        throw AuthFlowException(tokenError(error), description.ifBlank { null })
      }
      val json = JSON.parseToJsonElement(body).jsonObject
      val access = json["access_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        ?: throw AuthFlowException(OAuthError.NO_TOKEN)
      val refresh = json["refresh_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
      val expiresIn = json["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
      return Tokens(accessToken = access, refreshToken = refresh, expiresInSeconds = expiresIn)
    }
  }

  private fun tokenError(error: String): OAuthError =
    when (error) {
      "invalid_client", "unauthorized_client" -> OAuthError.INVALID_CLIENT
      "invalid_grant" -> OAuthError.INVALID_GRANT
      "redirect_uri_mismatch" -> OAuthError.REDIRECT_URI_MISMATCH
      else -> OAuthError.GENERIC
    }

  private fun callbackError(reason: String): OAuthError =
    when (reason) {
      "access_denied" -> OAuthError.ACCESS_DENIED
      "timeout" -> OAuthError.TIMEOUT
      "state_mismatch" -> OAuthError.STATE_MISMATCH
      else -> OAuthError.CANCELLED
    }

  /**
   * Accepts the loopback redirect. The response is written after the token exchange attempt
   * so the browser page reflects the real outcome.
   */
  private suspend fun awaitCallback(server: ServerSocket, expectedState: String): Connection? =
    withContext(Dispatchers.IO) {
      server.soTimeout = 1_000
      val deadline = System.currentTimeMillis() + TIMEOUT_MS
      while (currentCoroutineContext().isActive) {
        if (System.currentTimeMillis() > deadline) break
        val socket =
          try {
            server.accept()
          } catch (_: SocketTimeoutException) {
            continue
          }
        socket.soTimeout = 5_000
        val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        val requestLine = reader.readLine().orEmpty()
        val target = requestLine.split(' ').getOrNull(1).orEmpty()
        return@withContext Connection(socket, parseCallback(target, expectedState))
      }
      null
    }

  private fun respond(socket: Socket, page: Page) {
    val message =
      when (page) {
        Page.SUCCESS -> "Sign-in completed. You can close this tab and return to the app."
        Page.PENDING -> "Authorization received. Close this tab and return to the app to finish signing in."
        Page.FAILED -> "Sign-in could not be completed. Close this tab and return to the app to see the details."
      }
    val html =
      "<!doctype html><html><head><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
        "<title>Pageport</title></head>" +
        "<body style=\"font-family:sans-serif;text-align:center;padding:48px 24px\">" +
        "<h2>Pageport</h2><p>$message</p></body></html>"
    val bytes = html.toByteArray(Charsets.UTF_8)
    val headers =
      "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
    val out = socket.getOutputStream()
    out.write(headers.toByteArray(Charsets.US_ASCII))
    out.write(bytes)
    out.flush()
  }

  private fun parseCallback(target: String, expectedState: String): Callback {
    val url =
      try {
        "http://127.0.0.1$target".toHttpUrl()
      } catch (_: Exception) {
        return Callback.Error("bad_callback")
      }
    url.queryParameter("error")?.let { return Callback.Error(it) }
    val state = url.queryParameter("state")
    if (state != expectedState) return Callback.Error("state_mismatch")
    val code = url.queryParameter("code") ?: return Callback.Error("missing_code")
    return Callback.Code(code)
  }

  companion object {
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private val TOKEN_ENDPOINTS =
      listOf(
        "https://oauth2.googleapis.com/token",
        "https://www.googleapis.com/oauth2/v4/token",
        "https://accounts.google.com/o/oauth2/token",
      )
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    // Generous window: the user may take a while reading Google's consent / unverified-app pages.
    private const val TIMEOUT_MS = 10 * 60 * 1000
    private val CLIENT_ID_REGEX = Regex("""^\d+-[A-Za-z0-9_\-]+\.apps\.googleusercontent\.com$""")

    /** Removes whitespace and invisible characters that copy/paste from web pages may introduce. */
    fun sanitizeCredential(raw: String): String =
      raw.filterNot { it.isWhitespace() || it == '\u200B' || it == '\u200C' || it == '\u200D' || it == '\uFEFF' }

    fun isValidClientId(sanitized: String): Boolean = CLIENT_ID_REGEX.matches(sanitized)

    private fun base64Url(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    private fun randomUrlSafe(bytes: Int): String {
      val data = ByteArray(bytes)
      SecureRandom().nextBytes(data)
      return base64Url(data)
    }

    fun defaultClient(): OkHttpClient =
      OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
  }
}
