package com.pageport.notes.ui.setup

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pageport.notes.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(viewModel: SetupViewModel, onBack: () -> Unit) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  // Retry a deferred token exchange as soon as we are back in the foreground.
  LifecycleResumeEffect(Unit) {
    viewModel.onResumed()
    onPauseOrDispose {}
  }

  val legacyLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
      val data = result.data
      if (result.resultCode == Activity.RESULT_OK && data != null) {
        viewModel.onAuthorizationResult(data)
      } else {
        viewModel.onAuthorizationCancelled()
      }
    }

  LaunchedEffect(Unit) {
    viewModel.events.collect { event ->
      when (event) {
        is SetupEvent.LaunchAuthorization ->
          legacyLauncher.launch(IntentSenderRequest.Builder(event.pendingIntent.intentSender).build())
      }
    }
  }

  BackHandler(onBack = onBack)

  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.setup_title)) },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
          }
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
          ),
      )
    }
  ) { innerPadding ->
    Column(
      modifier =
        Modifier.padding(innerPadding)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(Modifier.padding(14.dp)) {
          Text(
            text =
              if (state.connected) {
                stringResource(
                  R.string.setup_status_connected,
                  state.accountEmail ?: stringResource(R.string.your_google_account),
                )
              } else {
                stringResource(R.string.setup_status_disconnected)
              },
            style = MaterialTheme.typography.titleSmall,
          )
          if (state.connected) {
            Text(
              text = stringResource(if (state.usingByo) R.string.setup_mode_custom else R.string.setup_mode_legacy),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium)
      Text(
        text = stringResource(R.string.setup_steps),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        lineHeight = 18.sp,
      )

      OutlinedTextField(
        value = state.clientId,
        onValueChange = viewModel::onClientIdChange,
        label = { Text(stringResource(R.string.setup_client_id)) },
        singleLine = true,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = state.clientSecret,
        onValueChange = viewModel::onClientSecretChange,
        label = { Text(stringResource(R.string.setup_client_secret)) },
        singleLine = true,
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(),
      )

      if (state.busy) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
          Spacer(Modifier.width(10.dp))
          Text(
            text = stringResource(R.string.setup_waiting_browser),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
          )
          TextButton(onClick = viewModel::cancelSignIn) { Text(stringResource(R.string.cancel)) }
        }
      } else {
        Button(
          onClick = viewModel::signIn,
          enabled = state.clientId.isNotBlank() && state.clientSecret.isNotBlank(),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(stringResource(R.string.setup_sign_in))
        }
      }

      state.message?.let { message ->
        Text(
          text = message,
          style = MaterialTheme.typography.bodyMedium,
          color = if (state.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
      }

      if (state.connected) {
        TextButton(onClick = viewModel::disconnect, modifier = Modifier.fillMaxWidth()) {
          Text(stringResource(R.string.setup_disconnect))
        }
      }

      if (state.legacyAvailable && !state.connected) {
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        TextButton(onClick = viewModel::connectLegacy, modifier = Modifier.fillMaxWidth(), enabled = !state.busy) {
          Text(stringResource(R.string.setup_legacy_button))
        }
      }
    }
  }
}
