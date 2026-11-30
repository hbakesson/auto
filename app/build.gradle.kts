plugins {
    alias(libs.plugins.android.application)
    // Kotlin support is built into AGP 9+, no separate kotlin-android plugin needed.
}

android {
    namespace = "com.example.nearestcirclek"
    compileSdk = 37

    defaultConfig {
        // NOTE: "com.example.*" is rejected by Google Play. Change before uploading.
        applicationId = "com.example.nearestcirclek"
        minSdk = 29 // Android Automotive OS 10+; the 2024 XC40 runs a newer AAOS release.
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.automotive)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    // android.jar stubs org.json in local unit tests; use the real implementation.
    testImplementation(libs.org.json)
}
