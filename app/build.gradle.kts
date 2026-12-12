plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.compose")
  id("com.google.devtools.ksp")
}

android {
  namespace = "io.github.cstone1983.pantry"
  compileSdk = 36

  defaultConfig {
    applicationId = "io.github.cstone1983.pantry"
    minSdk = 26
    targetSdk = 36
    // Installed builds come from cstone1983/app-builder, which builds :app:assembleRelease
    // unsigned and overrides these: versionCode = its base + run number, versionName =
    // "<versionName>.<run>". Keep versionName plain dotted numbers and versionCode below 1000.
    versionCode = 1
    versionName = "0.1"
    // Where Authentik sends the sign-in back: io.github.cstone1983.pantry:/oauth2redirect
    manifestPlaceholders["appAuthRedirectScheme"] = "io.github.cstone1983.pantry"
  }

  buildTypes {
    // No signingConfig: app-builder signs the release with the one shared release key.
    release {
      isDebuggable = false
      isMinifyEnabled = false
      isShrinkResources = false
    }
  }

  buildFeatures { compose = true }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { test ->
        test.testLogging {
          events("failed")
          exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
      }
    }
  }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
  val bom = platform("androidx.compose:compose-bom:2024.09.00")
  implementation(bom)
  implementation("androidx.core:core-ktx:1.18.0")
  implementation("androidx.activity:activity-compose:1.10.1")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
  implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
  implementation("androidx.compose.foundation:foundation")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-extended")
  implementation("androidx.compose.ui:ui")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

  implementation("androidx.room:room-runtime:2.7.0")
  implementation("androidx.room:room-ktx:2.7.0")
  ksp("androidx.room:room-compiler:2.7.0")

  implementation("androidx.work:work-runtime-ktx:2.10.1")

  // Sign-in to the household server (Authentik, OAuth with PKCE) in the phone's browser.
  implementation("net.openid:appauth:0.11.1")

  implementation("androidx.camera:camera-camera2:1.5.0")
  implementation("androidx.camera:camera-lifecycle:1.5.0")
  implementation("androidx.camera:camera-view:1.5.0")
  // Bundled model: works offline and without Google Play services.
  implementation("com.google.mlkit:barcode-scanning:17.3.0")

  debugImplementation(bom)
  debugImplementation("androidx.compose.ui:ui-test-manifest")

  testImplementation(bom)
  testImplementation("androidx.compose.ui:ui-test-junit4")
  testImplementation("androidx.test:core:1.6.1")
  testImplementation("androidx.test.ext:junit:1.3.0")
  testImplementation("junit:junit:4.13.2")
  // The real org.json, since plain unit tests only get the empty Android stub.
  testImplementation("org.json:json:20240303")
  testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
  testImplementation("org.robolectric:robolectric:4.16.1")
  testImplementation("androidx.room:room-testing:2.7.0")
}
