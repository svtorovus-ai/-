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
        // запасне дзеркало Maven Central
        gradlePluginPortal()
    }
}
rootProject.name = "CallNotes"
include(":app")
