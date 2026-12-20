import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

buildscript { dependencies { classpath(files(rootProject.buildscript.configurations.getByName("classpath"))) } }

val includeProMain = findProject(":proMain") != null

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

extensions.configure<KotlinMultiplatformExtension> {
    targets.withType<KotlinNativeTarget>().matching { it.name in setOf("iosArm64", "iosSimulatorArm64") }.configureEach {
        val nativeLinkerOpts = composeIosNativeLinkerOpts(name)
        binaries.configureEach {
            linkerOpts("-lsqlite3", "-lcurl", "-lssh2", "-lsmb2", "-lssl", "-lcrypto", "-lz", *nativeLinkerOpts.toTypedArray())
        }
    }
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
