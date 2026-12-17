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
        versionCode = 13
        versionName = "0.8.0"
    }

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
        noCompress += listOf("tflite", "onnx")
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
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
}
