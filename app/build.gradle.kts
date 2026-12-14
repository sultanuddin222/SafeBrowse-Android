plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.safebrowse.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.safebrowse.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.4.2"
    }

    // This keystore is restored by GitHub Actions from repository secrets.
    // Keep app/safebrowse-release.jks out of version control.
    signingConfigs {
        create("release") {
            storeFile = file("safebrowse-release.jks")
            storePassword = System.getenv("SAFE_BROWSE_KEYSTORE_PASSWORD") ?: ""
            keyAlias = "safebrowse-release"
            keyPassword = System.getenv("SAFE_BROWSE_KEYSTORE_PASSWORD") ?: ""
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }

    androidResources {
        noCompress += "tflite"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("org.tensorflow:tensorflow-lite:2.17.0")
}
