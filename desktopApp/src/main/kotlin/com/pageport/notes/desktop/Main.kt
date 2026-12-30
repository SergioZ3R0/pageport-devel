package com.pageport.notes.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.pageport.notes.core.PageportLog
import com.pageport.notes.core.ThemeCatalog
import kotlinx.coroutines.delay

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
  DesktopLog.init(DesktopStore.dataDir(), APP_VERSION)
  PageportLog.sink = { tag, message -> DesktopLog.log(tag, message) }
  application {
    val env = remember { DesktopEnvironment() }
    val activeId = env.activeProfileId
    val container = remember(activeId) { DesktopContainer(env.profileDir(activeId)) }
    val controller = remember(activeId) { DesktopController(container, env, onExit = ::exitApplication) }
    val systemDark = remember { systemPrefersDark() }
    DisposableEffect(activeId) {
      onDispose { controller.dispose() }
    }
    val profile = env.activeProfile
    val windowTitle = if (profile.isDefault) "pageport-devel" else "pageport-devel - ${profile.name}"
    // Linux window managers cannot recolour native decorations with the app theme, so draw
    // our own client-side title bar there (like Zed). Windows uses the native bar via DWM.
    val useCustomTitleBar = remember { System.getProperty("os.name").orEmpty().startsWith("Linux", ignoreCase = true) }
    Window(
      onCloseRequest = ::exitApplication,
      title = windowTitle,
      icon = painterResource("pageport.png"),
      state = rememberWindowState(width = 1120.dp, height = 780.dp),
      decoration = if (useCustomTitleBar) WindowDecoration.Undecorated() else WindowDecoration.SystemDefault,
      onPreviewKeyEvent = { event ->
        if (event.type == KeyEventType.KeyDown && event.isCtrlPressed) {
          when {
            event.key == Key.V && event.isShiftPressed -> {
              controller.togglePreview()
              true
            }
            event.key == Key.N && event.isShiftPressed -> {
              controller.showNewFolderDialog = true
              true
            }
            event.key == Key.N -> {
              controller.newNote()
              true
            }
            event.key == Key.S -> {
              controller.refreshNow()
              true
            }
            event.key == Key.B -> {
              controller.toggleSidebar()
              true
            }
            event.key == Key.W -> {
              controller.activeNoteId?.let { controller.closeTab(it) }
              true
            }
            event.key == Key.P -> {
              controller.requestSearchFocus()
              true
            }
            else -> false
          }
        } else {
          false
        }
      },
    ) {
      val composeWindow = window
      val palette = ThemeCatalog.resolve(controller.themePreference, systemDark)
      LaunchedEffect(palette.id, composeWindow) {
        var attempts = 0
        while (composeWindow.windowHandle == 0L && attempts < 40) {
          delay(50)
          attempts++
        }
        WindowTheme.apply(composeWindow.windowHandle, palette)
      }
      DesktopTheme(themePreference = controller.themePreference, systemDark = systemDark) {
        if (useCustomTitleBar) {
          Column(Modifier.fillMaxSize()) {
            CustomTitleBar(title = windowTitle, window = composeWindow, onClose = ::exitApplication)
            Box(Modifier.weight(1f).fillMaxWidth()) { DesktopApp(controller) }
          }
        } else {
          DesktopApp(controller)
        }
      }
    }
  }
}
