import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.hot.reload)
    alias(libs.plugins.android.application)
    alias(libs.plugins.libres)
    alias(libs.plugins.build.config)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.compose.compiler)
}

val kotlinVersion = libs.versions.kotlin.get()
val sqlDelightVersion = libs.versions.sqldelight.get()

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
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
    
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
            linkerOpts("-lsqlite3")
            freeCompilerArgs += listOf(
                "-Xbinary=bundleId=app.filemanager",
                "-Xdisable-phases=DevirtualizationAnalysisPhase",
            )
        }
    }
    
    jvm()
    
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
        androidMain.dependencies {
            implementation(compose.preview)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.appcompat)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.androidx.glance.appwidget)
            implementation(libs.androidx.glance.material3)
            implementation(libs.androidx.material3)
            implementation(libs.androidx.security.crypto)
            implementation(libs.sqldelight.driver.android)
            implementation(libs.tink.android)
            implementation(libs.shizuku.api)
            implementation(libs.shizuku.provider)
            implementation(libs.koin.android)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.compose.settings.ui)
            implementation(libs.compose.settings.ui.extended)
            implementation(libs.libres)
            implementation(libs.material.kolor)
        }
        commonMain.dependencies {
            implementation(compose.components.resources)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.ui)
            implementation(libs.voyager.navigator)
            implementation(libs.koin.compose)
            implementation(libs.koin.core)
            implementation(libs.napier)
            implementation(libs.multiplatform.settings)
            implementation(compose.components.resources)
            implementation(compose.components.uiToolingPreview)
            implementation(libs.androidx.lifecycle.viewmodel.compose)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.kotlinx.datetime)
            implementation(libs.qrcoder)
            implementation(libs.compose.image.loader)
            implementation(libs.reorderable)
            implementation(libs.sqldelight.driver.adapters)
            implementation(projects.shared)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.native.tray)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.sqldelight.driver.sqlite)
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

android {
    namespace = "app.filemanager"
    compileSdk = libs.versions.android.compile.sdk.get().toInt()

    defaultConfig {
        applicationId = "app.filemanager"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.target.sdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    debugImplementation(libs.compose.ui.tooling)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

compose.desktop {
    application {
        mainClass = "app.filemanager.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "app.filemanager"
            packageVersion = "1.0.0"
            modules("java.sql")
        }
    }
}

tasks.matching { it.name.startsWith("copyTestComposeResourcesForIos") }.configureEach {
    dependsOn("libresGenerateResources")
}
