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
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "Skalda-Android"

include(
    ":core-model",
    ":core-rust",
    ":core-crypto",
    ":core-database",
    ":core-storage",
    ":core-p2p",
    ":core-designsystem",
    ":feature-workspace",
    ":feature-editor",
    ":feature-database",
    ":feature-p2p",
    ":feature-settings",
    ":app"
)
