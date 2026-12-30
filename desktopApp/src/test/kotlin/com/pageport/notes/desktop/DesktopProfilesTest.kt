package com.pageport.notes.desktop

import com.pageport.notes.core.ProfileInfo
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopProfilesTest {

  private fun tempDir(): Path = Files.createTempDirectory("pageport-profiles-test")

  @Test
  fun `fresh data directory starts with the default Personal profile using dataDir itself`() {
    val dir = tempDir()
    val env = DesktopEnvironment(dir)

    assertEquals(ProfileInfo.DEFAULT_PROFILE_ID, env.activeProfileId)
    assertEquals(listOf(ProfileInfo(ProfileInfo.DEFAULT_PROFILE_ID, "Personal")), env.profiles)
    assertEquals(dir, env.profileDir(ProfileInfo.DEFAULT_PROFILE_ID))
  }

  @Test
  fun `existing install keeps default profile data in place and migrates theme to global settings`() {
    val dir = tempDir()
    // Pre-profiles layout: settings + database directly in dataDir.
    DesktopSettings(dir.resolve("settings.properties")).apply {
      oauthClientId = "cid"
      oauthClientSecret = "secret"
      oauthRefreshToken = "refresh"
    }
    // The old layout stored the theme in the default profile's settings file.
    val legacyFile = dir.resolve("settings.properties")
    val legacy = Properties()
    Files.newInputStream(legacyFile).use { legacy.load(it) }
    legacy.setProperty("ui.theme", "paper-light")
    Files.newOutputStream(legacyFile).use { legacy.store(it, "legacy") }
    val env = DesktopEnvironment(dir)

    val default = DesktopContainer(env.profileDir(env.activeProfileId))
    assertEquals("cid", default.settings.oauthClientId)
    assertEquals("secret", default.settings.oauthClientSecret)
    assertEquals("refresh", default.settings.oauthRefreshToken)
    // Theme moved to the global file, shared by every profile.
    assertEquals("paper-light", env.global.themePreference)
  }

  @Test
  fun `creating a profile stores it separately, copies oauth client without token and survives reload`() {
    val dir = tempDir()
    val env = DesktopEnvironment(dir)
    env.global.themePreference = "pageport-dark"

    val created = env.createProfile("  Work  ", "cid-1", "secret-1")
    assertNotNull(created)
    assertEquals("Work", created!!.name)
    assertFalse(created.isDefault)
    assertEquals(2, env.profiles.size)
    // Creating does not switch by itself.
    assertEquals(ProfileInfo.DEFAULT_PROFILE_ID, env.activeProfileId)

    val workDir = env.profileDir(created.id)
    assertTrue(workDir.startsWith(dir.resolve("profiles")))
    val work = DesktopContainer(workDir)
    assertEquals("cid-1", work.settings.oauthClientId)
    assertEquals("secret-1", work.settings.oauthClientSecret)
    assertNull(work.settings.oauthRefreshToken)
    assertFalse(work.settings.driveConnected)
    assertNull(work.settings.localFolder)

    // Registry reload from disk keeps the profile list and global theme.
    val reloaded = DesktopEnvironment(dir)
    assertEquals(2, reloaded.profiles.size)
    assertEquals("Work", reloaded.profiles.first { it.id == created.id }.name)
    assertEquals("pageport-dark", reloaded.global.themePreference)
  }

  @Test
  fun `profiles have isolated databases and bridge state`() = runTest {
    val dir = tempDir()
    val env = DesktopEnvironment(dir)
    val work = env.createProfile("Work", null, null)!!

    val personalStore = DesktopStore(env.profileDir(ProfileInfo.DEFAULT_PROFILE_ID).resolve("pageport.db"))
    val workStore = DesktopStore(env.profileDir(work.id).resolve("pageport.db"))
    personalStore.saveDraft("p1", "Personal note", "Body", folder = "")
    workStore.saveDraft("w1", "Work note", "Body", folder = "")

    assertEquals(listOf("p1"), personalStore.getAll().map { it.id })
    assertEquals(listOf("w1"), workStore.getAll().map { it.id })

    val personalBridge = LocalFolderBridge(personalStore, env.profileDir(ProfileInfo.DEFAULT_PROFILE_ID).resolve("local_bridge.properties"))
    val workBridge = LocalFolderBridge(workStore, env.profileDir(work.id).resolve("local_bridge.properties"))
    val personalFolder = dir.resolve("docs-personal")
    val workFolder = dir.resolve("docs-work")
    personalBridge.sync(personalFolder, now = 1_800_000_000_000L)
    workBridge.sync(workFolder, now = 1_800_000_000_000L)

    assertTrue(Files.exists(personalFolder.resolve("personal-note-p1.md")))
    assertFalse(Files.exists(workFolder.resolve("personal-note-p1.md")))
    assertTrue(Files.exists(workFolder.resolve("work-note-w1.md")))
    assertFalse(Files.exists(personalFolder.resolve("work-note-w1.md")))
  }

  @Test
  fun `switching, renaming and deleting profiles updates the registry and fallback`() {
    val dir = tempDir()
    val env = DesktopEnvironment(dir)
    val work = env.createProfile("Work", null, null)!!
    val other = env.createProfile("Other", null, null)!!

    env.switchProfile(work.id)
    assertEquals(work.id, env.activeProfileId)
    assertEquals(work.id, DesktopEnvironment(dir).activeProfileId)

    assertTrue(env.renameProfile(other.id, "Side project"))
    assertEquals("Side project", env.profiles.first { it.id == other.id }.name)
    assertFalse(env.renameProfile(other.id, "   "))
    assertEquals("Side project", env.profiles.first { it.id == other.id }.name)

    // Non-active profile deletion removes its folder but keeps the active one.
    assertTrue(env.deleteProfile(other.id))
    assertTrue(Files.notExists(env.profileDir(other.id)))
    assertEquals(work.id, env.activeProfileId)

    // Deleting the active profile falls back to the default profile and deletes local data.
    assertTrue(Files.exists(env.profileDir(work.id)))
    assertTrue(env.deleteProfile(work.id))
    assertEquals(ProfileInfo.DEFAULT_PROFILE_ID, env.activeProfileId)
    assertTrue(Files.notExists(env.profileDir(work.id)))
    assertEquals(listOf(ProfileInfo.DEFAULT_PROFILE_ID), env.profiles.map { it.id })

    // The default profile can never be deleted or lose its name to blank input.
    assertFalse(env.deleteProfile(ProfileInfo.DEFAULT_PROFILE_ID))
    assertFalse(env.renameProfile(ProfileInfo.DEFAULT_PROFILE_ID, " "))
    assertEquals(listOf(ProfileInfo.DEFAULT_PROFILE_ID), env.profiles.map { it.id })
  }

  @Test
  fun `profile directories are independent and the default profile keeps its path`() {
    val dir = tempDir()
    val env = DesktopEnvironment(dir)
    val work = env.createProfile("Work", null, null)!!

    assertEquals(dir, env.profileDir(ProfileInfo.DEFAULT_PROFILE_ID))
    assertEquals(dir.resolve("profiles").resolve(work.id), env.profileDir(work.id))
    assertTrue(env.profileDir(work.id) != env.profileDir(ProfileInfo.DEFAULT_PROFILE_ID))
  }
}
