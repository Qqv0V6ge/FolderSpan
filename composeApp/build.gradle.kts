import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.*

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeHotReload)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.libres)
    alias(libs.plugins.build.config)
    alias(libs.plugins.kotlinx.serialization)
    alias(libs.plugins.composeCompiler)
}

val kotlinVersion = libs.versions.kotlin.get()
val sqlDelightVersion = libs.versions.sqldelight.get()
val desktopPackageName = "app.filemanager"
val desktopAppName = "File Manager"
val desktopPackageVersion = "1.0.0"
val desktopPackageDescription = "File Manager"
val desktopPackageVendor = "FileManager"
val macLocalNetworkUsagePlist = """
    <key>NSLocalNetworkUsageDescription</key>
    <string>File Manager scans and connects to devices on your local network for file sharing.</string>
""".trimIndent()
val desktopNoProxyJvmArgs = listOf(
    "-Djava.net.useSystemProxies=false",
    "-Dhttp.proxyHost=",
    "-Dhttp.proxyPort=",
    "-Dhttps.proxyHost=",
    "-Dhttps.proxyPort=",
    "-DsocksProxyHost=",
    "-DsocksProxyPort="
)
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
    return if (root.name.endsWith(".xcframework")) {
        listOf(root)
    } else {
        root.listFiles()
            ?.filter { it.isDirectory && it.name.endsWith(".xcframework") }
            ?: emptyList()
    }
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
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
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
        val webMain = maybeCreate("webMain")
        val wasmJsMain = getByName("wasmJsMain")

        iosMain.dependsOn(commonMain)
        iosArm64Main.dependsOn(iosMain)
        iosSimulatorArm64Main.dependsOn(iosMain)
        webMain.dependsOn(commonMain)
        webMain.resources.srcDir(rootProject.file("shared/src/commonMain/composeResources/files/share-file"))
        jsMain.dependsOn(webMain)
        wasmJsMain.dependsOn(webMain)

        androidMain.dependencies {
            implementation(libs.compose.uiToolingPreview)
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
            implementation(libs.libsu.core)
            implementation(libs.libsu.service)
            implementation(libs.koin.android)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.compose.settings.ui)
            implementation(libs.compose.settings.ui.extended)
            implementation(libs.libres)
            implementation(libs.material.kolor)
        }
        commonMain.dependencies {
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

val iosSimulatorWebRtcFramework = composeIosNativeFrameworks("iosSimulatorArm64")
    .firstOrNull { it.name == "WebRTC.framework" }

val copyIosSimulatorWebRtcFrameworkForTests by tasks.registering(Sync::class) {
    onlyIf { iosSimulatorWebRtcFramework != null }
    iosSimulatorWebRtcFramework?.let { framework ->
        from(framework)
        into(layout.buildDirectory.dir("bin/iosSimulatorArm64/debugTest/Frameworks/WebRTC.framework"))
    }
    dependsOn("linkDebugTestIosSimulatorArm64")
}

tasks.matching { it.name == "iosSimulatorArm64Test" }.configureEach {
    dependsOn(copyIosSimulatorWebRtcFrameworkForTests)
}

val linkShareStaticResourcesDir = rootProject.file("shared/src/commonMain/composeResources/files/share-file/static")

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

android {
    namespace = "app.filemanager"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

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
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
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
            excludes += "/META-INF/INDEX.LIST"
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
        jvmArgs += desktopNoProxyJvmArgs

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
                infoPlist {
                    extraKeysRawXml = macLocalNetworkUsagePlist
                }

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

tasks.withType<JavaExec>().configureEach {
    jvmArgs(desktopNoProxyJvmArgs)
}

tasks.matching { item ->  item.name.startsWith("copyTestComposeResourcesForIos") }.configureEach {
    dependsOn("libresGenerateResources")
}

tasks.matching { item ->
    item.name.startsWith("process") && item.name.endsWith("NavigationResources")
}.configureEach {
    dependsOn("libresGenerateImages")
}

tasks.matching { item ->
    item.name.startsWith("generate") && item.name.endsWith("Resources")
}.configureEach {
    dependsOn("libresGenerateImages")
}

tasks.matching { item ->
    item.name.startsWith("map") && item.name.endsWith("SourceSetPaths")
}.configureEach {
    dependsOn("libresGenerateImages")
}
