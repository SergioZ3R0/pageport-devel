package com.pageport.notes

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pageport.notes.core.ThemeCatalog
import com.pageport.notes.data.AppLanguage
import com.pageport.notes.ui.theme.PageportTheme

class MainActivity : ComponentActivity() {
  override fun attachBaseContext(newBase: Context) {
    super.attachBaseContext(AppLanguage.wrap(newBase))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val app = application as PageportApp
    val container = app.container
    // Activity.recreate() keeps the ViewModelStore. When the active profile changed, wipe it so
    // every ViewModel (and its repository/sync manager) is rebuilt for the new profile's DB.
    if (app.activeUiProfileId != container.profileId) {
      viewModelStore.clear()
      app.activeUiProfileId = container.profileId
    }
    val profileStore = app.profileStore
    setContent {
      // Theme is global: shared by every profile.
      val themePreference by profileStore.themeFlow.collectAsStateWithLifecycle()
      val systemDark = isSystemInDarkTheme()
      val isDark = ThemeCatalog.resolve(themePreference, systemDark).isDark
      // Keep status/navigation bar icons readable for the chosen theme, not only the system one.
      LaunchedEffect(isDark) {
        val style =
          if (isDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
          } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
          }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
      }
      PageportTheme(themePreference = themePreference, darkTheme = systemDark) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation() }
      }
    }
  }
}
