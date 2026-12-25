import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink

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
    val showcase = project(":plugin").layout.buildDirectory.file("widget-fixtures/sdk-showcase.fsplugin")
    tasks.withType<Test>().configureEach {
        dependsOn(":plugin:generateWidgetFixtures")
        inputs.file(showcase)
        systemProperty("folderspan.showcasePlugin", showcase.get().asFile.absolutePath)
        systemProperty("folderspan.showcaseReports", layout.buildDirectory.dir("reports/plugin-graphics-showcase").get().asFile.absolutePath)
        systemProperty("folderspan.liveProjectScript", rootProject.layout.projectDirectory.file("plugin/tooling/test/live-project.mjs").asFile.absolutePath)
        systemProperty("folderspan.devtoolsBrowserAcceptance", providers.gradleProperty("pluginDevtoolsBrowserAcceptance").orNull == "true")
        inputs.files(rootProject.file("plugin/tooling/test/devtools-live-project.mjs"), rootProject.file("plugin/tooling/test/devtools-live-browser.mjs"))
    }
    // Rebuilt graphics KLIBs require whole linking to retain scalar companions.
    tasks.withType<KotlinJsIrLink>().configureEach {
        incrementalJsIr = false
        if (name.endsWith("KotlinJs")) compilerOptions.freeCompilerArgs.add("-Xir-per-module=false")
        // The untrimmed localization vtable exceeds the browser's Wasm struct field limit.
        if (name == "compileTestDevelopmentExecutableKotlinWasmJs") {
            incrementalWasm = false
            compilerOptions.freeCompilerArgs.add("-Xir-dce")
        }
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
    "**/RuleAccountPro.kt",
    "**/PluginStorage*.kt",
    "**/ui/components/avatar/**",
    "**/notification/AccountNotification*.kt",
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
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            export(libs.kmpnotifier.core)
            export(libs.kmpnotifier.local)
            freeCompilerArgs += listOf(
                "-Xbinary=bundleId=com.folderspan",
                // Kotlin/Native 2.4.21 exhausts the heap in these whole-program analyses.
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
        listOf("jvmTest", "iosTest", "jsTest", "wasmJsTest").forEach {
            getByName(it).kotlin.srcDir("src/nonAndroidTest/kotlin")
        }
        getByName("androidHostTest").apply {
            kotlin.srcDir("src/androidUiTest/kotlin")
            dependencies {
                implementation(libs.androidx.test.ext.junit)
                implementation("androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
                implementation("org.robolectric:robolectric:4.16")
            }
        }
        if (androidMaterialAcceptance) {
            getByName("androidDeviceTest").apply {
                kotlin.srcDir("src/androidUiTest/kotlin")
                dependencies {
                    implementation(libs.androidx.test.ext.junit)
                    implementation("androidx.test:runner:1.7.0")
                    implementation("androidx.test.espresso:espresso-core:3.7.0")
                    implementation("androidx.compose.ui:ui-test-manifest:${libs.versions.composeMultiplatform.get()}")
                    implementation(libs.ktor.client.websockets)
                }
            }
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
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
        listOf(jsMain, wasmJsMain).forEach { sourceSet ->
            sourceSet.dependencies {
                implementation(libs.sqldelight.driver.js)
                implementation(npm("@cashapp/sqldelight-sqljs-worker", sqlDelightVersion))
                implementation(npm("sql.js", "1.8.0"))
                implementation(npm("crypto-js", "4.2.0"))
            }
        }
        iosMain.dependencies {
            implementation(libs.sqldelight.driver.native)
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
apply(from = rootProject.file("gradle/ios-native-linking.gradle.kts"))
if (includePlugin && System.getProperty("os.name").startsWith("Mac")) apply(from = rootProject.file("proMain/host/ios/ios-media.gradle.kts"))
