plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.calorietracker"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "app.calorietracker"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        // Phones (arm64) and the emulator (x86_64). Must match scripts/build-android.sh.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    buildFeatures { compose = true }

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
}
