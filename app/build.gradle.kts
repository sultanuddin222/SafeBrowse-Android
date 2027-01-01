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
        // SafeBrowse currently targets the 64-bit ARM phone build.
        // This avoids bundling unused architecture copies of the AI runtimes.
        ndk {
            abiFilters += setOf("arm64-v8a")
        }
        versionCode = 25
        versionName = "0.9.8"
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

android.testOptions.unitTests.isIncludeAndroidResources = true
dependencies {
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("junit:junit:4.13.2")
}
