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

    // Phone build codenames, one per driver set. The codename says which GPU
    // driver that APK is built for: DECKERD = stock driver, Garden = Turnip.
    flavorDimensions += "driver"
    productFlavors {
        create("stock") {
            dimension = "driver"
            buildConfigField("String", "DRIVER_CODENAME", "\"DECKERD\"")
            buildConfigField("String", "DRIVER_LABEL", "\"Stock GPU driver\"")
            buildConfigField("String", "DRIVER_ID", "\"stock\"")
        }
        create("turnip") {
            dimension = "driver"
            buildConfigField("String", "DRIVER_CODENAME", "\"Garden\"")
            buildConfigField("String", "DRIVER_LABEL", "\"Turnip GPU driver\"")
            buildConfigField("String", "DRIVER_ID", "\"turnip\"")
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
}
