plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.floatingnav"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.floatingnav"
        minSdk = 21
        targetSdk = 34
        versionCode = 7
        versionName = "1.6"
    }

    // Every build is signed with the same key, so a new APK installs over the old one
    // (no uninstall needed) and Android keeps the permissions you already gave the app.
    signingConfigs {
        create("shared") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
