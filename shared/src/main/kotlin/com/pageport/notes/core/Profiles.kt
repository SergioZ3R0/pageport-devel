package com.pageport.notes.core

/**
 * A local profile / workspace: one Google account + Drive + SQLite database.
 *
 * The [DEFAULT_PROFILE_ID] profile reuses the files from before profiles existed, so upgrading
 * installs keep their data without any migration.
 */
data class ProfileInfo(val id: String, val name: String) {
  val isDefault: Boolean get() = id == DEFAULT_PROFILE_ID

  companion object {
    const val DEFAULT_PROFILE_ID = "default"
    const val DEFAULT_PROFILE_NAME = "Personal"
    const val MAX_NAME_LENGTH = 40

    /** Trims and bounds a user-provided profile name; blank input becomes null. */
    fun normalizeName(raw: String): String? {
      val cleaned = raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH).trim()
      return cleaned.takeIf { it.isNotEmpty() }
    }
  }
}
