import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // Kotlin support is built into AGP 9+, no separate kotlin-android plugin needed.
}

// Upload key for Google Play, kept outside the repo. Point elsewhere with
// -PenergiSigningProperties=/path/to/file. Without the file, release builds are unsigned.
val signingPropertiesFile = file(
    providers.gradleProperty("energiSigningProperties").orNull
        ?: "${System.getProperty("user.home")}/.android/keystores/energi-upload.properties",
)
val signingProperties = Properties().apply {
    if (signingPropertiesFile.exists()) signingPropertiesFile.inputStream().use { load(it) }
}

android {
    // The code's package; independent of applicationId and safe to leave as is.
    namespace = "com.example.nearestcirclek"
    compileSdk = 37

    defaultConfig {
        // The Play package name. It can never change once the app is on Google Play.
        applicationId = "io.github.hbakesson.energi"
        minSdk = 29 // Android Automotive OS 10+; the 2024 XC40 runs a newer AAOS release.
        targetSdk = 37
        versionCode = 5 // bump for every upload to Play
        versionName = "1.0.0"
    }

    signingConfigs {
        if (signingProperties.isNotEmpty()) {
            create("upload") {
                storeFile = file(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("upload")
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
