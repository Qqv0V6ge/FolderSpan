import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val includePlugin = findProject(":plugin") != null
if (includePlugin) apply(from = rootProject.file("plugin/graphics/worker-test/runtime-compat.gradle.kts"))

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

    applyDefaultHierarchyTemplate()

    targets.withType<KotlinJsIrTarget>().all {
        val targetName = name
        compilations.all { binaries.all {
            val mode = when {
                linkSyncTask.name.contains("DevelopmentExecutable") -> "Development"
                linkSyncTask.name.contains("ProductionExecutable") -> "Production"
                else -> null
            }
            if (includePlugin && mode != null) linkSyncTask.configure {
                val skikoRuntime = tasks.named<Sync>("preparePluginSkikoRuntime${targetName.replaceFirstChar(Char::uppercaseChar)}")
                dependsOn(skikoRuntime)
                from.from(skikoRuntime.map { it.destinationDir })
                dependsOn(":plugin:packagePluginGraphicsWorker${targetName.replaceFirstChar(Char::uppercaseChar)}$mode")
                from.from(project(":plugin").layout.buildDirectory.dir("generated/worker-graphics/$targetName/${mode.lowercase()}"))
                from.from(rootProject.file("plugin/graphics/src/webMain/resources"))
            }
        } }
    }

    sourceSets {
        val commonMain = getByName("commonMain")
        val webMain = getByName("webMain")

        webMain.resources.srcDir(rootProject.file("core/src/commonMain/composeResources/files/share-file"))
        if (rootProject.findProject(":proMain") == null) {
            webMain.resources.srcDir(rootProject.tasks.named("prepareLicenseBundle"))
        }

        commonMain.dependencies {
            implementation(projects.app.shared)
            implementation(projects.core)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.koin.compose)
            implementation(libs.napier)
        }
    }
}

tasks.withType<KotlinWebpack>().matching { it.name.endsWith("ProductionWebpack") }.configureEach {
    sourceMaps = false
}

// Inline source maps make the Pro JS bundle expensive to parse before the login screen can render.
if (findProject(":proMain") != null) {
    val debugMaps = providers.gradleProperty("proWebSourceMaps").map { it.toBooleanStrict() }.orElse(false)
    tasks.withType<KotlinWebpack>().matching { it.name == "jsBrowserDevelopmentWebpack" }.configureEach {
        sourceMaps = debugMaps.get()
    }
}
if (includePlugin) {
    tasks.withType<KotlinWebpack>().configureEach {
        inputs.file(rootProject.file("plugin/webpack-worker-resources.cjs"))
    }
    // Webpack carries the Worker sidecars as assets and ProcessResources carries their originals.
    val quickJsFiles = setOf("quickjs-custom/LICENSE", "quickjs-custom/emscripten-module.mjs", "quickjs-custom/emscripten-module.wasm")
    val workerSource = rootProject.layout.projectDirectory.dir("plugin/src/webMain/resources")
    val webDistributions = setOf(
        "jsBrowserDistribution", "wasmJsBrowserDistribution",
        "jsBrowserDevelopmentExecutableDistribution", "wasmJsBrowserDevelopmentExecutableDistribution",
    )
    tasks.withType<AbstractCopyTask>().matching { it.name in webDistributions }.configureEach {
        inputs.files(quickJsFiles.map { workerSource.file(it) })
        eachFile {
            val resource = relativePath.pathString
            if (resource in quickJsFiles) {
                check(file.readBytes().contentEquals(workerSource.file(resource).asFile.readBytes())) {
                    "The Web distribution QuickJS resource differs from its production input: $resource"
                }
                duplicatesStrategy = DuplicatesStrategy.EXCLUDE
            }
        }
    }
    // Rebuilt graphics KLIBs need whole linking to retain scalar companions and unique vTables.
    tasks.withType<KotlinJsIrLink>().configureEach {
        incrementalJsIr = false
        if (name.endsWith("KotlinJs")) compilerOptions.freeCompilerArgs.add("-Xir-per-module=false")
        // Without DCE the plugin-enabled development bundle exceeds V8's 10,000-field limit.
        if (name == "compileDevelopmentExecutableKotlinWasmJs") {
            incrementalWasm = false
            compilerOptions.freeCompilerArgs.add("-Xir-dce")
        }
    }
}

val linkShareStaticResourcesDir = rootProject.file("core/src/commonMain/composeResources/files/share-file/static")
val sqlJsRuntimeFiles = listOf("sql-wasm.js", "sql-wasm.wasm")

tasks.register<Copy>("copyLinkShareStaticToJsResources") {
    description = "Copies link-sharing static resources into the JS processed resources."
    from(linkShareStaticResourcesDir)
    into(layout.buildDirectory.dir("processedResources/js/main/static"))
}

tasks.register<Copy>("copyLinkShareStaticToWasmJsResources") {
    description = "Copies link-sharing static resources into the WasmJS processed resources."
    from(linkShareStaticResourcesDir)
    into(layout.buildDirectory.dir("processedResources/wasmJs/main/static"))
}

tasks.register<Copy>("copySqlJsWorkerToJsResources") {
    description = "Copies the SQL.js worker into the JS processed resources."
    from(rootProject.file("app/shared/src/jsMain/resources")) {
        include("sqljs.worker.js")
    }
    into(layout.buildDirectory.dir("processedResources/js/main"))
}

tasks.register<Copy>("copySqlJsWorkerToWasmJsResources") {
    description = "Copies the SQL.js worker into the WasmJS processed resources."
    from(rootProject.file("app/shared/src/wasmJsMain/resources")) {
        include("sqljs.worker.js")
    }
    into(layout.buildDirectory.dir("processedResources/wasmJs/main"))
}

tasks.register<Copy>("copySqlJsRuntimeToJsResources") {
    description = "Copies the SQL.js runtime into the JS processed resources."
    dependsOn(":kotlinNpmInstall")
    from(rootProject.layout.buildDirectory.dir("js/node_modules/sql.js/dist")) {
        include(sqlJsRuntimeFiles)
    }
    into(layout.buildDirectory.dir("processedResources/js/main"))
}

tasks.register<Copy>("copySqlJsRuntimeToWasmJsResources") {
    description = "Copies the SQL.js runtime into the WasmJS processed resources."
    // Use the checked-in 1.8.0 runtime, matching this target's worker and license source.
    from(rootProject.file("app/shared/src/wasmJsMain/resources")) {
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

listOf("js", "wasmJs").forEach { target ->
    val targetName = target.replaceFirstChar(Char::uppercaseChar)
    val pluginResources = rootProject.file("plugin/src/webMain/resources")
    val webResources = layout.buildDirectory.dir("processedResources/$target/main")
    val prepareQuickJsResources = if (findProject(":plugin") != null) {
        tasks.register<Copy>("copyQuickJsResourcesTo$targetName") {
            description = "Copies the plugin worker, bridge and QuickJS wasm into web resources."
            dependsOn(if (target == "js") ":kotlinNpmInstall" else ":kotlinWasmNpmInstall")
            from(pluginResources)
            into(webResources)
        }
    } else {
        tasks.register<Delete>("removeQuickJsResourcesFrom$targetName") {
            description = "Removes plugin resources left by builds with plugins enabled."
            // 子模块缺失时仍须清理之前启用插件的构建产物。
            delete(listOf(
                "folderspan-plugin-engine.worker.mjs",
                "folderspan-plugin-web.mjs",
                "quickjs-custom",
            ).map { webResources.get().file(it) })
        }
    }
    tasks.matching { it.name == "${target}ProcessResources" }.configureEach {
        dependsOn(prepareQuickJsResources)
    }
}
