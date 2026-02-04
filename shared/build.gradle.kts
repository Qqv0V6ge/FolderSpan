import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.multiplatform)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.library)
    alias(libs.plugins.sqldelight)
    alias(libs.plugins.kotlinx.serialization)
}

val kotlinVersion = libs.versions.kotlin.get()
val sqlDelightVersion = libs.versions.sqldelight.get()
val webrtcJavaVersion = libs.versions.webrtc.java.get()

data class IosNativeOpts(
    val compilerOpts: List<String>,
    val linkerOpts: List<String>,
    val frameworkNames: List<String>
)

val iosNativeLibsRootDefault = (findProperty("iosNativeLibsRoot") as String?)
    ?: System.getenv("IOS_NATIVE_LIBS_ROOT")

fun resolveIosNativeLibsRoot(targetName: String): String? {
    val propName = "iosNativeLibsRoot" + targetName.replaceFirstChar { it.uppercase() }
    val envName = when (targetName) {
        "iosArm64" -> "IOS_NATIVE_LIBS_ROOT_IOS_ARM64"
        "iosSimulatorArm64" -> "IOS_NATIVE_LIBS_ROOT_IOS_SIMULATOR_ARM64"
        else -> null
    }
    return (findProperty(propName) as String?)
        ?: envName?.let { System.getenv(it) }
        ?: iosNativeLibsRootDefault
}

fun resolveIosNativeXcframeworksRoot(targetName: String): String? {
    val propName = "iosNativeXcframeworksRoot" + targetName.replaceFirstChar { it.uppercase() }
    val envName = when (targetName) {
        "iosArm64" -> "IOS_NATIVE_XCFRAMEWORKS_ROOT_IOS_ARM64"
        "iosSimulatorArm64" -> "IOS_NATIVE_XCFRAMEWORKS_ROOT_IOS_SIMULATOR_ARM64"
        else -> null
    }
    return (findProperty(propName) as String?)
        ?: envName?.let { System.getenv(it) }
        ?: (findProperty("iosNativeXcframeworksRoot") as String?)
        ?: System.getenv("IOS_NATIVE_XCFRAMEWORKS_ROOT")
}

fun collectXcframeworks(root: File): List<File> {
    return if (root.name.endsWith(".xcframework")) {
        listOf(root)
    } else {
        root.listFiles()
            ?.filter { it.isDirectory && it.name.endsWith(".xcframework") }
            ?: emptyList()
    }
}

fun selectXcframeworkSlice(xcframework: File, targetName: String): File? {
    val slices = xcframework.listFiles()?.filter { it.isDirectory } ?: return null
    val simulatorSlices = slices.filter { it.name.contains("simulator") }
    val deviceSlices = slices.filterNot { it.name.contains("simulator") }
    val targetSlices = if (targetName == "iosSimulatorArm64") simulatorSlices else deviceSlices
    if (targetSlices.isEmpty()) return null
    return targetSlices.firstOrNull { it.name.contains("arm64") } ?: targetSlices.first()
}

fun xcframeworkSliceDirs(targetName: String): List<File> {
    val roots = mutableListOf<String?>()
    val xcRoot = resolveIosNativeXcframeworksRoot(targetName)
    if (xcRoot != null) roots.add(xcRoot)
    val fallbackRoot = resolveIosNativeLibsRoot(targetName)
    if (fallbackRoot != null && fallbackRoot != xcRoot) roots.add(fallbackRoot)
    val rootFiles = roots.filterNotNull()
        .map { file(it) }
        .filter { it.exists() }
    val xcframeworks = rootFiles.flatMap { collectXcframeworks(it) }
    return xcframeworks.mapNotNull { selectXcframeworkSlice(it, targetName) }
}

fun iosNativeOptsFor(targetName: String): IosNativeOpts {
    val root = resolveIosNativeLibsRoot(targetName)
    val includeDir = root?.let { file("$it/include") }
    val libDir = root?.let { file("$it/lib") }
    val compilerOpts = mutableListOf<String>()
    val linkerOpts = mutableListOf<String>()
    val frameworkNames = mutableSetOf<String>()

    includeDir?.takeIf { it.exists() }?.let { compilerOpts.add("-I${it.absolutePath}") }
    libDir?.takeIf { it.exists() }?.let { linkerOpts.add("-L${it.absolutePath}") }

    val sliceDirs = xcframeworkSliceDirs(targetName)
    sliceDirs.forEach { slice ->
        val headerCandidates = listOf(
            slice.resolve("Headers"),
            slice.resolve("headers"),
            slice.resolve("include"),
            slice.resolve("Include")
        )
        headerCandidates.filter { it.exists() }.forEach { headersDir ->
            compilerOpts.add("-I${headersDir.absolutePath}")
        }
        val containsStaticLib = slice.listFiles()?.any { it.isFile && (it.extension == "a" || it.extension == "dylib") } == true
        if (containsStaticLib) {
            linkerOpts.add("-L${slice.absolutePath}")
        }
        val frameworks = slice.listFiles()
            ?.filter { it.isDirectory && it.name.endsWith(".framework") }
            ?: emptyList()
        if (frameworks.isNotEmpty()) {
            linkerOpts.add("-F${slice.absolutePath}")
            frameworks.forEach { framework ->
                frameworkNames.add(framework.nameWithoutExtension)
                val fwHeaders = framework.resolve("Headers")
                if (fwHeaders.exists()) {
                    compilerOpts.add("-I${fwHeaders.absolutePath}")
                }
            }
        }
    }
    if (root != null && (compilerOpts.isEmpty() || linkerOpts.isEmpty())) {
        logger.warn(
            "iosNativeLibsRoot is set to '$root' for target '$targetName' but 'include/' or 'lib/' " +
                "was not found. Expected headers (curl/libssh2/libsmb2) under include/ and libs under lib/."
        )
    }
    return IosNativeOpts(
        compilerOpts = compilerOpts.distinct(),
        linkerOpts = linkerOpts.distinct(),
        frameworkNames = frameworkNames.toList()
    )
}

fun webrtcJvmClassifier(): String? {
    val osName = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    return when {
        osName.contains("mac") -> {
            if (arch.contains("aarch64") || arch.contains("arm64")) "macos-aarch64" else "macos-x86_64"
        }
        osName.contains("linux") -> {
            when {
                arch.contains("aarch64") || arch.contains("arm64") -> "linux-aarch64"
                arch.contains("arm") -> "linux-aarch32"
                arch.contains("x86_64") || arch.contains("amd64") -> "linux-x86_64"
                else -> null
            }
        }
        osName.contains("windows") -> "windows-x86_64"
        else -> null
    }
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

    val iosArm64Target = iosArm64()
    val iosSimulatorArm64Target = iosSimulatorArm64()

    listOf(iosArm64Target, iosSimulatorArm64Target).forEach { iosTarget ->
        val nativeOpts = iosNativeOptsFor(iosTarget.name)
        val nativeCompilerOpts = nativeOpts.compilerOpts
        val nativeLinkerOpts = nativeOpts.linkerOpts
        val frameworkNames = nativeOpts.frameworkNames
        iosTarget.binaries.all {
            val baseLinkerOpts = mutableListOf(
                "-lsqlite3",
                "-lcurl",
                "-lssh2",
                "-lsmb2",
                "-lssl",
                "-lcrypto",
                "-lz"
            )
            val frameworkToLibFlag = mapOf(
                "libcurl" to "-lcurl",
                "libssh2" to "-lssh2",
                "libsmb2" to "-lsmb2"
            )
            frameworkNames.forEach { framework ->
                frameworkToLibFlag[framework]?.let { baseLinkerOpts.remove(it) }
            }
            val frameworkLinkerOpts = frameworkNames.flatMap { listOf("-framework", it) }
            linkerOpts(*(baseLinkerOpts + frameworkLinkerOpts + nativeLinkerOpts).toTypedArray())
        }
        iosTarget.compilations.getByName("main").cinterops {
            val base = project.file("src/iosMain/cinterop")
            val libcurl by creating {
                defFile(base.resolve("libcurl.def"))
                if (nativeCompilerOpts.isNotEmpty()) compilerOpts(*nativeCompilerOpts.toTypedArray())
                if (nativeLinkerOpts.isNotEmpty()) linkerOpts(*nativeLinkerOpts.toTypedArray())
            }
            val libssh2 by creating {
                defFile(base.resolve("libssh2.def"))
                if (nativeCompilerOpts.isNotEmpty()) compilerOpts(*nativeCompilerOpts.toTypedArray())
                if (nativeLinkerOpts.isNotEmpty()) linkerOpts(*nativeLinkerOpts.toTypedArray())
            }
            val libsmb2 by creating {
                defFile(base.resolve("libsmb2.def"))
                compilerOpts("-I${base.absolutePath}")
                if (nativeCompilerOpts.isNotEmpty()) compilerOpts(*nativeCompilerOpts.toTypedArray())
                if (nativeLinkerOpts.isNotEmpty()) linkerOpts(*nativeLinkerOpts.toTypedArray())
            }
        }
    }

    jvm()

    js {
        browser()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        compilerOptions {
            freeCompilerArgs.add("-Xwasm-use-new-exception-proposal")
        }
    }

    sourceSets {
        val commonMain = getByName("commonMain")
        val androidMain = getByName("androidMain")
        val jvmMain = getByName("jvmMain")
        val jsMain = getByName("jsMain")
        val wasmJsMain = getByName("wasmJsMain")
        val iosMain = maybeCreate("iosMain")
        val jvmAndAndroidMain = maybeCreate("jvmAndAndroidMain").apply {
            dependsOn(commonMain)
        }
//        val iosX64Main = getByName("iosX64Main")
        val iosArm64Main = getByName("iosArm64Main")
        val iosSimulatorArm64Main = getByName("iosSimulatorArm64Main")

        val serverRouteMain = maybeCreate("serverRouteMain").apply {
            dependsOn(commonMain)
        }
        val nonJvmMain = maybeCreate("nonJvmMain").apply {
            dependsOn(commonMain)
        }

        androidMain.dependsOn(nonJvmMain)
        androidMain.dependsOn(jvmAndAndroidMain)
        androidMain.dependsOn(serverRouteMain)
        jvmMain.dependsOn(serverRouteMain)
        jvmMain.dependsOn(jvmAndAndroidMain)
        iosMain.dependsOn(nonJvmMain)
        iosMain.dependsOn(serverRouteMain)
        jsMain.dependsOn(nonJvmMain)
        wasmJsMain.dependsOn(nonJvmMain)
//        iosX64Main.dependsOn(iosMain)
        iosArm64Main.dependsOn(iosMain)
        iosSimulatorArm64Main.dependsOn(iosMain)

        commonMain.dependencies {
            // put your Multiplatform dependencies here
            implementation(compose.runtime)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)
            implementation(compose.components.resources)


            implementation(libs.voyager.navigator)
            implementation(libs.compose.image.loader)
            implementation(libs.napier)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.protobuf)
            implementation(libs.kotlinx.datetime)
            implementation(libs.multiplatform.settings)
            implementation(libs.koin.core)
            implementation(libs.koin.test)
            implementation(libs.koin.compose)
            implementation(libs.sqldelight.driver.adapters)

            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.auth)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.protobuf)
            implementation(libs.ktor.client.websockets)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cors)
            implementation(libs.ktor.server.html.builder)
            implementation(libs.ktor.server.websockets)
//            IOS不支持
//            implementation(libs.ktor.server.compression)
//            implementation(libs.ktor.server.call.logging)
            implementation(libs.ktor.server.host.common)
            implementation(libs.ktor.http)

            implementation(libs.qrcoder)


            implementation(libs.compose.settings.ui)
            implementation(libs.compose.settings.ui.extended)
            implementation(libs.reorderable)
            implementation(libs.material.kolor)

        }
        jvmAndAndroidMain.dependencies {
            implementation(libs.commons.net)
            implementation(libs.apache.sshd.core)
            implementation(libs.apache.sshd.sftp)
            implementation(libs.bouncycastle.bcprov)
            implementation(libs.smbj)
        }
        nonJvmMain.dependencies {
            implementation(libs.webrtc.kmp)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            implementation(libs.androidx.appcompat)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.material3)
            implementation(libs.androidx.activity.compose)
            implementation(libs.compose.ui.tooling)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.tink.android)
            implementation(libs.ktor.server.cio)
//            implementation(libs.ktor.server.netty)
            implementation(libs.androidx.datastore.preferences)
            implementation(libs.napier)
            implementation(libs.sqldelight.driver.adapters)
            implementation(libs.sqldelight.driver.android)
            implementation(libs.shizuku.api)
            implementation(libs.shizuku.provider)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.darwin)
            implementation(libs.ktor.server.cio)
            implementation(libs.napier)
            implementation(libs.sqldelight.driver.adapters)
            implementation(libs.sqldelight.driver.native)
        }
        jsMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.js)
            implementation(libs.napier)
            implementation(libs.sqldelight.driver.adapters)
            implementation(libs.sqldelight.driver.js)
            implementation(npm("@cashapp/sqldelight-sqljs-worker", sqlDelightVersion))
            implementation(npm("crypto-js", "4.2.0"))
        }
        wasmJsMain.dependencies {
            implementation(npm("@cashapp/sqldelight-sqljs-worker", sqlDelightVersion))
            implementation(npm("crypto-js", "4.2.0"))
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.ktor.server.netty)
            implementation(libs.jasypt)
            implementation(libs.napier)
            implementation(libs.knotify)
            implementation(libs.sqldelight.driver.adapters)
            implementation(libs.sqldelight.driver.sqlite)
            implementation(libs.webrtc.java)
            webrtcJvmClassifier()?.let { classifier ->
                implementation("dev.onvoid.webrtc:webrtc-java:$webrtcJavaVersion:$classifier")
            }
        }
        jvmTest.dependencies {
            implementation(libs.koin.test)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.mock)
        }
    }
}

android {
    namespace = "app.filemanager.shared"
    compileSdk = libs.versions.android.compile.sdk.get().toInt()
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    defaultConfig {
        minSdk = libs.versions.android.min.sdk.get().toInt()
    }
}

sqldelight {
    databases {
        create("FileManagerDatabase") {
            packageName.set("app.filemanager.db")
        }
    }
}
