plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.bedroomcode.glowsmith"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bedroomcode.glowsmith"
        minSdk = 30
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
    }

    // Fixed personal key so every new build installs over the old one
    // (keeps your app colours/settings between updates).
    signingConfigs {
        create("personal") {
            storeFile = file("glowsmith.keystore")
            storePassword = "glowsmith"
            keyAlias = "glowsmith"
            keyPassword = "glowsmith"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("personal")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("personal")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}
