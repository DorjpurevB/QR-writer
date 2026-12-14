plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// CI passes the build number so each new APK installs over the old one.
val buildNumber = (System.getenv("BUILD_NUMBER") ?: "1").toInt()

android {
    namespace = "app.scanwrite"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.scanwrite"
        minSdk = 24
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // 64-bit ARM phones only (every phone from roughly 2017 on): keeps the APK small.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        // One fixed key, so updates install over the previous version.
        // CI uses the secrets below when they exist, otherwise the key in this repo.
        create("release") {
            val ksFile = System.getenv("KEYSTORE_FILE")
            storeFile = if (ksFile != null) file(ksFile) else file("scanwrite.keystore")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "scanwrite"
            keyAlias = System.getenv("KEY_ALIAS") ?: "scanwrite"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "scanwrite"
        }
    }

    buildTypes {
        release {
            // Strip unused library code and resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    lint {
        // Don't let lint warnings block the APK.
        abortOnError = false
        checkReleaseBuilds = false
    }

    buildFeatures {
        viewBinding = true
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
    val camerax = "1.4.1"
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.camera:camera-mlkit-vision:$camerax")
    // Bundled model: works offline, no Google Play download on first run.
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // OCR model comes from Google Play services (downloaded once), so it adds almost nothing to the APK.
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
