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

// :core  = reines Kotlin (Steuer-Engine, Importer, Backup-Kryptografie), ohne Android testbar
// :app   = Android-App (Compose-UI, Room + SQLCipher, Keystore, SAF)
include(":core")
include(":app")
