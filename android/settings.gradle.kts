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
    }
}

rootProject.name = "Mochi"
include(":app")
include(":extension-api")
include(":extension-ui")
include(":extensions:mijia")
include(":extensions:termux")
include(":extensions:webdav")
include(":extensions:homeassistant")
include(":extensions:workbuddy")
include(":extensions:headset")
