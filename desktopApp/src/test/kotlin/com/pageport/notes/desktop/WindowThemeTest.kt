package com.pageport.notes.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowThemeTest {
  @Test
  fun `colorRef converts ARGB to Windows COLORREF BGR order`() {
    assertEquals(0x00332211, WindowTheme.colorRef(0xFF112233))
    assertEquals(0x00FFFFFF, WindowTheme.colorRef(0xFFFFFFFF))
    assertEquals(0x00000000, WindowTheme.colorRef(0xFF000000))
  }
}
