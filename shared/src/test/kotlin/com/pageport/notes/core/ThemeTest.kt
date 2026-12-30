package com.pageport.notes.core

import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {

  private fun channel(value: Long): Double {
    val s = value / 255.0
    return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
  }

  private fun luminance(argb: Long): Double {
    val r = channel((argb shr 16) and 0xFF)
    val g = channel((argb shr 8) and 0xFF)
    val b = channel(argb and 0xFF)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
  }

  private fun contrast(a: Long, b: Long): Double {
    val la = luminance(a)
    val lb = luminance(b)
    val lighter = maxOf(la, lb)
    val darker = minOf(la, lb)
    return (lighter + 0.05) / (darker + 0.05)
  }

  @Test
  fun `catalog has the four expected themes in order`() {
    assertEquals(
      listOf(
        ThemeId.GITHUB_LIGHT_HIGH_CONTRAST,
        ThemeId.PAPER_LIGHT,
        ThemeId.PAGEPORT_DARK,
        ThemeId.GITHUB_DARK_HIGH_CONTRAST,
      ),
      ThemeCatalog.all.map { it.id },
    )
    assertEquals(2, ThemeCatalog.all.count { it.isDark })
    assertEquals(2, ThemeCatalog.all.count { !it.isDark })
  }

  @Test
  fun `system preference resolves to the github high contrast pair`() {
    assertEquals(ThemeId.GITHUB_LIGHT_HIGH_CONTRAST, ThemeCatalog.resolve(null, systemDark = false).id)
    assertEquals(ThemeId.GITHUB_LIGHT_HIGH_CONTRAST, ThemeCatalog.resolve(ThemeCatalog.PREF_SYSTEM, systemDark = false).id)
    assertEquals(ThemeId.GITHUB_DARK_HIGH_CONTRAST, ThemeCatalog.resolve(ThemeCatalog.PREF_SYSTEM, systemDark = true).id)
    assertEquals(ThemeId.PAPER_LIGHT, ThemeCatalog.resolve("paper_light", systemDark = true).id)
    assertEquals(ThemeId.GITHUB_DARK_HIGH_CONTRAST, ThemeCatalog.resolve("github_dark_hc", systemDark = false).id)
  }

  @Test
  fun `unknown preference falls back to system`() {
    assertEquals(ThemeCatalog.PREF_SYSTEM, ThemeCatalog.normalizePreference("nope"))
    assertEquals("github_light_hc", ThemeCatalog.normalizePreference("github_light_hc"))
  }

  @Test
  fun `all themes keep text and accents readable`() {
    for (theme in ThemeCatalog.all) {
      val label = theme.displayName
      assertTrue("$label: body text on background", contrast(theme.onBackground, theme.background) >= 7.0)
      assertTrue("$label: body text on surface", contrast(theme.onSurface, theme.surface) >= 7.0)
      assertTrue("$label: secondary text on surface", contrast(theme.onSurfaceVariant, theme.surface) >= 4.5)
      assertTrue("$label: secondary text on surfaceVariant", contrast(theme.onSurfaceVariant, theme.surfaceVariant) >= 4.5)
      assertTrue("$label: primary accent on background", contrast(theme.primary, theme.background) >= 4.5)
      assertTrue("$label: primary accent on surface", contrast(theme.primary, theme.surface) >= 4.5)
      assertTrue("$label: text on primary", contrast(theme.onPrimary, theme.primary) >= 4.5)
      assertTrue("$label: text on error", contrast(theme.onError, theme.error) >= 4.5)
      assertTrue("$label: error on background", contrast(theme.error, theme.background) >= 4.5)
    }
  }
}
