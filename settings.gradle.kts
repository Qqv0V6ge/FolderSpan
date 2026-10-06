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
// 默认包含 Pro；插件子模块已初始化时才接入插件和 QuickJS。
// no-pro 传入 -PincludeProMain=false，一并移除 Pro、插件和 QuickJS。
if (providers.gradleProperty("includeProMain").orNull != "false") {
    include(":proMain")
    if (file("plugin/build.gradle.kts").isFile) {
        include(":plugin")
        include(":plugin:quickjs-patched")
        include(":plugin:graphics")
        include(":plugin:worker-graphics")
    }
}
