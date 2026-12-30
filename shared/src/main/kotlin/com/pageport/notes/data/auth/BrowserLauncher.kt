package com.pageport.notes.data.auth

/** Opens a URL in the platform's system browser (Chrome Custom Tabs on Android, default browser on desktop). */
fun interface BrowserLauncher {
  suspend fun open(url: String)
}
