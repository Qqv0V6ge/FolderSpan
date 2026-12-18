import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink
import java.io.File

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.composeCompiler)
}

val kotlinVersion = libs.versions.kotlin.get()
val sqlDelightVersion = libs.versions.sqldelight.get()
val includeProMain = findProject(":proMain") != null
val includePlugin = findProject(":plugin") != null
val androidMaterialAcceptance = providers.gradleProperty("androidMaterialAcceptance").orNull == "true"
if (includePlugin) {
    tasks.withType<Test>().configureEach {
        dependsOn(":plugin:generateWidgetFixtures")
        inputs.file(rootProject.layout.projectDirectory.file("plugin/build/widget-fixtures/sdk-showcase.fsplugin"))
        systemProperty("folderspan.showcasePlugin", rootProject.layout.projectDirectory.file("plugin/build/widget-fixtures/sdk-showcase.fsplugin").asFile.absolutePath)
        systemProperty("folderspan.liveProjectScript", rootProject.layout.projectDirectory.file("plugin/tooling/test/live-project.mjs").asFile.absolutePath)
        systemProperty("folderspan.devtoolsBrowserAcceptance", providers.gradleProperty("pluginDevtoolsBrowserAcceptance").orNull == "true")
        inputs.files(rootProject.file("plugin/tooling/test/devtools-live-project.mjs"), rootProject.file("plugin/tooling/test/devtools-live-browser.mjs"))
    }
    // Rebuilt graphics KLIBs require whole linking to retain scalar companions.
    tasks.withType<KotlinJsIrLink>().configureEach {
        incrementalJsIr = false
        if (name.endsWith("KotlinJs")) compilerOptions.freeCompilerArgs.add("-Xir-per-module=false")
    }
}
val pluginSourceExcludes = listOf(
    "**/PluginStorage*.kt",
    "**/PluginIntegration.kt",
    "**/PluginDesktopIntegration.kt",
    "**/PluginIosIntegration.kt",
    "**/PluginModule.kt",
    "**/PluginEndpointSources.kt",
    "**/ui/screen/plugin/**",
    "**/ui/components/file/PluginFilePickerUiTest.kt",
    "**/ui/screen/main/ToolboxScreenTest.kt",
)
val proSourceExcludes = listOf(
    "**/PluginStorage*.kt",
    "**/ProIntegration.kt",
    "**/ui/components/avatar/**",
    "**/notification/AccountNotification*.kt",
    "**/notification/AppNotificationRouteRegistry.kt",
    "**/ui/components/dialog/FeedbackAttachmentPicker*.kt",
    "**/ui/components/filter/FeedbackTicketFilterSheetProvider*.kt",
    "**/ui/components/notification/NotificationMarkdownContent*.kt",
    "**/ui/screen/main/UnifiedNotificationScreen.kt",
    "**/ui/screen/settings/AboutSoftwareScreen*.kt",
    "**/ui/screen/settings/AppUpdateHistoryScreen*.kt",
    "**/AppProAuthSessionInitializationTest.kt",
    "**/PluginCurrentUserTest.kt",
    "**/ui/components/drawer/AppDrawerAccountHeaderTest.kt",
    "**/ui/components/drawer/AppDrawerMenuTest.kt",
    "**/ui/components/drawer/AppDrawerSignInPromptTest.kt",
    "**/ui/screen/main/AccountNotificationActionRowTest.kt",
    "**/ui/screen/main/NotificationPageStateTest.kt",
    "**/ui/screen/main/NotificationRowColorsTest.kt",
    "**/ui/screen/main/NotificationScreenNavigationTest.kt",
)

if (!includeProMain) {
    // AGP 会从 srcDirs 重新添加 Android 源码，需在编译任务层保留相同排除规则。
    tasks.withType<KotlinJvmCompile>().configureEach {
        exclude(proSourceExcludes)
    }
}

if (!includePlugin) {
    tasks.withType<KotlinJvmCompile>().configureEach {
        exclude(pluginSourceExcludes)
    }
}

// Native Compose acceptance needs an Android Activity and instrumentation, not a host JVM.
tasks.withType<KotlinJvmCompile>().matching { it.name == "compileAndroidHostTest" }.configureEach {
    exclude(
        "**/PluginMaterialAdditionalInteractionTest.kt",
        "**/PluginMaterialControllerTest.kt",
        "**/PluginMaterialExpressiveParityTest.kt",
        "**/PluginMaterialFocusTest.kt",
        "**/PluginMaterialInputDirectionTest.kt",
        "**/PluginMaterialInputTest.kt",
        "**/PluginMaterialInteractionTest.kt",
        "**/PluginMaterialMenuListTest.kt",
        "**/PluginMaterialParityTest.kt",
        "**/PluginMaterialStateTest.kt",
    )
}

fun iosNativeTargetSuffix(targetName: String): String =
    targetName.replaceFirstChar { it.uppercase() }

fun iosNativeEnvName(prefix: String, targetName: String): String? = when (targetName) {
    "iosArm64" -> "${prefix}_IOS_ARM64"
    "iosSimulatorArm64" -> "${prefix}_IOS_SIMULATOR_ARM64"
    else -> null
}

fun composeIosNativeRoots(targetName: String): List<File> {
    val suffix = iosNativeTargetSuffix(targetName)
    val candidates = listOfNotNull(
        providers.gradleProperty("iosNativeLibsRoot$suffix").orNull,
        iosNativeEnvName("IOS_NATIVE_LIBS_ROOT", targetName)?.let { providers.environmentVariable(it).orNull },
        providers.gradleProperty("iosNativeLibsRoot").orNull,
        providers.environmentVariable("IOS_NATIVE_LIBS_ROOT").orNull,
        providers.gradleProperty("iosNativeXcframeworksRoot$suffix").orNull,
        iosNativeEnvName("IOS_NATIVE_XCFRAMEWORKS_ROOT", targetName)?.let { providers.environmentVariable(it).orNull },
        providers.gradleProperty("iosNativeXcframeworksRoot").orNull,
        providers.environmentVariable("IOS_NATIVE_XCFRAMEWORKS_ROOT").orNull,
        rootProject.file("app/iosApp/Pods/WebRTC-SDK")
            .takeIf { includeProMain && it.exists() }
            ?.absolutePath,
        file("${System.getProperty("user.home")}/ios-native-xcframeworks")
            .takeIf { it.exists() }
            ?.absolutePath
    )
    return candidates
        .map { file(it) }
        .filter { it.exists() }
        .distinctBy { it.absolutePath }
}

fun composeIosXcframeworks(root: File): List<File> {
    val frameworks = if (root.name.endsWith(".xcframework")) {
        listOf(root)
    } else {
        root.listFiles()
            ?.filter { it.isDirectory && it.name.endsWith(".xcframework") }
            ?: emptyList()
    }
    return if (includeProMain) frameworks else frameworks.filterNot { it.name == "WebRTC.xcframework" }
}

fun composeIosXcframeworkSlice(xcframework: File, targetName: String): File? {
    val slices = xcframework.listFiles()?.filter { it.isDirectory } ?: return null
    val iosSlices = slices.filter { it.name.startsWith("ios-") }
    val targetSlices = if (targetName == "iosSimulatorArm64") {
        iosSlices.filter { it.name.contains("simulator") }
    } else {
        iosSlices.filterNot { it.name.contains("simulator") }
    }
    return targetSlices.firstOrNull { it.name.contains("arm64") } ?: targetSlices.firstOrNull()
}

fun composeIosNativeLinkerOpts(targetName: String): List<String> {
    val linkerOpts = mutableListOf<String>()
    composeIosNativeRoots(targetName).forEach { root ->
        root.resolve("lib")
            .takeIf { it.exists() }
            ?.let { linkerOpts.add("-L${it.absolutePath}") }

        composeIosXcframeworks(root)
            .mapNotNull { composeIosXcframeworkSlice(it, targetName) }
            .forEach { slice ->
                val files = slice.listFiles().orEmpty()
                if (files.any { it.isFile && (it.extension == "a" || it.extension == "dylib") }) {
                    linkerOpts.add("-L${slice.absolutePath}")
                }
                if (files.any { it.isDirectory && it.name.endsWith(".framework") }) {
                    linkerOpts.add("-F${slice.absolutePath}")
                }
            }
    }
    return linkerOpts.distinct()
}

fun composeIosNativeFrameworks(targetName: String): List<File> {
    return composeIosNativeRoots(targetName)
        .flatMap { root -> composeIosXcframeworks(root) }
        .mapNotNull { xcframework -> composeIosXcframeworkSlice(xcframework, targetName) }
        .flatMap { slice ->
            slice.listFiles()
                ?.filter { it.isDirectory && it.name.endsWith(".framework") }
                ?: emptyList()
        }
        .distinctBy { it.absolutePath }
}

configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-test:$kotlinVersion",
            "org.jetbrains.kotlin:kotlin-test-common:$kotlinVersion",
            "org.jetbrains.kotlin:kotlin-test-annotations-common:$kotlinVersion",
            "org.jetbrains.kotlin:kotlin-test-js:$kotlinVersion"
        )
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "com.folderspan.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 1 }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        androidResources {
            enable = true
        }
        withHostTest {
            isIncludeAndroidResources = true
        }
        if (androidMaterialAcceptance) {
            withDeviceTestBuilder {
                sourceSetTreeName = "test"
            }.configure {
                instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                execution = "HOST"
            }
            packaging.resources {
                excludes += "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES}"
                excludes += "/META-INF/INDEX.LIST"
                pickFirsts += "/META-INF/LICENSE.md"
            }
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        val nativeLinkerOpts = composeIosNativeLinkerOpts(iosTarget.name)
        iosTarget.binaries.all {
            linkerOpts(
                *(
                    listOf("-lsqlite3", "-lcurl", "-lssh2", "-lsmb2", "-lssl", "-lcrypto", "-lz") +
                        nativeLinkerOpts
                    ).toTypedArray()
            )
        }
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            export(libs.kmpnotifier.core)
            export(libs.kmpnotifier.local)
            freeCompilerArgs += listOf(
                "-Xbinary=bundleId=com.folderspan",
                "-Xdisable-phases=DevirtualizationAnalysis,RemoveRedundantCallsToStaticInitializersPhase",
            )
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    js {
        browser {
            testTask { useKarma { useChromeHeadless() } }
        }
        binaries.executable()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            testTask { useKarma { useChromeHeadless() } }
        }
        binaries.executable()
        compilerOptions {
            freeCompilerArgs.add("-Xwasm-use-new-exception-proposal")
        }
    }

    if (includePlugin) {
        // Kotlin JS imports are relative to the linked entrypoint, including browser tests.
        targets.withType<KotlinJsIrTarget>().configureEach {
            compilations.configureEach {
                binaries.configureEach {
                    linkSyncTask.configure {
                        from.from(rootProject.layout.projectDirectory.dir("plugin/src/webMain/resources"))
                        from.from(rootProject.layout.projectDirectory.dir("plugin/graphics/src/webMain/resources"))
                    }
                }
            }
        }
    }

    applyDefaultHierarchyTemplate()

    if (includeProMain) {
        // Pro room screens reuse the app's navigation, scaffolds and device components.
        sourceSets.getByName("commonMain").kotlin.srcDir(rootProject.file("proMain/host/commonMain/kotlin"))
        sourceSets.getByName("commonTest").kotlin.srcDir(rootProject.file("proMain/host/commonTest/kotlin"))
    } else {
        sourceSets.configureEach {
            // Pro 文件留在原目录；关闭模块时排除接入代码，并使用本地功能入口。
            kotlin.exclude(proSourceExcludes)
            kotlin.srcDir("src/noPro/$name/kotlin")
        }
    }

    if (!includePlugin) {
        sourceSets.configureEach {
            kotlin.exclude(pluginSourceExcludes)
            kotlin.srcDir("src/noPlugin/$name/kotlin")
        }
    }

    sourceSets {
        val commonMain = getByName("commonMain")
        val commonTest = getByName("commonTest")
        val androidMain = getByName("androidMain")
        val iosMain = getByName("iosMain")
        val jsMain = getByName("jsMain")
        val jvmMain = getByName("jvmMain")
        val jvmTest = getByName("jvmTest")
        val wasmJsMain = getByName("wasmJsMain")
        getByName("jsTest").kotlin.srcDir("src/sqlBrowserTest/kotlin")
        getByName("wasmJsTest").kotlin.srcDir("src/sqlBrowserTest/kotlin")

        commonMain.dependencies {
            api(projects.core)
            if (includePlugin) {
                implementation(project(":plugin"))
                implementation(libs.nucleus.media.player)
            }
            if (includeProMain) {
                api(project(":proMain"))
            }
            api(libs.kmpnotifier.core)
            api(libs.kmpnotifier.local)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.material.icons.extended)
            implementation(libs.compose.ui)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.androidx.navigationevent.compose)
            implementation(libs.koin.compose)
            implementation(libs.koin.core)
            implementation(libs.napier)
            implementation(libs.multiplatform.settings)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodel.compose)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.protobuf)
            implementation(libs.qrcoder)
            implementation(libs.compose.image.loader)
            implementation(libs.reorderable)
            implementation(libs.sqldelight.driver.adapters)
            implementation(libs.korlibs.io)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.compose.ui.test)
        }
        if (androidMaterialAcceptance) {
            getByName("androidDeviceTest").apply {
                dependencies {
                    implementation("androidx.test.ext:junit:1.3.0")
                    implementation("androidx.test:runner:1.7.0")
                    implementation("androidx.test.espresso:espresso-core:3.7.0")
                    implementation("androidx.compose.ui:ui-test-manifest:1.12.1")
                    implementation(libs.ktor.client.websockets)
                }
            }
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.sqldelight.driver.android)
        }
        jvmMain.dependencies {
            implementation(libs.sqldelight.driver.sqlite)
        }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            if (includePlugin) implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.mock)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.apache.sshd.core)
            implementation(libs.apache.sshd.sftp)
        }
        jsMain.dependencies {
            implementation(libs.sqldelight.driver.js)
            implementation(npm("@cashapp/sqldelight-sqljs-worker", sqlDelightVersion))
            implementation(npm("sql.js", "1.8.0"))
            implementation(npm("crypto-js", "4.2.0"))
        }
        iosMain.dependencies {
            implementation(libs.sqldelight.driver.native)
        }
        wasmJsMain.dependencies {
            implementation(libs.sqldelight.driver.js)
            implementation(npm("@cashapp/sqldelight-sqljs-worker", sqlDelightVersion))
            implementation(npm("sql.js", "1.8.0"))
            implementation(npm("crypto-js", "4.2.0"))
        }
    }
}

dependencies {
    androidRuntimeClasspath(libs.compose.ui.tooling)
}

compose.resources {
    packageOfResClass = "com.folderspan.composeapp.generated.resources"
    publicResClass = true
}

val iosSimulatorWebRtcFramework = composeIosNativeFrameworks("iosSimulatorArm64")
    .firstOrNull { it.name == "WebRTC.framework" }

val copyIosSimulatorWebRtcFrameworkForTests =
    tasks.register<Sync>("copyIosSimulatorWebRtcFrameworkForTests") {
        description = "Copies the WebRTC framework into the iOS simulator test bundle."
        enabled = iosSimulatorWebRtcFramework != null
        iosSimulatorWebRtcFramework?.let { framework ->
            from(framework)
            into(layout.buildDirectory.dir("bin/iosSimulatorArm64/debugTest/Frameworks/WebRTC.framework"))
        }
        dependsOn("linkDebugTestIosSimulatorArm64")
    }

tasks.matching { it.name == "iosSimulatorArm64Test" }.configureEach {
    dependsOn(copyIosSimulatorWebRtcFrameworkForTests)
}
