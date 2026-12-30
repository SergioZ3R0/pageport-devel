package com.pageport.notes.desktop

import com.pageport.notes.core.AvailableUpdate
import com.pageport.notes.core.UpdateAsset
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

enum class DesktopPackageKind { WINDOWS_MSI, WINDOWS_ZIP, LINUX_DEB, LINUX_RPM, LINUX_ZIP, MACOS_APP_ZIP }

data class DesktopUpdateTarget(val asset: UpdateAsset, val kind: DesktopPackageKind)

data class AppLocation(val appPath: Path, val appDir: Path, val isMacBundle: Boolean)

/**
 * In-app desktop updater: downloads the right release asset and replaces/relaunches the app
 * using a small platform helper after the current process exits. Packaged builds only
 * (`jpackage.app-path` is set); running from Gradle reports that clearly instead of guessing.
 */
object DesktopUpdater {
  private val client =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .build()

  private fun isWindows(osName: String) = osName.contains("win", ignoreCase = true)
  private fun isMac(osName: String) = osName.contains("mac", ignoreCase = true) || osName.contains("darwin", ignoreCase = true)
  private fun isLinux(osName: String) = osName.contains("linux", ignoreCase = true)
  private fun isArm(arch: String) = arch.lowercase().let { it.contains("arm") || it.contains("aarch64") }

  fun currentLocation(): AppLocation? {
    val raw = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() } ?: return null
    val appPath = runCatching { Paths.get(raw).toAbsolutePath().normalize() }.getOrNull() ?: return null
    if (!Files.exists(appPath)) return null
    val os = System.getProperty("os.name").orEmpty()
    if (isMac(os)) {
      var p: Path? = appPath
      while (p != null && !p.fileName.toString().endsWith(".app", ignoreCase = true)) p = p.parent
      val bundle = p ?: return null
      return AppLocation(appPath, bundle, isMacBundle = true)
    }
    val appDir =
      if (isLinux(os)) appPath.parent?.parent ?: appPath.parent
      else appPath.parent
    return appDir?.let { AppLocation(appPath, it, isMacBundle = false) }
  }

  fun isInstalledLocation(appDir: Path): Boolean {
    val normalized = appDir.toAbsolutePath().toString().replace('\\', '/').lowercase()
    if (normalized.startsWith("c:/program files/") || normalized.startsWith("/opt/") || normalized.startsWith("/applications/")) {
      return true
    }
    return !Files.isWritable(appDir)
  }

  private fun linuxUsesDeb(): Boolean =
    runCatching {
      if (Files.exists(Paths.get("/etc/debian_version"))) return@runCatching true
      val osRelease = Paths.get("/etc/os-release")
      if (Files.exists(osRelease)) {
        val text = Files.readString(osRelease).lowercase()
        text.contains("debian") || text.contains("ubuntu") || text.contains("id_like=\"deb")
      } else {
        false
      }
    }.getOrDefault(false)

  fun selectTarget(
    update: AvailableUpdate,
    osName: String = System.getProperty("os.name").orEmpty(),
    arch: String = System.getProperty("os.arch").orEmpty(),
    installed: Boolean,
    debDistro: Boolean = linuxUsesDeb(),
  ): DesktopUpdateTarget? {
    val assets = update.assets
    fun bySuffix(suffix: String): UpdateAsset? = assets.firstOrNull { it.name.endsWith(suffix, ignoreCase = true) }
    val arm = isArm(arch)
    return when {
      isWindows(osName) -> {
        val msi = bySuffix("windows-amd64.msi")
        val zip = bySuffix("windows-amd64.zip")
        when {
          installed && msi != null -> DesktopUpdateTarget(msi, DesktopPackageKind.WINDOWS_MSI)
          zip != null -> DesktopUpdateTarget(zip, DesktopPackageKind.WINDOWS_ZIP)
          msi != null -> DesktopUpdateTarget(msi, DesktopPackageKind.WINDOWS_MSI)
          else -> null
        }
      }
      isMac(osName) -> {
        val suffix = if (arm) "darwin-arm64.zip" else "darwin-amd64.zip"
        bySuffix(suffix)?.let { DesktopUpdateTarget(it, DesktopPackageKind.MACOS_APP_ZIP) }
      }
      isLinux(osName) -> {
        val zip = bySuffix(if (arm) "linux-arm64.zip" else "linux-amd64.zip")
        val deb = bySuffix("_amd64.deb")
        val rpm = bySuffix("x86_64.rpm")
        when {
          installed && !arm && debDistro && deb != null -> DesktopUpdateTarget(deb, DesktopPackageKind.LINUX_DEB)
          installed && !arm && rpm != null -> DesktopUpdateTarget(rpm, DesktopPackageKind.LINUX_RPM)
          zip != null -> DesktopUpdateTarget(zip, DesktopPackageKind.LINUX_ZIP)
          !arm && deb != null -> DesktopUpdateTarget(deb, DesktopPackageKind.LINUX_DEB)
          !arm && rpm != null -> DesktopUpdateTarget(rpm, DesktopPackageKind.LINUX_RPM)
          else -> null
        }
      }
      else -> null
    }
  }

  suspend fun download(asset: UpdateAsset, onProgress: (Int?) -> Unit): Path =
    withContext(Dispatchers.IO) {
      val dir = Files.createTempDirectory("pageport-update")
      val target = dir.resolve(asset.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
      val part = dir.resolve("${target.fileName}.part")
      val request = Request.Builder().url(asset.downloadUrl).header("User-Agent", "Pageport").build()
      client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
        val body = response.body ?: throw IllegalStateException("Empty response body")
        val length = body.contentLength().takeIf { it > 0 }
        Files.newOutputStream(part).use { out ->
          body.byteStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            var lastPercent = -1
            while (true) {
              val read = input.read(buffer)
              if (read < 0) break
              out.write(buffer, 0, read)
              total += read
              val percent = length?.let { ((total * 100L) / it).toInt().coerceIn(0, 100) }
              if (percent != lastPercent) {
                lastPercent = percent ?: -1
                onProgress(percent)
              }
            }
            out.flush()
          }
        }
      }
      if (Files.size(part) <= 0L) throw IllegalStateException("Downloaded update is empty")
      Files.move(part, target, StandardCopyOption.REPLACE_EXISTING)
      target
    }

  /**
   * Extracts the downloaded archive (when needed), writes a platform helper that waits for this
   * process to exit, swaps/installs the app and starts it again. Returns true when the helper
   * was launched (the caller should exit the app right away).
   */
  fun launchInstaller(location: AppLocation, target: DesktopUpdateTarget, downloaded: Path): Boolean {
    val os = System.getProperty("os.name").orEmpty()
    val pid = ProcessHandle.current().pid()
    val work = downloaded.parent
    return when (target.kind) {
      DesktopPackageKind.WINDOWS_MSI -> {
        val script = work.resolve("pageport-update.cmd")
        Files.writeString(
          script,
          """
          @echo off
          :wait
          tasklist /FI "PID eq $pid" 2>NUL | find "$pid" >NUL
          if not errorlevel 1 (
            timeout /t 1 /nobreak >NUL
            goto wait
          )
          msiexec /i "${downloaded.toAbsolutePath()}" /passive /norestart
          start "" "${location.appPath.toAbsolutePath()}"
          del "%~f0"
          """.trimIndent() + "\r\n",
        )
        startDetached(listOf("cmd.exe", "/c", script.toAbsolutePath().toString()), work, minimized = true)
      }
      DesktopPackageKind.WINDOWS_ZIP -> {
        val newRoot = extractAppRoot(downloaded, work, location) ?: return false
        val script = work.resolve("pageport-update.cmd")
        Files.writeString(
          script,
          """
          @echo off
          :wait
          tasklist /FI "PID eq $pid" 2>NUL | find "$pid" >NUL
          if not errorlevel 1 (
            timeout /t 1 /nobreak >NUL
            goto wait
          )
          robocopy "${newRoot.toAbsolutePath()}" "${location.appDir.toAbsolutePath()}" /MIR /NFL /NDL /NJH /NJS /NP >NUL
          start "" "${location.appPath.toAbsolutePath()}"
          del "%~f0"
          """.trimIndent() + "\r\n",
        )
        startDetached(listOf("cmd.exe", "/c", script.toAbsolutePath().toString()), work, minimized = true)
      }
      DesktopPackageKind.LINUX_ZIP, DesktopPackageKind.MACOS_APP_ZIP -> {
        val newRoot = extractAppRoot(downloaded, work, location) ?: return false
        val script = work.resolve("pageport-update.sh")
        val targetDir = location.appDir.toAbsolutePath()
        val launch =
          if (location.isMacBundle) "open \"$targetDir\" >/dev/null 2>&1 &"
          else "\"${location.appPath.toAbsolutePath()}\" >/dev/null 2>&1 &"
        val adminFallback =
          if (location.isMacBundle) {
            """
            if [ -w "$(dirname "$targetDir")" ]; then
              rm -rf "$targetDir" && cp -R "$newRoot" "$targetDir"
            else
              osascript -e 'do shell script "rm -rf \"$targetDir\" && cp -R \"$newRoot\" \"$targetDir\"" with administrator privileges'
            fi
            """.trimIndent()
          } else {
            "rm -rf \"$targetDir\" && cp -R \"$newRoot\" \"$targetDir\""
          }
        Files.writeString(
          script,
          """
          #!/bin/sh
          while kill -0 $pid 2>/dev/null; do sleep 1; done
          $adminFallback
          $launch
          rm -f "${'$'}0"
          """.trimIndent() + "\n",
        )
        script.toFile().setExecutable(true)
        startDetached(listOf("sh", script.toAbsolutePath().toString()), work, minimized = false)
      }
      DesktopPackageKind.LINUX_DEB, DesktopPackageKind.LINUX_RPM -> {
        val script = work.resolve("pageport-update.sh")
        val installCmd =
          if (target.kind == DesktopPackageKind.LINUX_DEB) {
            "dpkg -i \"${downloaded.toAbsolutePath()}\" || (apt-get update && apt-get install -f -y)"
          } else {
            "rpm -U --replacepkgs \"${downloaded.toAbsolutePath()}\" || dnf install -y \"${downloaded.toAbsolutePath()}\""
          }
        Files.writeString(
          script,
          """
          #!/bin/sh
          while kill -0 $pid 2>/dev/null; do sleep 1; done
          if command -v pkexec >/dev/null 2>&1; then
            pkexec sh -c '$installCmd' || xdg-open "${downloaded.toAbsolutePath()}" >/dev/null 2>&1 || true
          elif command -v xdg-open >/dev/null 2>&1; then
            xdg-open "${downloaded.toAbsolutePath()}" >/dev/null 2>&1 || true
          fi
          "${location.appPath.toAbsolutePath()}" >/dev/null 2>&1 &
          rm -f "${'$'}0"
          """.trimIndent() + "\n",
        )
        script.toFile().setExecutable(true)
        startDetached(listOf("sh", script.toAbsolutePath().toString()), work, minimized = false)
      }
    }
  }

  private fun extractAppRoot(zip: Path, work: Path, location: AppLocation): Path? {
    val dest = work.resolve("extracted")
    if (Files.exists(dest)) dest.toFile().deleteRecursively()
    Files.createDirectories(dest)
    ZipInputStream(Files.newInputStream(zip)).use { input ->
      while (true) {
        val entry = input.nextEntry ?: break
        val out = dest.resolve(entry.name).normalize()
        if (!out.startsWith(dest)) throw IllegalStateException("Unsafe path in update archive")
        if (entry.isDirectory) {
          Files.createDirectories(out)
        } else {
          out.parent?.let { Files.createDirectories(it) }
          Files.copy(input, out, StandardCopyOption.REPLACE_EXISTING)
        }
        input.closeEntry()
      }
    }
    if (location.isMacBundle) {
      Files.walk(dest).use { stream ->
        return stream
          .filter { Files.isDirectory(it) && it.fileName?.toString()?.endsWith(".app", ignoreCase = true) == true }
          .sorted(java.util.Comparator.comparingInt<Path> { it.fileName.toString().length })
          .findFirst()
          .orElse(null)
      }
    }
    if (isWindows(System.getProperty("os.name").orEmpty())) {
      Files.walk(dest).use { stream ->
        return stream
          .filter { Files.isRegularFile(it) && it.fileName.toString().equals(location.appPath.fileName.toString(), ignoreCase = true) }
          .findFirst()
          .map { it.parent }
          .orElse(null)
      }
    }
    // Linux app image: extracted/<folder>/bin/<binary> -> return extracted/<folder>.
    Files.walk(dest).use { stream ->
      return stream
        .filter { Files.isRegularFile(it) && it.fileName.toString() == location.appPath.fileName.toString() }
        .findFirst()
        .map { it.parent?.parent ?: dest }
        .orElse(null)
    }
  }

  private fun startDetached(command: List<String>, workDir: Path, minimized: Boolean): Boolean =
    runCatching {
      if (minimized && isWindows(System.getProperty("os.name").orEmpty())) {
        val quoted = command.joinToString(" ") { "\"$it\"" }
        val vbs = workDir.resolve("pageport-update.vbs")
        val vbsString = "\"${quoted.replace("\"", "\"\"")}\""
        Files.writeString(
          vbs,
          "CreateObject(\"WScript.Shell\").Run $vbsString, 0, False\r\n",
        )
        ProcessBuilder("wscript.exe", vbs.toAbsolutePath().toString())
          .directory(workDir.toFile())
          .start()
      } else {
        ProcessBuilder(command)
          .directory(workDir.toFile())
          .redirectOutput(ProcessBuilder.Redirect.DISCARD)
          .redirectError(ProcessBuilder.Redirect.DISCARD)
          .start()
      }
      true
    }.getOrDefault(false)
}
