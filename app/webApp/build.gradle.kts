import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    js {
        browser()
        binaries.executable()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        binaries.executable()
        compilerOptions {
            freeCompilerArgs.add("-Xwasm-use-new-exception-proposal")
        }
    }

    sourceSets {
        val commonMain = getByName("commonMain")
        val jsMain = getByName("jsMain")
        val wasmJsMain = getByName("wasmJsMain")
        val webMain = maybeCreate("webMain")

        webMain.dependsOn(commonMain)
        webMain.resources.srcDir(rootProject.file("core/src/commonMain/composeResources/files/share-file"))
        jsMain.dependsOn(webMain)
        wasmJsMain.dependsOn(webMain)

        commonMain.dependencies {
            implementation(projects.app.shared)
            implementation(projects.core)
            implementation(libs.compose.ui)
            implementation(libs.koin.compose)
            implementation(libs.napier)
        }
    }
}

val linkShareStaticResourcesDir = rootProject.file("core/src/commonMain/composeResources/files/share-file/static")

tasks.register<Copy>("copyLinkShareStaticToJsResources") {
    from(linkShareStaticResourcesDir)
    into(layout.buildDirectory.dir("processedResources/js/main/static"))
}

tasks.register<Copy>("copyLinkShareStaticToWasmJsResources") {
    from(linkShareStaticResourcesDir)
    into(layout.buildDirectory.dir("processedResources/wasmJs/main/static"))
}

tasks.matching { it.name == "jsProcessResources" }.configureEach {
    dependsOn("copyLinkShareStaticToJsResources")
}

tasks.matching { it.name == "wasmJsProcessResources" }.configureEach {
    dependsOn("copyLinkShareStaticToWasmJsResources")
}
