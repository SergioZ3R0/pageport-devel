package com.pageport.notes.data

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * In-app language override. Choices: system default (first-launch default), English or Spanish
 * (the two bundled string resources). Task statuses in Markdown stay as canonical English keys;
 * only the UI labels are translated.
 */
object AppLanguage {
  const val SYSTEM = "system"
  const val ENGLISH = "en"
  const val SPANISH = "es"
  const val PREFS_KEY = "language"

  val ALL = listOf(SYSTEM, ENGLISH, SPANISH)

  fun normalize(tag: String?): String = if (tag in ALL) tag!! else SYSTEM

  fun storedTag(context: Context): String =
    normalize(
      context
        .getSharedPreferences(ProfileStore.GLOBAL_PREFS, Context.MODE_PRIVATE)
        .getString(PREFS_KEY, SYSTEM)
    )

  private fun targetLocales(tag: String): LocaleList =
    if (tag == SYSTEM) Resources.getSystem().configuration.locales else LocaleList.forLanguageTags(tag)

  /** Wraps a base context with the selected app language (Activity/Application attachBaseContext). */
  fun wrap(base: Context): Context {
    val tag = storedTag(base)
    val locales = targetLocales(tag)
    Locale.setDefault(locales[0])
    val config = Configuration(base.resources.configuration)
    config.setLocales(locales)
    return base.createConfigurationContext(config)
  }

  /** Updates Application resources in place so ViewModel `getString` calls use the new language. */
  fun applyToApplication(app: Context, tag: String) {
    val normalized = normalize(tag)
    val locales = targetLocales(normalized)
    Locale.setDefault(locales[0])
    val config = Configuration(app.resources.configuration)
    config.setLocales(locales)
    @Suppress("DEPRECATION")
    app.resources.updateConfiguration(config, app.resources.displayMetrics)
  }
}
