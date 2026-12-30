package com.pageport.notes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {

  @Test
  fun `default profile constants are stable`() {
    val profile = ProfileInfo(ProfileInfo.DEFAULT_PROFILE_ID, ProfileInfo.DEFAULT_PROFILE_NAME)
    assertTrue(profile.isDefault)
    assertFalse(ProfileInfo("abc", "Work").isDefault)
  }

  @Test
  fun `normalizeName trims, collapses spaces, bounds length and rejects blanks`() {
    assertEquals("Work", ProfileInfo.normalizeName("  Work  "))
    assertEquals("My Work Docs", ProfileInfo.normalizeName("My   Work\nDocs"))
    assertNull(ProfileInfo.normalizeName("   "))
    assertEquals(ProfileInfo.MAX_NAME_LENGTH, ProfileInfo.normalizeName("x".repeat(100))!!.length)
  }
}
