package com.pageport.notes.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pageport.notes.core.ProfileInfo
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.UUID

/**
 * Global list of profiles and which one is active, stored in `<data dir>/profiles.properties`.
 * Kept outside any profile folder so it survives switching and deleting profiles.
 */
class ProfileRegistry(file: Path) {
  private val file: Path = file
  private val props = Properties()

  init {
    if (Files.exists(file)) {
      runCatching { Files.newInputStream(file).use { props.load(it) } }
    }
    ensureDefault()
  }

  private fun save() {
    file.parent?.let { Files.createDirectories(it) }
    Files.newOutputStream(file).use { props.store(it, "Pageport profiles") }
  }

  private fun ids(): List<String> =
    props.getProperty("order").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

  private fun setIds(ids: List<String>) {
    props.setProperty("order", ids.joinToString(","))
  }

  private fun ensureDefault() {
    val ids = ids().toMutableList()
    if (ProfileInfo.DEFAULT_PROFILE_ID !in ids) {
      ids.add(0, ProfileInfo.DEFAULT_PROFILE_ID)
      setIds(ids)
    }
    if (props.getProperty("name.${ProfileInfo.DEFAULT_PROFILE_ID}").isNullOrBlank()) {
      props.setProperty("name.${ProfileInfo.DEFAULT_PROFILE_ID}", ProfileInfo.DEFAULT_PROFILE_NAME)
    }
    val active = props.getProperty("active")
    if (active.isNullOrBlank() || active !in ids) {
      props.setProperty("active", ProfileInfo.DEFAULT_PROFILE_ID)
    }
    save()
  }

  fun list(): List<ProfileInfo> =
    ids().map { id ->
      ProfileInfo(id, props.getProperty("name.$id") ?: if (id == ProfileInfo.DEFAULT_PROFILE_ID) ProfileInfo.DEFAULT_PROFILE_NAME else id)
    }

  var activeId: String
    get() = props.getProperty("active")?.takeIf { it.isNotBlank() } ?: ProfileInfo.DEFAULT_PROFILE_ID
    set(value) {
      if (list().none { it.id == value }) return
      props.setProperty("active", value)
      save()
    }

  fun active(): ProfileInfo = list().firstOrNull { it.id == activeId } ?: list().first()

  /** Creates a profile and returns it. The caller decides whether to switch to it. */
  fun create(rawName: String): ProfileInfo? {
    val name = ProfileInfo.normalizeName(rawName) ?: return null
    val id = UUID.randomUUID().toString()
    setIds(ids() + id)
    props.setProperty("name.$id", name)
    save()
    return ProfileInfo(id, name)
  }

  fun rename(id: String, rawName: String): Boolean {
    val name = ProfileInfo.normalizeName(rawName) ?: return false
    if (list().none { it.id == id }) return false
    props.setProperty("name.$id", name)
    save()
    return true
  }

  /** Removes a non-default profile from the registry. Returns the removed profile, if any. */
  fun delete(id: String): ProfileInfo? {
    if (id == ProfileInfo.DEFAULT_PROFILE_ID) return null
    val existing = list().firstOrNull { it.id == id } ?: return null
    setIds(ids().filter { it != id })
    props.remove("name.$id")
    if (activeId == id) props.setProperty("active", ProfileInfo.DEFAULT_PROFILE_ID)
    save()
    return existing
  }
}

/** Preferences that apply to the whole app (device), not to a single profile. */
class GlobalSettings(file: Path, legacy: Path? = null) {
  private val file: Path = file
  private val props = Properties()

  init {
    if (Files.exists(file)) {
      runCatching { Files.newInputStream(file).use { props.load(it) } }
    }
    if (!props.containsKey("ui.theme") && legacy != null && Files.exists(legacy)) {
      val old = Properties()
      runCatching { Files.newInputStream(legacy).use { old.load(it) } }
      old.getProperty("ui.theme")?.let { props.setProperty("ui.theme", it); save() }
    }
  }

  private fun save() {
    file.parent?.let { Files.createDirectories(it) }
    Files.newOutputStream(file).use { props.store(it, "Pageport global settings") }
  }

  /** "system" or a ThemeId storage key; shared by every profile. */
  var themePreference: String?
    get() = props.getProperty("ui.theme")
    set(value) {
      if (value == null) props.remove("ui.theme") else props.setProperty("ui.theme", value)
      save()
    }

  /** Release the user asked not to be reminded about again (e.g. "0.11.0"). */
  var skippedUpdateVersion: String?
    get() = props.getProperty("update.skipped")
    set(value) {
      if (value == null) props.remove("update.skipped") else props.setProperty("update.skipped", value)
      save()
    }
}

/**
 * Device-level state: profiles registry, global theme and the active profile id as Compose state
 * (so switching profile rebuilds the container/controller in `Main.kt`).
 */
class DesktopEnvironment(val dataDir: Path = DesktopStore.dataDir()) {
  val registry = ProfileRegistry(dataDir.resolve("profiles.properties"))
  val global = GlobalSettings(dataDir.resolve("global.properties"), legacy = dataDir.resolve("settings.properties"))
  val updates = com.pageport.notes.core.UpdateChecker()

  /** Auto update check runs once per app process (not on every profile switch). */
  var autoUpdateChecked: Boolean = false

  var activeProfileId by mutableStateOf(registry.activeId)
    private set
  var profiles by mutableStateOf(registry.list())
    private set

  val activeProfile: ProfileInfo
    get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.first()

  /** Profile folders: the default profile keeps using `dataDir` itself (zero migration). */
  fun profileDir(id: String): Path =
    if (id == ProfileInfo.DEFAULT_PROFILE_ID) dataDir else dataDir.resolve("profiles").resolve(id)

  fun switchProfile(id: String) {
    if (id == activeProfileId || profiles.none { it.id == id }) return
    registry.activeId = id
    activeProfileId = id
  }

  /**
   * Creates a profile and copies the given OAuth client credentials (never the refresh token)
   * so the new profile only needs to sign in with the work/personal account.
   */
  fun createProfile(rawName: String, oauthClientId: String?, oauthClientSecret: String?): ProfileInfo? {
    val created = registry.create(rawName) ?: return null
    val dir = profileDir(created.id)
    Files.createDirectories(dir)
    if (!oauthClientId.isNullOrBlank() && !oauthClientSecret.isNullOrBlank()) {
      val settings = DesktopSettings(dir.resolve("settings.properties"))
      settings.oauthClientId = oauthClientId
      settings.oauthClientSecret = oauthClientSecret
    }
    profiles = registry.list()
    return created
  }

  fun renameProfile(id: String, rawName: String): Boolean {
    val ok = registry.rename(id, rawName)
    if (ok) profiles = registry.list()
    return ok
  }

  /** Deletes a profile and its local folder (database, tokens, settings, bridge state). Drive stays untouched. */
  fun deleteProfile(id: String): Boolean {
    if (id == ProfileInfo.DEFAULT_PROFILE_ID) return false
    val removed = registry.delete(id) ?: return false
    val dir = profileDir(removed.id)
    runCatching { if (Files.exists(dir)) dir.toFile().deleteRecursively() }
    profiles = registry.list()
    if (activeProfileId == id) activeProfileId = registry.activeId
    return true
  }
}
