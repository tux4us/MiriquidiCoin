pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MiriquidiCoin"

// :core    = reines Kotlin (Steuer-Engine, Importer, Backup-Kryptografie, Nextcloud-Sync), ohne Android testbar
// :shared  = gemeinsamer Teil beider Apps (Compose-Oberfläche, Room, Repository, Backup)
// :app     = Android-App (SQLCipher, Keystore, WorkManager, Biometrie)
// :desktop = Desktop-App für Linux (KWallet, deb-Paket)
include(":core")
include(":shared")
include(":app")
include(":desktop")
