import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    // KWallet über die Secret-Service-Schnittstelle (D-Bus)
    implementation(libs.dbus.java.core)
    implementation(libs.dbus.java.transport)

    testImplementation(libs.pdfbox)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    System.getProperty("mq.pdfOut")?.let { systemProperty("mq.pdfOut", it) }
}

val mqVersion = providers.gradleProperty("mq.versionName").get()
val mqCode = providers.gradleProperty("mq.versionCode").get()

compose.desktop {
    application {
        mainClass = "io.github.tux4us.miriquidicoin.desktop.MainKt"
        jvmArgs += listOf("-Dmq.versionName=$mqVersion", "-Dmq.versionCode=$mqCode", "-Xmx768m",
            "--enable-native-access=ALL-UNNAMED", "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED")
        nativeDistributions {
            // Bauen: ./gradlew :desktop:packageDeb (JDK 17+ mit jpackage). Auf der ältesten Zielversion bauen (Kubuntu 24.04).
            targetFormats(TargetFormat.Deb)
            packageName = "MiriquidiCoin"
            packageVersion = mqVersion
            description = "Bitcoin-Portfolio und Steuerreport (Deutschland)"
            copyright = "© 2026 tux4us, GPL-3.0-or-later"
            vendor = "tux4us"
            licenseFile.set(rootProject.file("LICENSE"))
            // jdk.localedata: ohne dieses Modul zeigt die App Beträge im englischen Format
            modules("java.instrument", "java.management", "java.naming", "java.sql", "java.xml", "jdk.crypto.ec", "jdk.localedata", "jdk.security.auth", "jdk.unsupported")
            linux {
                packageName = "miriquidicoin"
                iconFile.set(project.file("icons/miriquidicoin.png"))
                shortcut = true // Eintrag im Startmenü
                menuGroup = "Office;Finance;"
                appCategory = "misc"
                debMaintainer = "tux4us@users.noreply.github.com"
            }
        }
    }
}

// Eigene Vorlagen für Startmenü-Eintrag, Installationsskript (packaging/) und Icon.
// Das Icon muss hier unter dem Programmnamen liegen, sonst setzt jpackage beim deb sein Standard-Icon ein.
val debResources by tasks.registering(Sync::class) {
    from("packaging")
    from("icons/miriquidicoin.png") { rename { "MiriquidiCoin.png" } }
    into(layout.buildDirectory.dir("debResources"))
}
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    if (targetFormat == TargetFormat.Deb) {
        inputs.files(debResources)
        freeArgs.addAll("--resource-dir", layout.buildDirectory.dir("debResources").get().asFile.absolutePath)
    }
}
