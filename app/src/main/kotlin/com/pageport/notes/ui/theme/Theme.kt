package com.pageport.notes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.pageport.notes.core.ThemeCatalog
import com.pageport.notes.core.ThemePalette

/** Maps a shared [ThemePalette] to a Material 3 [ColorScheme]. */
fun ThemePalette.toColorScheme(): ColorScheme {
  val onSecondary = if (isDark) Color(background) else Color(0xFFFFFFFF)
  val onTertiary = if (isDark) Color(background) else Color(0xFFFFFFFF)
  val base =
    if (isDark) {
      darkColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        secondary = Color(secondary),
        onSecondary = onSecondary,
        tertiary = Color(tertiary),
        onTertiary = onTertiary,
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerLow = Color(surface),
        surfaceContainerLowest = Color(surface),
        surfaceContainerHigh = Color(surfaceContainer),
        surfaceContainerHighest = Color(surfaceContainer),
        surfaceTint = Color(primary),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        error = Color(error),
        onError = Color(onError),
      )
    } else {
      lightColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        secondary = Color(secondary),
        onSecondary = onSecondary,
        tertiary = Color(tertiary),
        onTertiary = onTertiary,
        background = Color(background),
        onBackground = Color(onBackground),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerLow = Color(surface),
        surfaceContainerLowest = Color(surface),
        surfaceContainerHigh = Color(surfaceContainer),
        surfaceContainerHighest = Color(surfaceContainer),
        surfaceTint = Color(primary),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        error = Color(error),
        onError = Color(onError),
      )
    }
  return base
}

/**
 * Applies the selected Pageport theme (one of [ThemeCatalog.all] or "system", which follows
 * the device's light/dark mode using the GitHub High Contrast pair).
 */
@Composable
fun PageportTheme(
  themePreference: String? = null,
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val palette = ThemeCatalog.resolve(themePreference, darkTheme)
  MaterialTheme(colorScheme = palette.toColorScheme(), typography = Typography, content = content)
}
