package com.pageport.notes.data

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer with the last sync/auth events. Shown in the app (menu ⋮ → Ver
 * diagnóstico) so problems can be diagnosed without a USB cable or logcat.
 */
object DiagLog {
  private const val MAX_LINES = 600
  private val lines = ArrayDeque<String>()

  fun log(tag: String, message: String) {
    Log.i("Pageport/$tag", message)
    val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date())
    val line = "$stamp [$tag] $message"
    synchronized(lines) {
      lines.addLast(line)
      while (lines.size > MAX_LINES) lines.removeFirst()
    }
  }

  fun dump(): String = synchronized(lines) { lines.joinToString("\n") }

  fun clear() {
    synchronized(lines) { lines.clear() }
  }
}
