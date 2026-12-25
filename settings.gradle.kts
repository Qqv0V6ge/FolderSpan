rootProject.name = "FolderSpan"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupByRegex("androidx(?:\\..*)?")
                includeGroupByRegex("com\\.android(?:\\..*)?")
                includeGroupByRegex("com\\.google(?:\\..*)?")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // Centralized dependency repositories remain incubating in Gradle 9.6.1.
    @Suppress("UnstableApiUsage")
    repositories {
        google {
            mavenContent {
                includeGroupByRegex("androidx(?:\\..*)?")
                includeGroupByRegex("com\\.android(?:\\..*)?")
                includeGroupByRegex("com\\.google(?:\\..*)?")
            }
        }
        mavenCentral()
        maven("https://jitpack.io")
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":app:androidApp")
include(":app:desktopApp")
include(":app:shared")
include(":app:webApp")
include(":core")
val hasProMain = file("proMain/build.gradle.kts").isFile
val includePro = providers.gradleProperty("includeProMain").orNull?.toBooleanStrict() ?: hasProMain
if (includePro) {
    check(hasProMain && file("plugin/build.gradle.kts").isFile) {
        "Pro requires both private modules. Run git submodule update --init proMain plugin or use -PincludeProMain=false."
    }
    include(":proMain", ":plugin", ":plugin:quickjs-patched", ":plugin:graphics", ":plugin:worker-graphics")
}
