package com.pageport.notes.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * App log shared by stdout and `<data dir>/pageport.log` (so it can be inspected on Linux even
 * when the app is launched from the desktop menu and stdout goes nowhere). The file is rotated
 * to `pageport.log.1` when it grows past 512 KB.
 */
object DesktopLog {
  private const val MAX_BYTES = 512 * 1024L
  private val stamp = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT) }
  @Volatile private var logFile: Path? = null
  private val monitor = Any()

  fun init(dataDir: Path, version: String) {
    val file = dataDir.resolve("pageport-devel.log")
    logFile = file
    synchronized(monitor) {
      runCatching {
        Files.createDirectories(dataDir)
        if (Files.exists(file) && Files.size(file) > MAX_BYTES) {
          Files.move(file, dataDir.resolve("pageport-devel.log.1"), StandardCopyOption.REPLACE_EXISTING)
        }
        val header =
          "==== Pageport $version starting ${stamp.get()!!.format(Date())} · " +
            "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}) · " +
            "Java ${System.getProperty("java.version")} · dataDir=$dataDir ====\n"
        Files.writeString(file, header, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
      }
    }
  }

  fun path(): Path? = logFile

  fun log(tag: String, message: String) {
    val line = "${stamp.get()!!.format(Date())} [$tag] $message"
    println(line)
    val target = logFile ?: return
    synchronized(monitor) {
      runCatching { Files.writeString(target, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND) }
    }
  }

  /** Last [maxLines] lines of the current log file (or a note when the file is unavailable). */
  fun recentLines(maxLines: Int = 400): String {
    val target = logFile ?: return "Log file not initialised."
    return runCatching {
      if (!Files.exists(target)) "No log entries yet."
      else Files.readAllLines(target).takeLast(maxLines).joinToString("\n")
    }.getOrElse { "Could not read $target: ${it.message}" }
  }
}
