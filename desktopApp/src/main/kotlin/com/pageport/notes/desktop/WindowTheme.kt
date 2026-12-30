package com.pageport.notes.desktop

import com.pageport.notes.core.ThemePalette
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary

/**
 * Styles the native Windows title bar to match the active Pageport theme.
 * Windows 10 2004+ gets the dark/light title bar and Windows 11 also gets the exact
 * caption, text and border colours. Linux uses the client-side CustomTitleBar instead;
 * macOS keeps the system title bar.
 */
object WindowTheme {
  private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
  private const val DWMWA_BORDER_COLOR = 34
  private const val DWMWA_CAPTION_COLOR = 35
  private const val DWMWA_TEXT_COLOR = 36

  private interface DwmApi : StdCallLibrary {
    fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: Pointer, size: Int): Int
  }

  private val isWindows =
    System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

  private val dwm: DwmApi? =
    if (isWindows) runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull() else null

  fun apply(hwnd: Long, palette: ThemePalette) {
    if (!isWindows || hwnd == 0L || dwm == null) return
    runCatching {
      // Older Windows 10 builds use attribute 19; newer ones and Windows 11 use 20.
      if (setInt(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, if (palette.isDark) 1 else 0) != 0) {
        setInt(hwnd, 19, if (palette.isDark) 1 else 0)
      }
      // Windows 11: exact colours from the app palette.
      setInt(hwnd, DWMWA_CAPTION_COLOR, colorRef(palette.surfaceContainer))
      setInt(hwnd, DWMWA_TEXT_COLOR, colorRef(palette.onSurface))
      setInt(hwnd, DWMWA_BORDER_COLOR, colorRef(palette.outlineVariant))
    }
  }

  private fun setInt(hwnd: Long, attribute: Int, value: Int): Int {
    val memory = Memory(4)
    memory.setInt(0, value)
    return dwm?.DwmSetWindowAttribute(Pointer(hwnd), attribute, memory, 4) ?: -1
  }

  /** Converts an ARGB colour to a Windows COLORREF (0x00BBGGRR). */
  internal fun colorRef(argb: Long): Int {
    val r = ((argb shr 16) and 0xFF).toInt()
    val g = ((argb shr 8) and 0xFF).toInt()
    val b = (argb and 0xFF).toInt()
    return r or (g shl 8) or (b shl 16)
  }
}
