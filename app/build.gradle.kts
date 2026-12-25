plugins {
    alias(libs.plugins.android.application)
    // AGP 9 bringt Kotlin-Unterstützung mit (built-in Kotlin), daher kein org.jetbrains.kotlin.android.
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.tux4us.miriquidicoin"
    // Compose 1.13 / Material3 1.5 / Navigation 2.10 / Biometric 1.4 verlangen compileSdk 37.1 bzw. 36.1+.
    // compileSdk betrifft nur, gegen welche APIs kompiliert wird; targetSdk und minSdk bleiben davon unberührt.
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.tux4us.miriquidicoin"
        minSdk = 29 // Android 10
        targetSdk = 36
        // Version: nur in gradle.properties ändern (gilt für Android und Desktop)
        versionCode = providers.gradleProperty("mq.versionCode").get().toInt()
        versionName = providers.gradleProperty("mq.versionName").get()
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signatur: siehe README, Abschnitt "Release-APK signieren"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

dependencies {
    // Oberfläche, Datenbank, Sync: gemeinsam mit der Desktop-App. Compose, Room, Navigation und Lifecycle kommen darüber mit.
    implementation(project(":shared"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)

    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.kotlinx.coroutines.android)
}
