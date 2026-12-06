import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version and update source: see android/version.properties (written by scripts/release.sh).
val versionProps =
    Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }

android {
    namespace = "app.calorietracker"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "app.calorietracker"
        minSdk = 26
        targetSdk = 37
        versionCode = versionProps.getProperty("versionCode").toInt()
        versionName = versionProps.getProperty("versionName")
        buildConfigField("String", "UPDATE_REPO", "\"${versionProps.getProperty("updateRepo", "").trim()}\"")
        // Phones (arm64) and the emulator (x86_64). Must match scripts/build-android.sh.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    buildFeatures {
        compose = true
        buildConfig = true // VERSION_NAME and UPDATE_REPO for the update check
    }

    buildTypes {
        release {
            // Signed with the debug key on purpose (see CLAUDE.md): every APK, debug or release, has the
            // same signature, so updates install over the old app and keep its data. Fine for a personal
            // app that isn't on the Play Store.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Kotlin bindings generated from the Rust core by scripts/build-android.sh.
    sourceSets.getByName("main").kotlin.directories.add("build/generated/uniffi/kotlin")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // ViewModel: keeps screen state across rotation and gives a coroutine scope for DB work.
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // UniFFI's Kotlin bindings call the Rust .so through JNA.
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    // Barcode scanning (M5): CameraX shows the camera and hands frames to zxing-cpp, an open-source
    // barcode decoder (no Google Play Services / ML Kit, works offline).
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("io.github.zxing-cpp:android:3.2.1")
    // Liquid Glass chrome: Backdrop (Kyant0/AndroidLiquidGlass, Apache-2.0) samples the content behind the
    // bars and draws it through AGSL lens/blur/highlight effects (API 33+; blur only on 31-32). It brings
    // Kyant's "shapes" library (G2 continuous corners and capsules, Apache-2.0). Haze was the alternative,
    // but it only blurs: no refraction or specular rim.
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("io.github.kyant0:shapes:1.2.1") // used directly (Capsule, RoundedRectangle), so declared
}
