package com.pageport.notes.data

import android.content.Context
import com.pageport.notes.core.ProfileInfo
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Device-wide profile registry, active profile and app theme.
 *
 * Stored in its own SharedPreferences file (`pageport_profiles`). Per-profile settings live in
 * `Settings` (one SharedPreferences file per profile) and per-profile notes in their own SQLite
 * database (`databaseName`). The default profile reuses the original file names, so upgrading
 * installs keep all their data without migrating anything.
 */
class ProfileStore(context: Context) {
  private val appContext = context.applicationContext
  private val prefs = appContext.getSharedPreferences(GLOBAL_PREFS, Context.MODE_PRIVATE)

  private val _profiles = MutableStateFlow<List<ProfileInfo>>(emptyList())
  val profiles: StateFlow<List<ProfileInfo>> = _profiles

  private val _activeId = MutableStateFlow(ProfileInfo.DEFAULT_PROFILE_ID)
  val activeIdFlow: StateFlow<String> = _activeId

  private val _themePreference = MutableStateFlow<String?>(null)
  val themeFlow: StateFlow<String?> = _themePreference

  private val _language =
    MutableStateFlow(
      AppLanguage.normalize(prefs.getString(AppLanguage.PREFS_KEY, AppLanguage.SYSTEM))
    )

  /** App language: "system" (default), "en" or "es". Global, shared by every profile. */
  val languageFlow: StateFlow<String> = _language

  var language: String
    get() = _language.value
    set(value) {
      val tag = AppLanguage.normalize(value)
      prefs.edit().putString(AppLanguage.PREFS_KEY, tag).apply()
      _language.value = tag
    }

  init {
    ensureDefault()
    _profiles.value = readProfiles()
    _activeId.value = prefs.getString(KEY_ACTIVE, null)?.takeIf { id -> _profiles.value.any { it.id == id } }
      ?: ProfileInfo.DEFAULT_PROFILE_ID
    // Theme is global. On the first run after upgrading, migrate the theme stored in the
    // default profile's old settings file.
    if (prefs.contains(KEY_THEME)) {
      _themePreference.value = prefs.getString(KEY_THEME, null)
    } else {
      val legacy =
        appContext.getSharedPreferences(LEGACY_SETTINGS_PREFS, Context.MODE_PRIVATE).getString("theme", null)
      if (legacy != null) {
        prefs.edit().putString(KEY_THEME, legacy).apply()
        _themePreference.value = legacy
      }
    }
  }

  private fun ensureDefault() {
    val ids = readOrder().toMutableList()
    val editor = prefs.edit()
    if (ProfileInfo.DEFAULT_PROFILE_ID !in ids) {
      ids.add(0, ProfileInfo.DEFAULT_PROFILE_ID)
      editor.putString(KEY_ORDER, ids.joinToString(","))
    }
    if (prefs.getString(nameKey(ProfileInfo.DEFAULT_PROFILE_ID), null).isNullOrBlank()) {
      editor.putString(nameKey(ProfileInfo.DEFAULT_PROFILE_ID), ProfileInfo.DEFAULT_PROFILE_NAME)
    }
    val active = prefs.getString(KEY_ACTIVE, null)
    if (active.isNullOrBlank() || active !in ids) {
      editor.putString(KEY_ACTIVE, ProfileInfo.DEFAULT_PROFILE_ID)
    }
    editor.apply()
  }

  private fun readOrder(): List<String> =
    prefs.getString(KEY_ORDER, null).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

  private fun readProfiles(): List<ProfileInfo> =
    readOrder().map { id ->
      val fallback = if (id == ProfileInfo.DEFAULT_PROFILE_ID) ProfileInfo.DEFAULT_PROFILE_NAME else id
      ProfileInfo(id, prefs.getString(nameKey(id), null)?.takeIf { it.isNotBlank() } ?: fallback)
    }

  private fun nameKey(id: String) = "name.$id"

  val activeId: String
    get() = _activeId.value

  fun active(): ProfileInfo =
    _profiles.value.firstOrNull { it.id == activeId } ?: _profiles.value.first()

  fun setActive(id: String) {
    if (id == activeId || _profiles.value.none { it.id == id }) return
    prefs.edit().putString(KEY_ACTIVE, id).apply()
    _activeId.value = id
  }

  /** Creates a profile and returns it. The caller decides whether to switch to it. */
  fun create(rawName: String): ProfileInfo? {
    val name = ProfileInfo.normalizeName(rawName) ?: return null
    val id = UUID.randomUUID().toString()
    val ids = readOrder() + id
    prefs.edit().putString(KEY_ORDER, ids.joinToString(",")).putString(nameKey(id), name).apply()
    refreshProfiles()
    return ProfileInfo(id, name)
  }

  fun rename(id: String, rawName: String): Boolean {
    val name = ProfileInfo.normalizeName(rawName) ?: return false
    if (_profiles.value.none { it.id == id }) return false
    prefs.edit().putString(nameKey(id), name).apply()
    refreshProfiles()
    return true
  }

  /** Removes a non-default profile from the registry; falls back to the default if it was active. */
  fun delete(id: String): ProfileInfo? {
    if (id == ProfileInfo.DEFAULT_PROFILE_ID) return null
    val existing = _profiles.value.firstOrNull { it.id == id } ?: return null
    val ids = readOrder().filter { it != id }
    val wasActive = activeId == id
    val editor = prefs.edit().putString(KEY_ORDER, ids.joinToString(",")).remove(nameKey(id))
    if (wasActive) editor.putString(KEY_ACTIVE, ProfileInfo.DEFAULT_PROFILE_ID)
    editor.apply()
    refreshProfiles()
    if (wasActive) _activeId.value = ProfileInfo.DEFAULT_PROFILE_ID
    return existing
  }

  private fun refreshProfiles() {
    _profiles.value = readProfiles()
  }

  /** When true the task board is locked: no drag & drop, no status changes, no new tasks. */
  var taskBoardReadOnly: Boolean
    get() = prefs.getBoolean(KEY_TASK_BOARD_READ_ONLY, false)
    set(value) {
      prefs.edit().putBoolean(KEY_TASK_BOARD_READ_ONLY, value).apply()
    }

  /** Release the user asked not to be reminded about again (e.g. "0.11.0"). */
  var skippedUpdateVersion: String?
    get() = prefs.getString(KEY_SKIPPED_UPDATE, null)
    set(value) {
      prefs.edit().apply {
        if (value == null) remove(KEY_SKIPPED_UPDATE) else putString(KEY_SKIPPED_UPDATE, value)
      }.apply()
    }

  // ---- Global theme -----------------------------------------------------------------------

  var themePreference: String?
    get() = _themePreference.value
    set(value) {
      prefs.edit().apply {
        if (value == null) remove(KEY_THEME) else putString(KEY_THEME, value)
      }.apply()
      _themePreference.value = value
    }

  companion object {
    /** SharedPreferences holding the profile registry, active profile and global theme. */
    const val GLOBAL_PREFS = "pageport_profiles"

    /** Original settings file, used by the default profile and as pre-profiles migration source. */
    const val LEGACY_SETTINGS_PREFS = "pageport_settings"

    private const val KEY_ORDER = "order"
    private const val KEY_ACTIVE = "active"
    private const val KEY_THEME = "theme"
    private const val KEY_SKIPPED_UPDATE = "skipped_update_version"
    private const val KEY_TASK_BOARD_READ_ONLY = "task_board_read_only"

    fun settingsPrefsName(profileId: String): String =
      if (profileId == ProfileInfo.DEFAULT_PROFILE_ID) LEGACY_SETTINGS_PREFS else "pageport_settings_$profileId"

    fun databaseName(profileId: String): String =
      if (profileId == ProfileInfo.DEFAULT_PROFILE_ID) "pageport.db" else "pageport-$profileId.db"
  }
}
