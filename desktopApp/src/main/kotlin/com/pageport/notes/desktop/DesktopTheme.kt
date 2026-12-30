package com.pageport.notes.desktop

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.pageport.notes.core.ThemeCatalog
import com.pageport.notes.core.ThemePalette

/** Maps a shared [ThemePalette] to a Material 3 [ColorScheme] (same mapping as Android). */
fun ThemePalette.toColorScheme(): ColorScheme {
  val onSecondary = if (isDark) Color(background) else Color(0xFFFFFFFF)
  val onTertiary = if (isDark) Color(background) else Color(0xFFFFFFFF)
  return if (isDark) {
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
}

/** Resolves the stored preference (null/"system" follow [systemDark]) and applies the theme. */
@Composable
fun DesktopTheme(themePreference: String?, systemDark: Boolean, content: @Composable () -> Unit) {
  val palette = ThemeCatalog.resolve(themePreference, systemDark)
  MaterialTheme(colorScheme = palette.toColorScheme(), content = content)
}
