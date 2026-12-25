plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.tara.browser"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tara.browser"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"
        vectorDrawables { useSupportLibrary = true }
        // GeckoView ships native libraries for every ABI; Rustara targets arm64.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            // R8 + resource shrinking; signed with the debug key so the
            // optimized build installs directly on a test device.
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // UniFFI 0.33 Kotlin bindings load the Rust cdylib through JNA.
    implementation("net.java.dev.jna:jna:5.15.0@aar")
    // Rasterizes synced SVG favicons/data-URL icons on every API level.
    implementation("com.caverock:androidsvg-aar:1.4")
    // Mozilla GeckoView: the browser engine + WebExtensions (Firefox add-ons).
    implementation("org.mozilla.geckoview:geckoview:146.0.20251217121356")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
