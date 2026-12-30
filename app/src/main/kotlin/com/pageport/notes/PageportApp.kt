package com.pageport.notes

import android.app.Application
import android.content.Context
import com.pageport.notes.core.PageportLog
import com.pageport.notes.core.ProfileInfo
import com.pageport.notes.core.UpdateChecker
import com.pageport.notes.data.AppLanguage
import com.pageport.notes.data.DiagLog
import com.pageport.notes.data.NotesRepository
import com.pageport.notes.data.ProfileStore
import com.pageport.notes.data.Settings
import com.pageport.notes.data.auth.GoogleAuthManager
import com.pageport.notes.data.drive.GoogleDriveRemoteStore
import com.pageport.notes.data.local.NotesDatabase
import com.pageport.notes.data.sync.SyncManager
import com.pageport.notes.data.sync.SyncScheduler

/** Dependency holder for one profile (settings, database, auth, sync). */
class AppContainer(
  context: Context,
  val profileId: String,
  val profileStore: ProfileStore,
) {
  val appContext: Context = context.applicationContext
  val settings = Settings(appContext, ProfileStore.settingsPrefsName(profileId))
  val database = NotesDatabase(appContext, ProfileStore.databaseName(profileId))
  val notesRepository = NotesRepository(database)
  val authManager = GoogleAuthManager(appContext, settings)
  val syncManager =
    SyncManager(
      local = notesRepository,
      settings = settings,
      auth = authManager,
      context = appContext,
      remoteFactory = { tokenProvider -> GoogleDriveRemoteStore(tokenProvider) },
    )

  fun start() {
    // Installs that were connected before the BYO OAuth flow existed used the legacy Play sign-in.
    if (settings.oauthRefreshToken.isNullOrBlank() && settings.driveConnected) {
      settings.legacyAvailable = true
    }
    if (settings.driveConnected) {
      SyncScheduler.ensurePeriodic(appContext, profileId)
    }
  }
}

class PageportApp : Application() {
  override fun attachBaseContext(base: Context) {
    super.attachBaseContext(AppLanguage.wrap(base))
  }

  lateinit var profileStore: ProfileStore
    private set

  /** Shared update checker (checks the GitHub releases API). */
  val updateChecker = UpdateChecker()

  /** Auto update check runs once per app process. */
  var autoUpdateChecked = false

  /** Profile the currently created Activity/ViewModels were built for (to rebuild them on switch). */
  var activeUiProfileId: String? = null

  private val containers = mutableMapOf<String, AppContainer>()

  /** Container of the currently active profile (backs every UI screen/ViewModel). */
  val container: AppContainer
    get() = containerFor(profileStore.activeId)

  /** Returns (creating on demand) the container of any profile; used by the UI and SyncWorker. */
  @Synchronized
  fun containerFor(profileId: String): AppContainer =
    containers.getOrPut(profileId) { AppContainer(this, profileId, profileStore).also { it.start() } }

  override fun onCreate() {
    super.onCreate()
    // Route shared-module logs (OAuth, Drive client, ...) into the in-app diagnostics buffer.
    PageportLog.sink = { tag, message -> DiagLog.log(tag, message) }
    profileStore = ProfileStore(this)
    // Pre-profiles versions scheduled periodic work without a profile id.
    SyncScheduler.cancelLegacy(this)
    // Start every profile once so connected ones get their periodic work (recreated back if needed).
    profileStore.profiles.value.forEach { containerFor(it.id) }
  }

  /**
   * Creates a new profile, optionally pre-filling the OAuth client (never the refresh token) so
   * the user only has to sign in with the other Google account.
   */
  fun createProfile(rawName: String, reuseOAuthClient: Boolean): ProfileInfo? {
    val created = profileStore.create(rawName) ?: return null
    val target = containerFor(created.id)
    if (reuseOAuthClient) {
      val current = container
      target.settings.oauthClientId = current.settings.oauthClientId
      target.settings.oauthClientSecret = current.settings.oauthClientSecret
    }
    return created
  }

  /** Switches the active profile. The caller must recreate the Activity to rebuild the UI. */
  fun switchProfile(profileId: String) {
    if (profileStore.profiles.value.none { it.id == profileId }) return
    profileStore.setActive(profileId)
  }

  /**
   * Deletes a profile's local data (database, settings/tokens, scheduled sync). Files in that
   * profile's Google Drive are not touched. The default profile cannot be deleted.
   */
  @Synchronized
  fun deleteProfile(profileId: String): Boolean {
    if (profileId == ProfileInfo.DEFAULT_PROFILE_ID) return false
    val removed = profileStore.delete(profileId) ?: return false
    SyncScheduler.cancelProfile(this, removed.id)
    containers.remove(removed.id)?.let { runCatching { it.database.close() } }
    runCatching { deleteDatabase(ProfileStore.databaseName(removed.id)) }
    getSharedPreferences(ProfileStore.settingsPrefsName(removed.id), Context.MODE_PRIVATE).edit().clear().commit()
    return true
  }
}
