plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.compose")
}

android {
  namespace = "cc.snapcopy.app"

  compileSdk {
    version = release(37) { minorApiLevel = 1 }
  }

  defaultConfig {
    applicationId = "cc.snapcopy.app"
    minSdk = 26

    // Android 16 is the Play target for this release.
    //noinspection OldTargetApi
    targetSdk = 36
    versionCode = 17
    versionName = "2.1.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  buildFeatures { compose = true }

  packaging.jniLibs {
    // AndroidX distributes this library with symbols already stripped for all four ABIs.
    keepDebugSymbols += "**/libandroidx.graphics.path.so"

    // JNA also bundles legacy ABIs for which neither libsodium nor the QR decoder ships.
    excludes += setOf(
      "**/armeabi/libjnidispatch.so",
      "**/mips/libjnidispatch.so",
      "**/mips64/libjnidispatch.so",
    )
  }

  testOptions.unitTests.isIncludeAndroidResources = true

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
}

kotlin.compilerOptions {
  jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
  val lifecycleVersion = "2.11.1"
  val coilVersion = "3.7.0"
  val okhttpVersion = "5.5.1"
  val cameraXVersion = "1.7.0"

  // Instrumented tests resolve runtime dependencies separately from the app.
  listOf("implementation", "androidTestImplementation").forEach { configuration ->
    add(configuration, platform("androidx.compose:compose-bom:2026.12.00"))
  }

  implementation("androidx.activity:activity-compose:1.13.1")
  implementation("androidx.core:core-ktx:1.20.0")
  implementation("androidx.lifecycle:lifecycle-viewmodel:$lifecycleVersion")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:$lifecycleVersion")
  implementation("androidx.compose.foundation:foundation")
  implementation("androidx.compose.material3:material3")
  implementation("io.coil-kt.coil3:coil-compose:$coilVersion")
  implementation("io.coil-kt.coil3:coil-network-okhttp:$coilVersion")
  implementation("com.squareup.okhttp3:okhttp:$okhttpVersion")

  // Secure Share v2 uses the same libsodium primitives as the web client.
  implementation("com.goterl:lazysodium-android:5.2.0@aar")
  implementation("net.java.dev.jna:jna:5.19.1@aar")

  implementation("androidx.camera:camera-camera2:$cameraXVersion")
  implementation("androidx.camera:camera-view:$cameraXVersion")
  implementation("androidx.camera:camera-mlkit-vision:$cameraXVersion")
  implementation("com.google.mlkit:barcode-scanning:17.3.0")

  testImplementation("junit:junit:4.13.2")
  testImplementation("com.squareup.okhttp3:mockwebserver3:$okhttpVersion")
  testImplementation("org.json:json:20261213")
  testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
  testImplementation("org.robolectric:robolectric:4.18.1")

  androidTestImplementation("androidx.compose.ui:ui-test-junit4")
  androidTestImplementation("androidx.test.ext:junit:1.3.0")
  androidTestImplementation("androidx.test:runner:1.7.0")
  androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")

  debugImplementation("androidx.compose.ui:ui-tooling-preview")
  debugImplementation("androidx.compose.ui:ui-tooling")
  debugImplementation("androidx.compose.ui:ui-test-manifest")
}
