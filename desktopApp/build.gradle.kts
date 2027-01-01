import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.compose.multiplatform)
  alias(libs.plugins.compose.compiler)
}

val appVersion = "1.1.5"

val generateAppVersion by tasks.registering {
  val outputDir = layout.buildDirectory.dir("generated/appVersion")
  val versionText = appVersion
  inputs.property("version", versionText)
  outputs.dir(outputDir)
  doLast {
    val dir = outputDir.get().asFile.resolve("com/pageport/notes/desktop")
    dir.mkdirs()
    dir.resolve("AppVersion.kt").writeText(
      "package com.pageport.notes.desktop\n\n/** Generated from desktopApp/build.gradle.kts (appVersion). */\nconst val APP_VERSION = \"$versionText\"\n"
    )
  }
}

kotlin {
  jvmToolchain(17)
  sourceSets["main"].kotlin.srcDir(generateAppVersion)
}

dependencies {
  implementation(project(":shared"))
  implementation(compose.desktop.currentOs)
  implementation(compose.material3)
  implementation(libs.okhttp)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.swing)
  implementation(libs.sqlite.jdbc)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.jna)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
  application {
    mainClass = "com.pageport.notes.desktop.MainKt"
    nativeDistributions {
      targetFormats(TargetFormat.Msi, TargetFormat.Deb, TargetFormat.Rpm)
      packageName = "pageport-devel"
      packageVersion = appVersion
      // Development builds use the pageport-devel name so they can be installed next to stable Pageport.
      description = "Plain-text Markdown notes in your own Google Drive"
      vendor = "SergioZ3R0"
      copyright = "Copyright 2026 SergioZ3R0"
      licenseFile.set(rootProject.file("LICENSE"))
      // sqlite-jdbc loads the JDBC driver dynamically, so jdeps does not detect java.sql.
      modules("java.sql")
      windows {
        iconFile.set(file("icons/pageport.ico"))
        menu = true
        upgradeUuid = "8a7c2f5e-6d4b-4c3a-9e2f-1b0d3c5a7e9f"
      }
      linux {
        iconFile.set(file("icons/pageport.png"))
        appCategory = "Office"
        debMaintainer = "SergioZ3R0 <104630377+SergioZ3R0@users.noreply.github.com>"
        rpmLicenseType = "Apache-2.0"
        menuGroup = "Utility"
      }
      macOS {
        iconFile.set(file("icons/pageport.icns"))
        bundleID = "com.pageport.notes.devel"
      }
    }
  }
}
