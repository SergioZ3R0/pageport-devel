package com.pageport.notes.ui.setup

import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pageport.notes.AppContainer
import com.pageport.notes.R
import com.pageport.notes.data.auth.GoogleAuthManager
import com.pageport.notes.data.sync.SyncScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SetupUiState(
  val clientId: String = "",
  val clientSecret: String = "",
  val connected: Boolean = false,
  val accountEmail: String? = null,
  val usingByo: Boolean = false,
  val legacyAvailable: Boolean = false,
  val busy: Boolean = false,
  val message: String? = null,
  val messageIsError: Boolean = false,
)

sealed interface SetupEvent {
  data class LaunchAuthorization(val pendingIntent: PendingIntent) : SetupEvent
}

class SetupViewModel(private val container: AppContainer) : ViewModel() {
  private val settings = container.settings
  private val auth = container.authManager
  private val context = container.appContext

  private val _uiState = MutableStateFlow(SetupUiState())
  val uiState: StateFlow<SetupUiState> = _uiState

  private val _events = MutableSharedFlow<SetupEvent>(extraBufferCapacity = 4)
  val events: SharedFlow<SetupEvent> = _events

  private var signInJob: Job? = null

  init {
    _uiState.value =
      SetupUiState(
        clientId = settings.oauthClientId.orEmpty(),
        clientSecret = settings.oauthClientSecret.orEmpty(),
        connected = settings.driveConnected,
        accountEmail = settings.accountEmail,
        usingByo = auth.usesByo(),
        legacyAvailable = settings.legacyAvailable,
      )
  }

  fun onClientIdChange(value: String) {
    _uiState.update { it.copy(clientId = value, message = null) }
  }

  fun onClientSecretChange(value: String) {
    _uiState.update { it.copy(clientSecret = value, message = null) }
  }

  /** Runs the loopback + PKCE sign-in with the pasted Desktop-app OAuth client. */
  fun signIn() {
    val state = _uiState.value
    val clientId = state.clientId.trim()
    val clientSecret = state.clientSecret.trim()
    if (clientId.isEmpty() || clientSecret.isEmpty() || state.busy) return
    signInJob?.cancel()
    signInJob =
      viewModelScope.launch {
        _uiState.update { it.copy(busy = true, message = null, messageIsError = false) }
        when (val outcome = auth.signInWithOAuthClient(clientId, clientSecret)) {
          is GoogleAuthManager.AuthOutcome.Success -> finishSignedIn()
          is GoogleAuthManager.AuthOutcome.AwaitingForeground ->
            _uiState.update {
              it.copy(
                busy = false,
                message = context.getString(R.string.setup_pending_foreground),
                messageIsError = false,
              )
            }
          is GoogleAuthManager.AuthOutcome.Failure ->
            _uiState.update { it.copy(busy = false, message = outcome.message, messageIsError = true) }
          is GoogleAuthManager.AuthOutcome.NeedsResolution ->
            _uiState.update {
              it.copy(busy = false, message = context.getString(R.string.msg_needs_extra_permissions), messageIsError = true)
            }
        }
      }
  }

  /**
   * Called when the screen comes back to the foreground: if the browser already returned an
   * authorization code whose token exchange was deferred (no network while the browser was in
   * front), retry it now, in foreground.
   */
  fun onResumed() {
    if (!auth.hasPendingOAuth() || _uiState.value.busy) return
    signInJob?.cancel()
    signInJob =
      viewModelScope.launch {
        _uiState.update { it.copy(busy = true, message = null, messageIsError = false) }
        when (val outcome = auth.completePendingSignIn()) {
          is GoogleAuthManager.AuthOutcome.Success -> finishSignedIn()
          is GoogleAuthManager.AuthOutcome.Failure ->
            _uiState.update { it.copy(busy = false, message = outcome.message, messageIsError = true) }
          else -> _uiState.update { it.copy(busy = false) }
        }
      }
  }

  private suspend fun finishSignedIn() {
    SyncScheduler.ensurePeriodic(container.appContext, container.profileId)
    container.syncManager.sync()
    _uiState.update {
      it.copy(
        busy = false,
        connected = settings.driveConnected,
        accountEmail = settings.accountEmail,
        usingByo = auth.usesByo(),
        message = context.getString(R.string.setup_success),
        messageIsError = false,
      )
    }
  }

  fun cancelSignIn() {
    signInJob?.cancel()
    signInJob = null
    _uiState.update {
      it.copy(busy = false, message = context.getString(R.string.msg_connection_cancelled), messageIsError = true)
    }
  }

  /** Legacy Play-services fallback (only offered when it worked on this install before). */
  fun connectLegacy() {
    viewModelScope.launch {
      when (val outcome = auth.connect()) {
        is GoogleAuthManager.AuthOutcome.Success -> finishLegacy()
        is GoogleAuthManager.AuthOutcome.NeedsResolution -> _events.emit(SetupEvent.LaunchAuthorization(outcome.pendingIntent))
        is GoogleAuthManager.AuthOutcome.Failure ->
          _uiState.update { it.copy(message = outcome.message, messageIsError = true) }
        is GoogleAuthManager.AuthOutcome.AwaitingForeground -> Unit
      }
    }
  }

  fun onAuthorizationResult(data: Intent) {
    when (val outcome = auth.fromResolutionIntent(data)) {
      is GoogleAuthManager.AuthOutcome.Success -> viewModelScope.launch { finishLegacy() }
      is GoogleAuthManager.AuthOutcome.NeedsResolution ->
        _uiState.update { it.copy(message = context.getString(R.string.msg_needs_extra_permissions), messageIsError = true) }
      is GoogleAuthManager.AuthOutcome.Failure ->
        _uiState.update { it.copy(message = outcome.message, messageIsError = true) }
      is GoogleAuthManager.AuthOutcome.AwaitingForeground -> Unit
    }
  }

  fun onAuthorizationCancelled() {
    _uiState.update { it.copy(message = context.getString(R.string.msg_connection_cancelled), messageIsError = true) }
  }

  private suspend fun finishLegacy() {
    SyncScheduler.ensurePeriodic(container.appContext, container.profileId)
    container.syncManager.sync()
    _uiState.update {
      it.copy(
        connected = settings.driveConnected,
        accountEmail = settings.accountEmail,
        usingByo = auth.usesByo(),
        legacyAvailable = settings.legacyAvailable,
        message = context.getString(R.string.setup_success),
        messageIsError = false,
      )
    }
  }

  fun disconnect() {
    auth.disconnect()
    SyncScheduler.cancelProfile(container.appContext, container.profileId)
    container.syncManager.reset()
    _uiState.update {
      it.copy(
        connected = false,
        accountEmail = null,
        usingByo = false,
        legacyAvailable = settings.legacyAvailable,
        message = context.getString(R.string.msg_disconnected),
        messageIsError = false,
      )
    }
  }
}
