import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.sqlDelight)
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
    
    iosArm64()
    iosSimulatorArm64()
    
    jvm()
    
    js {
        browser()
    }
    
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }
    
    sourceSets {
        commonMain.dependencies {
            // put your Multiplatform dependencies here
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.protobuf)
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.multiplatformSettings)
            implementation(libs.napier)
            implementation(libs.sqlDelight.driver.adapters)
            implementation(libs.sqlDelight.driver.android)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.darwin)
            implementation(libs.multiplatformSettings)
            implementation(libs.napier)
            implementation(libs.sqlDelight.driver.adapters)
            implementation(libs.sqlDelight.driver.native)
        }
        jsMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.js)
            implementation(libs.multiplatformSettings)
            implementation(libs.napier)
            implementation(libs.sqlDelight.driver.adapters)
            implementation(libs.sqlDelight.driver.js)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.cio)
            implementation(libs.multiplatformSettings)
            implementation(libs.napier)
            implementation(libs.sqlDelight.driver.adapters)
            implementation(libs.sqlDelight.driver.sqlite)
        }
        jvmTest.dependencies {
            implementation(libs.koin.test)
        }
    }
}

android {
    namespace = "app.filemanager.shared"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
}

sqldelight {
    databases {
        create("FileManagerDatabase") {
            packageName.set("app.filemanager.db")
        }
    }
}
