package com.pageport.notes.core

/** Selectable themes shared by Android and desktop. */
enum class ThemeId(val storageKey: String, val isDark: Boolean) {
  GITHUB_LIGHT_HIGH_CONTRAST("github_light_hc", false),
  PAPER_LIGHT("paper_light", false),
  PAGEPORT_DARK("pageport_dark", true),
  GITHUB_DARK_HIGH_CONTRAST("github_dark_hc", true),
  ;

  companion object {
    fun fromKey(key: String?): ThemeId? = entries.firstOrNull { it.storageKey == key }
  }
}

/**
 * Complete colour palette as 0xAARRGGBB longs, so the shared module stays free of Compose.
 * Each client maps it to its Material 3 ColorScheme.
 */
data class ThemePalette(
  val id: ThemeId,
  val displayName: String,
  val isDark: Boolean,
  val background: Long,
  val surface: Long,
  val surfaceVariant: Long,
  val surfaceContainer: Long,
  val onBackground: Long,
  val onSurface: Long,
  val onSurfaceVariant: Long,
  val primary: Long,
  val onPrimary: Long,
  val primaryContainer: Long,
  val onPrimaryContainer: Long,
  val secondary: Long,
  val tertiary: Long,
  val outline: Long,
  val outlineVariant: Long,
  val error: Long,
  val onError: Long,
)

object ThemeCatalog {
  /** Stored preference meaning "follow the operating system". */
  const val PREF_SYSTEM = "system"

  private val GitHubLightHighContrast =
    ThemePalette(
      id = ThemeId.GITHUB_LIGHT_HIGH_CONTRAST,
      displayName = "GitHub Light High Contrast",
      isDark = false,
      background = 0xFFFFFFFF,
      surface = 0xFFFFFFFF,
      surfaceVariant = 0xFFEAEEF2,
      surfaceContainer = 0xFFF6F8FA,
      onBackground = 0xFF0E1116,
      onSurface = 0xFF0E1116,
      onSurfaceVariant = 0xFF3D444D,
      primary = 0xFF0969DA,
      onPrimary = 0xFFFFFFFF,
      primaryContainer = 0xFFDDF4FF,
      onPrimaryContainer = 0xFF0A3069,
      secondary = 0xFF57606A,
      tertiary = 0xFF8250DF,
      outline = 0xFF57606A,
      outlineVariant = 0xFFBCC4CC,
      error = 0xFFCF222E,
      onError = 0xFFFFFFFF,
    )

  private val PaperLight =
    ThemePalette(
      id = ThemeId.PAPER_LIGHT,
      displayName = "Paper Light",
      isDark = false,
      background = 0xFFFAF4E8,
      surface = 0xFFFFFBF2,
      surfaceVariant = 0xFFEFE5D2,
      surfaceContainer = 0xFFF5EDDD,
      onBackground = 0xFF2E2A24,
      onSurface = 0xFF2E2A24,
      onSurfaceVariant = 0xFF5C5346,
      primary = 0xFF0B6E8A,
      onPrimary = 0xFFFFFFFF,
      primaryContainer = 0xFFCDEBF2,
      onPrimaryContainer = 0xFF06313D,
      secondary = 0xFF8A5A2B,
      tertiary = 0xFF7A4E8C,
      outline = 0xFF8A7B65,
      outlineVariant = 0xFFD9CBB0,
      error = 0xFFB3261E,
      onError = 0xFFFFFFFF,
    )

  private val PageportDark =
    ThemePalette(
      id = ThemeId.PAGEPORT_DARK,
      displayName = "Pageport Dark",
      isDark = true,
      background = 0xFF101416,
      surface = 0xFF101416,
      surfaceVariant = 0xFF40484E,
      surfaceContainer = 0xFF1D2023,
      onBackground = 0xFFE0E3E6,
      onSurface = 0xFFE0E3E6,
      onSurfaceVariant = 0xFFBFC8CF,
      primary = 0xFF87CFF9,
      onPrimary = 0xFF00344A,
      primaryContainer = 0xFF005C7D,
      onPrimaryContainer = 0xFFF4F9FF,
      secondary = 0xFFB0CADC,
      tertiary = 0xFFE6B5F8,
      outline = 0xFF899298,
      outlineVariant = 0xFF40484E,
      error = 0xFFFFB4AB,
      onError = 0xFF690005,
    )

  private val GitHubDarkHighContrast =
    ThemePalette(
      id = ThemeId.GITHUB_DARK_HIGH_CONTRAST,
      displayName = "GitHub Dark High Contrast",
      isDark = true,
      background = 0xFF0A0C10,
      surface = 0xFF0A0C10,
      surfaceVariant = 0xFF272B33,
      surfaceContainer = 0xFF151B23,
      onBackground = 0xFFF0F3F6,
      onSurface = 0xFFF0F3F6,
      onSurfaceVariant = 0xFFB7BFC8,
      primary = 0xFF4493F8,
      onPrimary = 0xFF0A0C10,
      primaryContainer = 0xFF0C2D6B,
      onPrimaryContainer = 0xFFDDF4FF,
      secondary = 0xFF9198A1,
      tertiary = 0xFFC297FF,
      outline = 0xFF9198A1,
      outlineVariant = 0xFF3D444D,
      error = 0xFFFF6A69,
      onError = 0xFF0A0C10,
    )

  val all: List<ThemePalette> = listOf(GitHubLightHighContrast, PaperLight, PageportDark, GitHubDarkHighContrast)

  fun palette(id: ThemeId): ThemePalette = all.first { it.id == id }

  /**
   * Resolves the stored preference into a palette. A null/unknown/[PREF_SYSTEM] preference
   * follows [systemDark] using the GitHub High Contrast pair.
   */
  fun resolve(preference: String?, systemDark: Boolean): ThemePalette {
    val id = ThemeId.fromKey(preference)
    if (id != null) return palette(id)
    return palette(if (systemDark) ThemeId.GITHUB_DARK_HIGH_CONTRAST else ThemeId.GITHUB_LIGHT_HIGH_CONTRAST)
  }

  /** Stored value to persist for a chosen [preference]: a theme key or [PREF_SYSTEM]. */
  fun normalizePreference(preference: String?): String = ThemeId.fromKey(preference)?.storageKey ?: PREF_SYSTEM
}
