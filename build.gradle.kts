import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnLockMismatchReport
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnPlugin
import org.jetbrains.kotlin.gradle.targets.js.yarn.YarnRootExtension
import org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnPlugin
import org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnRootExtension

plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeHotReload) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.build.config) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlin.native.cocoapods) apply false
    alias(libs.plugins.kotlinx.serialization) apply false
    alias(libs.plugins.libres) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.ktor) apply false
    alias(libs.plugins.sqldelight) apply false
}

if (providers.gradleProperty("includePlugin").orNull == "false") {
    // ponytail: 精简版共用完整依赖锁，仅警告差异；新增版本专用 npm 依赖时拆分锁文件。
    plugins.withType<YarnPlugin> {
        the<YarnRootExtension>().yarnLockMismatchReportProperty.set(YarnLockMismatchReport.WARNING)
        the<YarnRootExtension>().yarnLockAutoReplaceProperty.set(false)
    }
    plugins.withType<WasmYarnPlugin> {
        the<WasmYarnRootExtension>().yarnLockMismatchReportProperty.set(YarnLockMismatchReport.WARNING)
        the<WasmYarnRootExtension>().yarnLockAutoReplaceProperty.set(false)
    }
}
