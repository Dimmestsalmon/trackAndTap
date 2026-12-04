pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "TrackAndTap"
include(":app")
// Desktop contributors can build without an Android SDK using -PskipAndroid=true.
if (!providers.gradleProperty("skipAndroid").isPresent) include(":androidApp")
