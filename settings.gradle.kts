pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io"); content { includeGroup("com.github.NorthernCaptain") } }
    }
}
rootProject.name = "FileBrowser"
include(":app", ":plugin-api", ":plugin-music", ":plugin-gallery", ":plugin-hello", ":plugin-kit", ":plugin-storage", ":plugin-cleaner", ":plugin-network", ":plugin-pdf", ":plugin-links", ":plugin-backup", ":plugin-scan", ":plugin-ai", ":plugin-pdffonts")
