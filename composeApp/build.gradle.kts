import org.gradle.api.tasks.bundling.Compression
import org.gradle.api.tasks.bundling.Tar
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.hot.reload)
    alias(libs.plugins.android.application)
    alias(libs.plugins.libres)
    alias(libs.plugins.build.config)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.aboutlibraries)
}

val kotlinVersion = libs.versions.kotlin.get()
val sqlDelightVersion = libs.versions.sqldelight.get()
val desktopPackageName = "app.filemanager"
val desktopAppName = "File Manager"
val desktopPackageVersion = "1.0.0"
val desktopPackageDescription = "File Manager"
val desktopPackageVendor = "FileManager"
val packagingResourcesDir = layout.projectDirectory.dir("src/jvmMain/resources/packaging")
val desktopProguardEnabled = providers.gradleProperty("compose.desktop.proguard.enabled")
    .map { item ->  item.toBoolean() }
    .orElse(false)

fun resolveJdkHome(path: String?): String? {
    if (path.isNullOrBlank()) return null
    val home = File(path)
    if (home.resolve("jmods").isDirectory) return home.absolutePath
    val parent = home.parentFile
    return if (home.name == "jre" && parent?.resolve("jmods")?.isDirectory == true) {
        parent.absolutePath
    } else {
        null
    }
}

val desktopJavaHome = listOf(
    providers.gradleProperty("compose.desktop.java.home").orNull,
    providers.environmentVariable("JAVA_HOME").orNull,
    providers.gradleProperty("org.gradle.java.home").orNull,
    System.getProperty("java.home")
).firstNotNullOfOrNull(::resolveJdkHome)

val keystoreProperties = Properties().apply {
    val keystorePropertiesFile = rootProject.file("keystore.properties")
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use(::load)
    }
}

fun releaseSigningValue(propertyName: String, environmentName: String): String? {
    val propertyValue = keystoreProperties.getProperty(propertyName)
    val environmentValue = providers.environmentVariable(environmentName).orNull
    return (propertyValue ?: environmentValue)?.takeIf { item -> item.isNotBlank() }
}

val releaseStorePath = releaseSigningValue("storeFile", "ANDROID_STORE_FILE")
val releaseStorePassword = releaseSigningValue("storePassword", "ANDROID_STORE_PASSWORD")
val releaseKeyAlias = releaseSigningValue("keyAlias", "ANDROID_KEY_ALIAS")
val releaseKeyPassword = releaseSigningValue("keyPassword", "ANDROID_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStorePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { item -> !item.isNullOrBlank() }
val debugStoreFile = rootProject.file("composeApp/signing/debug.keystore")
val hasDebugSigning = debugStoreFile.exists()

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
        val androidMain = getByName("androidMain")
        val commonMain = getByName("commonMain")
        val commonTest = getByName("commonTest")
        val iosMain = maybeCreate("iosMain")
        val iosArm64Main = getByName("iosArm64Main")
        val iosSimulatorArm64Main = getByName("iosSimulatorArm64Main")
        val jsMain = getByName("jsMain")
        val jvmMain = getByName("jvmMain")
        val wasmJsMain = getByName("wasmJsMain")
        val webViewMain = maybeCreate("webViewMain")

        iosMain.dependsOn(commonMain)
        iosArm64Main.dependsOn(iosMain)
        iosSimulatorArm64Main.dependsOn(iosMain)

        webViewMain.dependsOn(commonMain)
        androidMain.dependsOn(webViewMain)
        iosMain.dependsOn(webViewMain)
        jvmMain.dependsOn(webViewMain)

        androidMain.dependencies {
            implementation(compose.preview)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.appcompat)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.webkit)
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
            implementation(libs.aboutlibraries.compose.core)
            implementation(libs.aboutlibraries.compose.m3)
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
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.protobuf)
            implementation(libs.qrcoder)
            implementation(libs.compose.image.loader)
            implementation(libs.compose.image.loader.svg)
            implementation(libs.reorderable)
            implementation(libs.sqldelight.driver.adapters)
            implementation(libs.korlibs.io)
            implementation(projects.shared)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        webViewMain.dependencies {
            implementation(libs.compose.webview)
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

    signingConfigs {
        if (hasDebugSigning) {
            create("debugCustom") {
                storeFile = debugStoreFile
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        if (hasReleaseSigning) {
            create("release") {
                val storePath = checkNotNull(releaseStorePath)
                val resolvedStoreFile = File(storePath).let { item ->
                    if (item.isAbsolute) item else rootProject.file(storePath)
                }
                storeFile = resolvedStoreFile
                storePassword = checkNotNull(releaseStorePassword)
                keyAlias = checkNotNull(releaseKeyAlias)
                keyPassword = checkNotNull(releaseKeyPassword)
            }
        }
    }

    defaultConfig {
        applicationId = "app.filemanager"
        minSdk = libs.versions.android.min.sdk.get().toInt()
        targetSdk = libs.versions.android.target.sdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES}"
        }
    }
    buildTypes {
        getByName("debug") {
            if (hasDebugSigning) {
                signingConfig = signingConfigs.getByName("debugCustom")
            }
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

aboutLibraries {
    export {
        outputFile = file("src/commonMain/composeResources/files/aboutlibraries.json")
        prettyPrint = true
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
        desktopJavaHome?.let { item ->  javaHome = item }
        jvmArgs += "--enable-native-access=ALL-UNNAMED"

        nativeDistributions {
            val hostOs = System.getProperty("os.name").lowercase()
            val hostFormats = when {
                hostOs.contains("mac") -> listOf(TargetFormat.Dmg, TargetFormat.Pkg)
                hostOs.contains("win") -> listOf(TargetFormat.Msi, TargetFormat.Exe)
                else -> listOf(TargetFormat.AppImage, TargetFormat.Deb, TargetFormat.Rpm)
            }
            targetFormats(*hostFormats.toTypedArray())
            packageVersion = desktopPackageVersion
            description = desktopPackageDescription
            vendor = desktopPackageVendor
            packageName = desktopAppName
            modules("java.sql")

            linux {
                iconFile.set(packagingResourcesDir.file("icon-512.png"))
                installationPath = "/opt/$desktopPackageName"
                shortcut = true
                menuGroup = "File Manager"
                appCategory = "Utility"
                packageName = desktopPackageName
            }

            windows {
                iconFile.set(packagingResourcesDir.file("icon.ico"))
                installationPath = """C:\Program Files\FileManager"""
                shortcut = true
                menuGroup = "File Manager"
            }

            macOS {
                iconFile.set(packagingResourcesDir.file("icon.icns"))
                installationPath = "/Applications"
                bundleID = desktopPackageName
                appCategory = "public.app-category.utilities"

                signing {
                    sign.set(
                        providers.gradleProperty("compose.desktop.mac.sign")
                            .map { item ->  item.toBoolean() }
                            .orElse(false)
                    )
                    identity.set(providers.gradleProperty("compose.desktop.mac.signing.identity").orNull)
                    keychain.set(providers.gradleProperty("compose.desktop.mac.signing.keychain").orNull)
                    prefix.set(providers.gradleProperty("compose.desktop.mac.signing.prefix").orNull)
                }

                notarization {
                    appleID.set(providers.gradleProperty("compose.desktop.mac.notarization.appleID").orNull)
                    password.set(providers.gradleProperty("compose.desktop.mac.notarization.password").orNull)
                    teamID.set(providers.gradleProperty("compose.desktop.mac.notarization.teamID").orNull)
                }
            }
        }

        buildTypes {
            release {
                proguard {
                    isEnabled.set(desktopProguardEnabled)
                }
            }
        }
    }
}

afterEvaluate {
    fun registerTarGzTask(taskName: String, appImageTaskName: String) {
        val appImageTask = tasks.findByName(appImageTaskName) as? AbstractJPackageTask ?: return
        tasks.register<Tar>(taskName) {
            dependsOn(appImageTask)
            val appImageDir = appImageTask.destinationDir
            from(appImageDir.map { item ->  item.dir(desktopAppName) })
            archiveBaseName.set(desktopPackageName)
            archiveVersion.set(desktopPackageVersion)
            archiveExtension.set("tar.gz")
            compression = Compression.GZIP
            destinationDirectory.set(
                layout.dir(appImageDir.map { item ->  item.asFile.parentFile.resolve("targz") })
            )
            group = "compose desktop"
            description = "Package the app image as a .tar.gz archive."
            onlyIf { System.getProperty("os.name").lowercase().contains("linux") }
        }
    }

    registerTarGzTask("packageTarGz", "packageAppImage")
    registerTarGzTask("packageReleaseTarGz", "packageReleaseAppImage")
}

tasks.withType<AbstractJLinkTask>().configureEach {
    doFirst {
        val javaHomePath = javaHome.get()
        check(File(javaHomePath, "jmods").isDirectory) {
            "Packaging requires a full JDK with jmods. Set compose.desktop.java.home, JAVA_HOME, or org.gradle.java.home."
        }
    }
}

tasks.matching { item ->  item.name.startsWith("copyTestComposeResourcesForIos") }.configureEach {
    dependsOn("libresGenerateResources")
}

tasks.matching { item ->
    item.name.startsWith("process") && item.name.endsWith("NavigationResources")
}.configureEach {
    dependsOn("libresGenerateImages")
}
