package com.pageport.notes.data

import android.content.Context

/** Small persistent settings store for one profile (account, OAuth client, last sync time). */
class Settings(
  context: Context,
  prefsName: String = ProfileStore.settingsPrefsName(com.pageport.notes.core.ProfileInfo.DEFAULT_PROFILE_ID),
) {
  private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

  /** True once Google has granted the drive.file permission to this install. */
  var driveConnected: Boolean
    get() = prefs.getBoolean(KEY_CONNECTED, false)
    set(value) {
      prefs.edit().putBoolean(KEY_CONNECTED, value).apply()
    }

  var accountEmail: String?
    get() = prefs.getString(KEY_EMAIL, null)
    set(value) {
      prefs.edit().apply {
        if (value == null) remove(KEY_EMAIL) else putString(KEY_EMAIL, value)
      }.apply()
    }

  var lastSyncAt: Long
    get() = prefs.getLong(KEY_LAST_SYNC, 0L)
    set(value) {
      prefs.edit().putLong(KEY_LAST_SYNC, value).apply()
    }

  // ---- Bring-your-own OAuth client (Desktop app client from the user's Google Cloud project) ----

  var oauthClientId: String?
    get() = prefs.getString(KEY_OAUTH_CLIENT_ID, null)
    set(value) {
      prefs.edit().apply {
        if (value == null) remove(KEY_OAUTH_CLIENT_ID) else putString(KEY_OAUTH_CLIENT_ID, value)
      }.apply()
    }

  var oauthClientSecret: String?
    get() = prefs.getString(KEY_OAUTH_CLIENT_SECRET, null)
    set(value) {
      prefs.edit().apply {
        if (value == null) remove(KEY_OAUTH_CLIENT_SECRET) else putString(KEY_OAUTH_CLIENT_SECRET, value)
      }.apply()
    }

  var oauthRefreshToken: String?
    get() = prefs.getString(KEY_OAUTH_REFRESH_TOKEN, null)
    set(value) {
      prefs.edit().apply {
        if (value == null) remove(KEY_OAUTH_REFRESH_TOKEN) else putString(KEY_OAUTH_REFRESH_TOKEN, value)
      }.apply()
    }

  /** True when the legacy Google Play sign-in worked on this install (kept as a fallback). */
  var legacyAvailable: Boolean
    get() = prefs.getBoolean(KEY_LEGACY_AVAILABLE, false)
    set(value) {
      prefs.edit().putBoolean(KEY_LEGACY_AVAILABLE, value).apply()
    }

  private companion object {
    const val KEY_CONNECTED = "drive_connected"
    const val KEY_EMAIL = "account_email"
    const val KEY_LAST_SYNC = "last_sync_at"
    const val KEY_OAUTH_CLIENT_ID = "oauth_client_id"
    const val KEY_OAUTH_CLIENT_SECRET = "oauth_client_secret"
    const val KEY_OAUTH_REFRESH_TOKEN = "oauth_refresh_token"
    const val KEY_LEGACY_AVAILABLE = "legacy_available"
  }
}
