plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.handkey.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.handkey.keyboard"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "2.0"
    }
    signingConfigs {
        create("shared") {
            storeFile = file("handkey.jks")
            storePassword = "handkey123"
            keyAlias = "handkey"
            keyPassword = "handkey123"
        }
    }
    buildTypes {
        val stable = file("handkey.jks").exists()
        val key = signingConfigs.getByName(if (stable) "shared" else "debug")
        debug { signingConfig = key }
        release {
            signingConfig = key
            if (!stable && System.getenv("HANDKEY_FINAL") == null) applicationIdSuffix = ".test"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core:1.13.1")
    implementation("com.android.tools.build:apksig:8.7.3")
}
