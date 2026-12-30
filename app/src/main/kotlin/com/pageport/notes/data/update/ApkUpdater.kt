package com.pageport.notes.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Downloads a release APK into the app cache and opens the Android package installer. */
object ApkUpdater {
  private val client =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .build()

  fun canInstall(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

  fun openInstallPermissionSettings(context: Context) {
    val intent =
      Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
  }

  suspend fun download(context: Context, url: String, onProgress: (Int?) -> Unit): File =
    withContext(Dispatchers.IO) {
      val dir = File(context.cacheDir, "updates").apply { mkdirs() }
      val target = File(dir, "pageport-update.apk")
      val part = File(dir, "pageport-update.apk.part")
      if (part.exists()) part.delete()
      val request = Request.Builder().url(url).header("User-Agent", "Pageport").build()
      client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
        val body = response.body ?: throw IllegalStateException("Empty response body")
        val length = body.contentLength().takeIf { it > 0 }
        part.outputStream().use { out ->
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
      if (part.length() <= 0L) {
        part.delete()
        throw IllegalStateException("Downloaded APK is empty")
      }
      if (target.exists()) target.delete()
      if (!part.renameTo(target)) {
        part.copyTo(target, overwrite = true)
        part.delete()
      }
      target
    }

  fun install(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
    val intent =
      Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    context.startActivity(intent)
  }
}
