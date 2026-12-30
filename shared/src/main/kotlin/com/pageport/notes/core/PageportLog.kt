package com.pageport.notes.core

/**
 * Tiny logging facade so the shared module can log through the platform logger
 * (Android: DiagLog ring buffer / Logcat; desktop: console + diagnostics file).
 */
object PageportLog {
  @Volatile var sink: ((tag: String, message: String) -> Unit)? = null

  fun log(tag: String, message: String) {
    val current = sink
    if (current != null) current(tag, message) else println("[$tag] $message")
  }
}
