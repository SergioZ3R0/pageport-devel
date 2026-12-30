plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Optional release signing from env vars (CI) or a local pageport-release.jks in the repo root.
// Falls back to the debug keystore when neither is present (local/dev builds).
val releaseKeystorePath: String? =
  System.getenv("PAGEPORT_KEYSTORE")?.takeIf { it.isNotBlank() }
    ?: rootProject.file("pageport-release.jks").takeIf { it.exists() }?.absolutePath
val releaseStorePassword: String? = System.getenv("PAGEPORT_KEYSTORE_PASSWORD")
val releaseKeyAlias: String = System.getenv("PAGEPORT_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "pageport"
val releaseKeyPassword: String? = System.getenv("PAGEPORT_KEY_PASSWORD") ?: releaseStorePassword

android {
  namespace = "com.pageport.notes"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.pageport.notes.devel"
    minSdk = 26
    targetSdk = 36
    versionCode = 35
    versionName = "1.1.1"
  }

  signingConfigs {
    if (releaseKeystorePath != null && !releaseStorePassword.isNullOrBlank()) {
      create("release") {
        storeFile = file(releaseKeystorePath)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      // CI signs with the release keystore (PAGEPORT_KEYSTORE* env vars). Without it (local dev)
      // fall back to the debug keystore so the APK still installs.
      signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    buildConfig = true
    aidl = false
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.core)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Pageport: networking, background sync, Google authorization, JSON
  implementation(project(":shared"))
  implementation(libs.okhttp)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.play.services.auth)
  implementation(libs.kotlinx.serialization.json)
}
