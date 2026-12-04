plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.delamain.ops"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.delamain.ops"
        minSdk = 29
        ndk { abiFilters += listOf("arm64-v8a") }
        targetSdk = 35
        versionCode = 29
        versionName = "3.2.0-beta1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Permanent release key: CI decodes it from repo secrets into app/release.jks.
    // Without those secrets the build falls back to the debug key so it never breaks.
    val releaseKeystore = rootProject.file("app/release.jks")
    val hasReleaseKey = releaseKeystore.exists() && !System.getenv("DELAMAIN_KEYSTORE_PASSWORD").isNullOrBlank()

    signingConfigs {
        create("release") {
            if (hasReleaseKey) {
                storeFile = releaseKeystore
                storePassword = System.getenv("DELAMAIN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("DELAMAIN_KEY_ALIAS").orEmpty().ifBlank { "delamain" }
                keyPassword = System.getenv("DELAMAIN_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    implementation(platform("androidx.compose:compose-bom:2024.11.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // On-device speech (sherpa-onnx, Apache-2.0). Downloaded by CI into app/libs; never committed.
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))
    // Animated emoji pops (Lottie, Apache-2.0).
    implementation("com.airbnb.android:lottie-compose:6.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
