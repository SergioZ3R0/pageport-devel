package com.pageport.notes.data.sync

import android.content.Context
import com.pageport.notes.R
import com.pageport.notes.core.AuthRequiredException
import com.pageport.notes.core.NoteLocalStore
import com.pageport.notes.core.RemoteNoteStore
import com.pageport.notes.core.SyncEngine
import com.pageport.notes.core.SyncException
import com.pageport.notes.core.SyncSummary
import com.pageport.notes.data.DiagLog
import com.pageport.notes.data.Settings
import com.pageport.notes.data.auth.GoogleAuthManager
import com.pageport.notes.data.drive.DriveAccount
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface SyncState {
  data object Idle : SyncState

  data object Syncing : SyncState

  data class Success(val summary: SyncSummary, val at: Long) : SyncState

  data class Error(val message: String) : SyncState

  data object NeedsAuth : SyncState
}

/** Serializes sync runs (UI button, foreground open, WorkManager) and exposes the latest state. */
class SyncManager(
  private val local: NoteLocalStore,
  private val settings: Settings,
  private val auth: GoogleAuthManager,
  private val context: Context,
  private val remoteFactory: (suspend (forceRefresh: Boolean) -> String?) -> RemoteNoteStore,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val mutex = Mutex()
  private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
  val state: StateFlow<SyncState> = _state

  fun isConnected(): Boolean = settings.driveConnected

  suspend fun sync(): SyncState =
    mutex.withLock {
      if (!settings.driveConnected) {
        _state.value = SyncState.NeedsAuth
        return SyncState.NeedsAuth
      }
      _state.value = SyncState.Syncing
      val result =
        try {
          val remote = remoteFactory { forceRefresh -> auth.accessToken(forceRefresh) }
          val summary =
            SyncEngine(
                local = local,
                remote = remote,
                clock = clock,
                logger = { message -> DiagLog.log("Sync", message) },
              )
              .sync()
          val now = clock()
          settings.lastSyncAt = now
          DiagLog.log("Sync", "OK $summary")
          if (settings.accountEmail.isNullOrBlank()) {
            // Google doesn't always return the account email with the authorization result.
            auth.accessToken()?.let { token -> DriveAccount.fetchEmail(token) }?.let { email ->
              settings.accountEmail = email
            }
          }
          SyncState.Success(summary, now)
        } catch (e: AuthRequiredException) {
          DiagLog.log("Sync", "needs authorization: ${e.message}")
          SyncState.NeedsAuth
        } catch (e: IOException) {
          DiagLog.log("Sync", "network error: ${e.message}")
          SyncState.Error(context.getString(R.string.err_no_connection))
        } catch (e: SyncException) {
          DiagLog.log("Sync", "error: ${e.message}")
          SyncState.Error(e.message ?: context.getString(R.string.err_sync))
        } catch (e: CancellationException) {
          _state.value = SyncState.Idle
          throw e
        } catch (e: Exception) {
          DiagLog.log("Sync", "unexpected error: ${e.javaClass.simpleName}: ${e.message}")
          SyncState.Error(context.getString(R.string.err_unexpected_sync))
        }
      _state.value = result
      result
    }

  fun reset() {
    _state.value = SyncState.Idle
  }

  fun report(message: String) {
    _state.value = SyncState.Error(message)
  }

  private companion object {
    const val TAG = "PageportSync"
  }
}
