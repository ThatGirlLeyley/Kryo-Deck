plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "to.kryo.kryodeck"
    compileSdk = 35

    defaultConfig {
        applicationId = "to.kryo.kryodeck"
        minSdk = 26
        targetSdk = 35
        // CI passes the workflow run number, so every build is newer than the last.
        versionCode = System.getenv("KRYODECK_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "0.1.0"
        ndk {
            // The runtime (Box64, and later Wine) is arm64 only.
            abiFilters += "arm64-v8a"
        }
    }

    packaging {
        jniLibs {
            // Extract native libs to the native library folder so Box64 can be executed.
            useLegacyPackaging = true
        }
    }

    androidResources {
        // snow-wine.zip is already compressed; store it as is.
        noCompress += "zip"
    }

    // One fixed key for every build. CI writes android/kryodeck.keystore from the
    // KRYODECK_KEYSTORE_BASE64 GitHub secret (the file is not in the repo; the
    // password comes from KRYODECK_KEYSTORE_PASSWORD or defaults to "kryodeck").
    // Android only installs an update over an app with the same key, so this must
    // stay the same across builds.
    val signingPassword = System.getenv("KRYODECK_STORE_PASSWORD")?.ifBlank { null } ?: "kryodeck"
    signingConfigs {
        create("kryo") {
            storeFile = file("../kryodeck.keystore")
            storePassword = signingPassword
            keyAlias = "kryodeck"
            keyPassword = signingPassword
        }
    }

    // Phone build codenames, one per driver set.
    // DECKARD = on-device GPU driver for phone hardware (Mali main branch; other
    //   phone GPU branches, like Apple, can sit under the same codename later).
    // Garden  = on-device driver for other handhelds that are not phone-based.
    flavorDimensions += "driver"
    productFlavors {
        // Each channel has its own build number, kept in kryodeck/builds.json and
        // passed by CI. versionCode stays the workflow run number, so Android
        // always accepts an update (and one channel over the other).
        create("deckard") {
            dimension = "driver"
            buildConfigField("String", "DRIVER_CODENAME", "\"DECKARD\"")
            buildConfigField("String", "DRIVER_LABEL", "\"Phone GPU driver (Mali, on-device)\"")
            buildConfigField("String", "DRIVER_ID", "\"deckard\"")
            buildConfigField("int", "BUILD_NUMBER", (System.getenv("KRYODECK_DECKARD_BUILD")?.toIntOrNull() ?: 0).toString())
        }
        create("garden") {
            dimension = "driver"
            buildConfigField("String", "DRIVER_CODENAME", "\"Garden\"")
            buildConfigField("String", "DRIVER_LABEL", "\"Handheld driver (other handhelds)\"")
            buildConfigField("String", "DRIVER_ID", "\"garden\"")
            buildConfigField("int", "BUILD_NUMBER", (System.getenv("KRYODECK_GARDEN_BUILD")?.toIntOrNull() ?: 0).toString())
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.get("kryo")
        }
        debug {
            signingConfig = signingConfigs.get("kryo")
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
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.15.0")
    // QR scanning for Kryoto Desktop's kryoto://pair code.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Install from kryo.to: unpack .7z game files (Apache-2.0; xz is needed for LZMA/LZMA2).
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")
}
