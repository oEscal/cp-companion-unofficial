pluginManagement {
    repositories {
        google { content { excludeGroupAndSubgroups("org.jetbrains") } }
        if (System.getenv("CP_USE_CENTRAL_MIRROR") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { excludeGroupAndSubgroups("org.jetbrains") } }
        if (System.getenv("CP_USE_CENTRAL_MIRROR") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

rootProject.name = "cp-companion"
include(":app", ":wear", ":wear-shared")
