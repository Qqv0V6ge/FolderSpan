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
val sqlJsRuntimeFiles = listOf("sql-wasm.js", "sql-wasm.wasm")

tasks.register<Copy>("copyLinkShareStaticToJsResources") {
    from(linkShareStaticResourcesDir)
    into(layout.buildDirectory.dir("processedResources/js/main/static"))
}

tasks.register<Copy>("copyLinkShareStaticToWasmJsResources") {
    from(linkShareStaticResourcesDir)
    into(layout.buildDirectory.dir("processedResources/wasmJs/main/static"))
}

tasks.register<Copy>("copySqlJsWorkerToJsResources") {
    from(rootProject.file("app/shared/src/jsMain/resources")) {
        include("sqljs.worker.js")
    }
    into(layout.buildDirectory.dir("processedResources/js/main"))
}

tasks.register<Copy>("copySqlJsWorkerToWasmJsResources") {
    from(rootProject.file("app/shared/src/wasmJsMain/resources")) {
        include("sqljs.worker.js")
    }
    into(layout.buildDirectory.dir("processedResources/wasmJs/main"))
}

tasks.register<Copy>("copySqlJsRuntimeToJsResources") {
    dependsOn(":kotlinNpmInstall")
    from(rootProject.layout.buildDirectory.dir("js/node_modules/sql.js/dist")) {
        include(sqlJsRuntimeFiles)
    }
    into(layout.buildDirectory.dir("processedResources/js/main"))
}

tasks.register<Copy>("copySqlJsRuntimeToWasmJsResources") {
    dependsOn(":kotlinWasmNpmInstall")
    from(rootProject.layout.buildDirectory.dir("wasm/node_modules/sql.js/dist")) {
        include(sqlJsRuntimeFiles)
    }
    into(layout.buildDirectory.dir("processedResources/wasmJs/main"))
}

tasks.matching { it.name == "jsProcessResources" }.configureEach {
    dependsOn("copyLinkShareStaticToJsResources")
    dependsOn("copySqlJsWorkerToJsResources")
    dependsOn("copySqlJsRuntimeToJsResources")
}

tasks.matching { it.name == "wasmJsProcessResources" }.configureEach {
    dependsOn("copyLinkShareStaticToWasmJsResources")
    dependsOn("copySqlJsWorkerToWasmJsResources")
    dependsOn("copySqlJsRuntimeToWasmJsResources")
}
