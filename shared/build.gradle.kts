import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Gemeinsamer Teil von Android- und Desktop-App: Oberfläche, Datenbank, Repository, Nextcloud-Sync, Backup.
// Beide Ziele laufen auf der JVM, deshalb darf commonMain java.* verwenden (java.time, BigDecimal, okhttp).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

kotlin {
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    android {
        namespace = "io.github.tux4us.miriquidicoin.shared"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 29
        androidResources { enable = true }
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            // Compose Multiplatform: auf Android sind das die normalen androidx.compose-Bibliotheken
            api(libs.cmp.ui)
            api(libs.cmp.foundation)
            api(libs.cmp.material3)
            api(libs.cmp.navigation)
            api(libs.cmp.lifecycle.viewmodel)
            api(libs.cmp.lifecycle.runtime)
            api(libs.room.runtime)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.room.ktx)
        }
        val desktopMain by getting {
            // Icons und Schriften liegen nur einmal im Projekt
            resources.srcDir("src/androidMain/res")
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.androidx.sqlite)
                implementation(libs.sqlite.jdbc.crypt)
                implementation(libs.pdfbox)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.junit.jupiter)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    add("kspAndroid", libs.room.compiler)
    add("kspDesktop", libs.room.compiler)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
