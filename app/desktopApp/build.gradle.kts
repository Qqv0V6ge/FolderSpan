import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.Optional
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.process.ExecOperations
import org.gradle.api.file.FileSystemOperations
import java.io.ByteArrayOutputStream
import java.util.Properties
import java.nio.file.Files
import javax.inject.Inject
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeHotReload)
    alias(libs.plugins.composeCompiler)
}

abstract class DesktopRunClasspath : BuildService<BuildServiceParameters.None>, AutoCloseable {
    private var snapshot: File? = null

    fun isolate(classpath: Set<File>, workspace: File): List<File> {
        check(snapshot == null)
        val directory = Files.createTempDirectory("folderspan-desktop-run-").toFile()
        snapshot = directory
        val workspacePath = workspace.toPath().toAbsolutePath().normalize()
        return classpath.mapIndexed { index, entry ->
            if (!entry.exists() || !entry.toPath().toAbsolutePath().normalize().startsWith(workspacePath)) {
                entry
            } else {
                directory.resolve(index.toString()).resolve(entry.name).also { destination ->
                    check(entry.copyRecursively(destination)) { "Could not snapshot desktop runtime entry ${entry.name}" }
                }
            }
        }
    }

    override fun close() {
        snapshot?.deleteRecursively()
    }
}

abstract class PreparePatchedMediaRuntime : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val originalJar: ConfigurableFileCollection
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeRecipe: DirectoryProperty
    @get:Input
    abstract val pythonCommand: Property<String>
    @get:Input
    @get:Optional
    abstract val jdkHome: Property<String>
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceArchive: RegularFileProperty
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun prepare() {
        execOperations.exec {
            commandLine(pythonCommand.get(), nativeRecipe.file("prepare.py").get().asFile,
                originalJar.singleFile, outputDirectory.get().asFile)
            jdkHome.orNull?.let { args("--jdk", it) }
            sourceArchive.orNull?.let { args("--source-archive", it.asFile) }
        }
    }
}

abstract class PrepareDesktopNativeJars : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val jars: ConfigurableFileCollection
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val script: RegularFileProperty
    @get:Input
    abstract val platform: Property<String>
    @get:Input
    abstract val architecture: Property<String>
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun prepare() {
        val output = outputDirectory.get().asFile
        check(output.deleteRecursively()) { "Cannot clear native JAR staging directory" }
        val inputs = jars.files.sortedBy { it.name }
        check(inputs.distinctBy { it.name }.size == inputs.size) { "Conflicting desktop native JAR names" }
        execOperations.exec {
            val launcher = if (platform.get() == "windows") "java.exe" else "java"
            executable = File(System.getProperty("java.home"), "bin/$launcher").absolutePath
            args(script.get().asFile, platform.get(), architecture.get(), output)
            args(inputs)
        }
    }
}

abstract class PrepareMacStoreNatives : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val runtimeJars: ConfigurableFileCollection
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val script: RegularFileProperty
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val folderAccessSource: RegularFileProperty
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val compatibilityClasses: DirectoryProperty
    @get:Input
    abstract val architecture: Property<String>
    @get:Input
    abstract val includeWebRtc: Property<Boolean>
    @get:OutputDirectory
    abstract val resourceDirectory: DirectoryProperty
    @get:OutputDirectory
    abstract val patchedRuntimeDirectory: DirectoryProperty
    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun prepare() {
        val arch = architecture.get()
        val extraArgs = if (includeWebRtc.get()) emptyList() else listOf("--without-webrtc")
        execOperations.exec {
            commandLine(listOf("python3", script.get().asFile.absolutePath) + extraArgs + listOf(
                resourceDirectory.get().dir("macos-$arch/native").asFile.absolutePath,
                if (arch == "arm64") "arm64" else "x86_64", folderAccessSource.get().asFile.absolutePath,
                compatibilityClasses.get().asFile.absolutePath, patchedRuntimeDirectory.get().asFile.absolutePath) +
                runtimeJars.files.map { it.absolutePath }.sorted())
        }
    }
}

abstract class FinalizeMacStoreImage : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceApp: DirectoryProperty
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val privacyManifest: RegularFileProperty
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val entitlements: RegularFileProperty
    @get:Input
    abstract val requireDistributionSignature: Property<Boolean>
    @get:Input
    @get:Optional
    abstract val signingKeychain: Property<String>
    @get:OutputDirectory
    abstract val appDirectory: DirectoryProperty
    @get:Inject
    abstract val execOperations: ExecOperations
    @get:Inject
    abstract val fileOperations: FileSystemOperations

    @TaskAction
    fun finalizeImage() {
        val source = sourceApp.get().asFile
        val destination = appDirectory.get().asFile
        fileOperations.delete { delete(destination) }
        execOperations.exec { commandLine("/usr/bin/ditto", source.absolutePath, destination.absolutePath) }
        val resources = destination.resolve("Contents/Resources").apply { mkdirs() }
        privacyManifest.get().asFile.copyTo(resources.resolve("PrivacyInfo.xcprivacy"), overwrite = true)
        val signature = ByteArrayOutputStream()
        execOperations.exec {
            commandLine("/usr/bin/codesign", "--display", "--verbose=2", source.absolutePath)
            errorOutput = signature
            standardOutput = ByteArrayOutputStream()
        }
        val authority = signature.toString().lineSequence().firstOrNull { it.startsWith("Authority=") }?.substringAfter('=')
        check(!requireDistributionSignature.get() || authority != null) { "Missing Mac App Distribution signature" }
        execOperations.exec {
            commandLine(listOf("/usr/bin/codesign", "--force", "--sign", authority ?: "-", "--options", "runtime",
                "--entitlements", entitlements.get().asFile.absolutePath) +
                (signingKeychain.orNull?.let { listOf("--keychain", it) } ?: emptyList()) + destination.absolutePath)
        }
        // The App Store package is installed by root and must be readable by ordinary users.
        execOperations.exec { commandLine("/bin/chmod", "-RP", "a+rX", destination.absolutePath) }
        execOperations.exec {
            commandLine("/usr/bin/codesign", "--verify", "--deep", "--strict", destination.absolutePath)
        }
    }
}

val desktopPackageName = "com.folderspan"
val desktopAppName = "FolderSpan"
val desktopPackageVersion = providers.gradleProperty("releaseVersion")
    .map { item -> item.removePrefix("v") }
    .orElse("2.0.0")
    .get()
val desktopPackageDescription = "FolderSpan"
val desktopPackageVendor = "FolderSpan"
val macAppStoreEnabled = providers.gradleProperty("macAppStore")
    .map(String::toBooleanStrict).orElse(false).get()
val desktopPluginsEnabled = findProject(":plugin") != null
val desktopMacOs = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
val desktopPluginJvmArgs = if (desktopPluginsEnabled) buildList {
    if (desktopMacOs) add("-XstartOnFirstThread")
    add("-Dnucleus.app.id=${if (macAppStoreEnabled) "com.folderspan.FolderSpan" else desktopPackageName}")
    add("-Dnucleus.app.name=$desktopAppName")
    add("-Dnucleus.app.linux.desktop.entry.id=$desktopPackageName-$desktopAppName")
    add("-Dnucleus.app.linux.startup.wm.class=$desktopAppName")
    add("-Dcompose.native.tray.appId=$desktopPackageName")
} else emptyList()
val macAppStoreResources = layout.buildDirectory.dir("generated/mac-appstore-resources")
val macAppStoreRuntime = layout.buildDirectory.dir("generated/mac-appstore-runtime")
val macNativeArch = if (System.getProperty("os.arch").lowercase() in setOf("aarch64", "arm64")) "arm64" else "x64"
val desktopRuntimeClasspath = files(configurations.named("runtimeClasspath"))
val mediaFixPlatform = if (desktopPluginsEnabled && System.getProperty("os.arch").lowercase() in setOf("amd64", "x86_64")) {
    when {
        System.getProperty("os.name").startsWith("Linux", ignoreCase = true) -> "linux"
        System.getProperty("os.name").startsWith("Windows", ignoreCase = true) -> "windows"
        else -> null
    }
} else null
val macNativeScript = layout.projectDirectory.file("scripts/prepare-mac-app-store-native-libraries.py").asFile
val macFolderAccessSource = layout.projectDirectory.file("src/main/native/macos/FolderAccess.m").asFile
val compileMacAppStoreLoaders = tasks.register<JavaCompile>("compileMacAppStoreLoaders") {
    enabled = macAppStoreEnabled
    source(fileTree("src/macAppStoreCompat/java") { include("**/*.java") })
    classpath = files()
    destinationDirectory.set(layout.buildDirectory.dir("classes/mac-appstore-compat"))
    options.release.set(11)
}
val prepareMacAppStoreNativeLibraries = tasks.register<PrepareMacStoreNatives>("prepareMacAppStoreNativeLibraries") {
    enabled = macAppStoreEnabled
    runtimeJars.from(desktopRuntimeClasspath)
    script.set(macNativeScript)
    folderAccessSource.set(macFolderAccessSource)
    compatibilityClasses.set(compileMacAppStoreLoaders.flatMap { it.destinationDirectory })
    architecture.set(macNativeArch)
    includeWebRtc.set(rootProject.findProject(":proMain") != null)
    resourceDirectory.set(macAppStoreResources)
    patchedRuntimeDirectory.set(macAppStoreRuntime)
}

require(Regex("""\d+\.\d+\.\d+""").matches(desktopPackageVersion)) {
    "releaseVersion must use MAJOR.MINOR.PATCH format, but was '$desktopPackageVersion'."
}

val macPermissionUsagePlist = """
    <key>NSLocalNetworkUsageDescription</key>
    <string>FolderSpan scans and connects to devices on your local network for file sharing.</string>
    <key>NSDesktopFolderUsageDescription</key>
    <string>FolderSpan accesses your Desktop to manage files and folders at your request.</string>
    <key>NSDocumentsFolderUsageDescription</key>
    <string>FolderSpan accesses your Documents to manage files and folders at your request.</string>
    <key>NSDownloadsFolderUsageDescription</key>
    <string>FolderSpan accesses your Downloads to save received files and manage downloads.</string>
    <key>NSNetworkVolumesUsageDescription</key>
    <string>FolderSpan accesses network volumes to browse and transfer files at your request.</string>
    <key>NSRemovableVolumesUsageDescription</key>
    <string>FolderSpan accesses removable drives to browse and transfer files at your request.</string>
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
val packagingResourcesDir = layout.projectDirectory.dir("src/main/resources/packaging")
val desktopProguardEnabled = providers.gradleProperty("compose.desktop.proguard.enabled")
    .map { item -> item.toBoolean() }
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

val isStandardEdition = rootProject.findProject(":proMain") == null
val desktopMinimumJava = if (isStandardEdition) 11 else 21

object DesktopJdk {
    fun major(home: String): Int {
        val release = File(home, "release")
        if (!release.isFile) return 0
        val properties = Properties()
        release.inputStream().use { properties.load(it) }
        return properties.getProperty("JAVA_VERSION").orEmpty().trim('"').takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }
}

val configuredDesktopHome = providers.gradleProperty("compose.desktop.java.home").orNull
val desktopJavaHome = if (configuredDesktopHome != null) {
    resolveJdkHome(configuredDesktopHome)
        ?: error("compose.desktop.java.home must point to a full JDK with jmods")
} else {
    val candidates = listOf(
        providers.environmentVariable("JAVA_HOME").orNull,
        providers.environmentVariable(
            if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "JAVA_HOME_21_ARM64" else "JAVA_HOME_21_X64"
        ).orNull,
        providers.gradleProperty("org.gradle.java.home").orNull,
        System.getProperty("java.home"),
    ).mapNotNull(::resolveJdkHome)
    candidates.firstOrNull { DesktopJdk.major(it) >= desktopMinimumJava } ?: candidates.firstOrNull()
}
val prepareMediaRuntime = mediaFixPlatform?.let { platform ->
    tasks.register<PreparePatchedMediaRuntime>(
        "prepare${platform.replaceFirstChar { it.uppercaseChar() }}X64MediaRuntime",
    ) {
        originalJar.from(desktopRuntimeClasspath.filter { it.name == "media-engine-jvm.jar" })
        nativeRecipe.set(layout.projectDirectory.dir("src/plugin/native/$platform-x64"))
        outputDirectory.set(layout.buildDirectory.dir("generated/$platform-x64-media-runtime"))
        pythonCommand.set(if (platform == "windows") "python" else "python3")
        if (platform == "windows") {
            jdkHome.set(checkNotNull(desktopJavaHome) { "Windows x64 plugin media build requires a JDK" })
            sourceArchive.fileProvider(providers.gradleProperty("nucleusMediaSourceArchive").map { rootProject.file(it) })
        }
    }
}

kotlin {
    sourceSets.named("main") {
        kotlin.srcDir(if (desktopPluginsEnabled) "src/plugin/kotlin" else "src/noPlugin/kotlin")
    }
    if (desktopPluginsEnabled) sourceSets.named("test") { kotlin.srcDir("src/pluginTest/kotlin") }
    compilerOptions {
        jvmTarget.set(if (desktopPluginsEnabled) JvmTarget.JVM_17 else JvmTarget.JVM_11)
    }
}

java {
    sourceCompatibility = if (desktopPluginsEnabled) JavaVersion.VERSION_17 else JavaVersion.VERSION_11
    targetCompatibility = sourceCompatibility
}

dependencies {
    implementation(projects.app.shared)
    implementation(projects.core)

    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    implementation(libs.compose.components.resources)
    if (!desktopPluginsEnabled) implementation(libs.compose.native.tray)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.koin.compose)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.napier)

    testImplementation(kotlin("test"))
    if (desktopPluginsEnabled) {
        val nucleusVersion = libs.versions.nucleus.media.get()
        implementation("dev.nucleusframework:nucleus.nucleus-application:$nucleusVersion")
        implementation("dev.nucleusframework:nucleus.tray:$nucleusVersion")
        implementation(libs.jna)
        testImplementation(project(":plugin"))
        testImplementation(libs.kotlinx.serialization.json)
    }
}

tasks.processResources {
    from(layout.projectDirectory.dir("browser-download")) {
        into("browser-download")
    }
}

if (isStandardEdition) {
    sourceSets.named("main") {
        resources.srcDir(rootProject.tasks.named("prepareLicenseBundle"))
    }
}

compose.desktop {
    application {
        mainClass = "com.folderspan.MainKt"
        desktopJavaHome?.let { item -> javaHome = item }
        jvmArgs += "--enable-native-access=ALL-UNNAMED"
        jvmArgs += desktopNoProxyJvmArgs
        jvmArgs += desktopPluginJvmArgs
        if (macAppStoreEnabled) {
            disableDefaultConfiguration()
            fromFiles(desktopRuntimeClasspath.filter { it.name != "zstd-kmp-jvm-0.4.0.jar" },
                macAppStoreRuntime.map { it.asFileTree.matching { include("*.jar") } })
            mainJar.set(tasks.named<Jar>("jar").flatMap { it.archiveFile })
            fromFiles(tasks.named<Jar>("jar").flatMap { it.archiveFile })
            dependsOn("jar")
            dependsOn(prepareMacAppStoreNativeLibraries.name)
            jvmArgs += listOf(
                "-Dfolderspan.macAppStore=true",
                "-Djava.library.path=\$APPDIR/resources/native",
                "-Djna.boot.library.path=\$APPDIR/resources/native",
                "-Djna.nounpack=true",
                "-Dskiko.library.path=\$APPDIR/resources/native",
                "-Dorg.sqlite.lib.path=\$APPDIR/resources/native",
            )
        } else if (prepareMediaRuntime != null) {
            disableDefaultConfiguration()
            mainJar.set(tasks.named<Jar>("jar").flatMap { it.archiveFile })
            fromFiles(mainJar, desktopRuntimeClasspath.filter { it.name != "media-engine-jvm.jar" },
                prepareMediaRuntime.flatMap { it.outputDirectory.file("media-engine-jvm.jar") })
            dependsOn("jar")
            dependsOn(prepareMediaRuntime.name)
        }

        nativeDistributions {
            val hostOs = System.getProperty("os.name").lowercase()
            val hostFormats = when {
                hostOs.contains("mac") -> if (macAppStoreEnabled) listOf(TargetFormat.Pkg) else listOf(TargetFormat.Dmg, TargetFormat.Pkg)
                hostOs.contains("win") -> listOf(TargetFormat.Msi, TargetFormat.Exe)
                else -> listOf(TargetFormat.Deb, TargetFormat.Rpm)
            }
            targetFormats(*hostFormats.toTypedArray())
            packageVersion = desktopPackageVersion
            description = desktopPackageDescription
            vendor = desktopPackageVendor
            packageName = desktopAppName
            if (isStandardEdition) {
                licenseFile.set(rootProject.file("LICENSE"))
                appResourcesRootDir.set(rootProject.layout.buildDirectory.dir("generated/desktop-license-resources"))
            }
            if (macAppStoreEnabled) {
                appResourcesRootDir.set(prepareMacAppStoreNativeLibraries.flatMap { it.resourceDirectory })
                outputBaseDir.set(layout.buildDirectory.dir("compose/appstore"))
            }
            modules("java.sql", "java.net.http", "java.security.jgss", "java.management", "java.rmi")
            // Nucleus references its Java HTTP proxy on all desktop backends.
            if (desktopPluginsEnabled) modules("jdk.unsupported", "jdk.httpserver")

            linux {
                iconFile.set(packagingResourcesDir.file("icon-512.png"))
                installationPath = "/opt/$desktopPackageName"
                shortcut = true
                menuGroup = "FolderSpan"
                appCategory = "Utility"
                packageName = desktopPackageName
            }

            windows {
                val installVersion = providers.gradleProperty("windowsPackageVersion")
                    .orElse(desktopPackageVersion).get()
                msiPackageVersion = installVersion
                exePackageVersion = installVersion
                iconFile.set(packagingResourcesDir.file("icon.ico"))
                installationPath = """C:\Program Files\FolderSpan"""
                shortcut = true
                menuGroup = "FolderSpan"
            }

            macOS {
                iconFile.set(packagingResourcesDir.file("icon.icns"))
                installationPath = "/Applications"
                bundleID = if (macAppStoreEnabled) "com.folderspan.FolderSpan" else desktopPackageName
                appStore = macAppStoreEnabled
                if (macAppStoreEnabled) {
                    minimumSystemVersion = "12.0"
                    packageVersion = providers.gradleProperty("macAppStoreVersion").orElse("1.0").get()
                    packageBuildVersion = providers.gradleProperty("macAppStoreBuild").orElse("2").get()
                    entitlementsFile.set(packagingResourcesDir.file("appstore-entitlements.plist"))
                    runtimeEntitlementsFile.set(packagingResourcesDir.file("appstore-runtime-entitlements.plist"))
                    providers.gradleProperty("macAppStoreProvisioningProfile").orNull?.let {
                        provisioningProfile.set(file(it))
                    }
                    providers.gradleProperty("macAppStoreRuntimeProvisioningProfile").orNull?.let {
                        runtimeProvisioningProfile.set(file(it))
                    }
                }
                if (!macAppStoreEnabled && providers.gradleProperty("compose.desktop.mac.sign").orNull.toBoolean()) {
                    val directEntitlements = rootProject.layout.projectDirectory.file("packaging/macos/developer-id-entitlements.plist")
                    entitlementsFile.set(directEntitlements)
                    runtimeEntitlementsFile.set(directEntitlements)
                }
                appCategory = "public.app-category.utilities"
                infoPlist {
                    extraKeysRawXml = macPermissionUsagePlist
                }

                signing {
                    sign.set(
                        providers.gradleProperty("compose.desktop.mac.sign")
                            .map { item -> item.toBoolean() }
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
                    configurationFiles.from(project.file("proguard-rules.pro"))
                    if (!isStandardEdition) configurationFiles.from(rootProject.file("proMain/host/proguard-rules.pro"))
                }
            }
        }
    }
}

if (macAppStoreEnabled) {
    val finalizeMacAppStoreImage = tasks.register<FinalizeMacStoreImage>("finalizeMacAppStoreImage") {
        dependsOn("createDistributable")
        sourceApp.set(layout.buildDirectory.dir("compose/appstore/main/app/FolderSpan.app"))
        privacyManifest.set(packagingResourcesDir.file("appstore-privacy.xcprivacy"))
        entitlements.set(packagingResourcesDir.file("appstore-entitlements.plist"))
        requireDistributionSignature.set(providers.gradleProperty("compose.desktop.mac.sign").map(String::toBoolean).orElse(false))
        signingKeychain.set(providers.gradleProperty("compose.desktop.mac.signing.keychain"))
        appDirectory.set(layout.buildDirectory.dir("compose/appstore/store-ready/FolderSpan.app"))
    }
    afterEvaluate {
        tasks.named<AbstractJPackageTask>("packagePkg") {
            dependsOn(finalizeMacAppStoreImage)
            appImage.set(layout.buildDirectory.dir("compose/appstore/store-ready"))
        }
    }
}

// Trim only jpackage inputs, after any media or App Store loader patches.
// Leave dependency caches, developer runs and the original classpath order intact.
afterEvaluate {
    val os = System.getProperty("os.name").lowercase()
    val platform = when {
        os.startsWith("windows") -> "windows"
        os.startsWith("mac") -> "macos"
        os.startsWith("linux") -> "linux"
        else -> return@afterEvaluate
    }
    val arch = when (System.getProperty("os.arch").lowercase()) {
        "amd64", "x86_64" -> "x64"
        "aarch64", "arm64" -> "arm64"
        else -> return@afterEvaluate
    }
    val nativeJars = Regex("""(?:nucleus\..+|media-engine-jvm|ComposeNativeTray-jvm|jna-\d.*|sqlite-jdbc-.+|zstd-kmp-jvm-.+)\.jar""")
    // Compose 1.13 can run jpackage twice for AppImage, replacing the linked JRE.
    // Keep the Linux task names while using the same image as the TAR and installers.
    if (platform == "linux") {
        for (variant in listOf("", "Release")) {
            val create = tasks.named("create${variant}Distributable")
            tasks.register("package${variant}AppImage") {
                group = "compose desktop"
                dependsOn(create)
            }
            tasks.named("package${variant}DistributionForCurrentOS") { dependsOn(create) }
        }
    }
    // Older Compose versions feed JARs to each installer instead of using an app image.
    tasks.withType<AbstractJPackageTask>().names.toList().forEach { name ->
        val image = tasks.named<AbstractJPackageTask>(name).get()
        if (image.appImage.isPresent) return@forEach
        val original = objects.fileCollection().from(image.files.from.toList())
        val output = layout.buildDirectory.dir("generated/desktop-native-jars/${image.name}")
        val prepare = tasks.register<PrepareDesktopNativeJars>("prepare${image.name.replaceFirstChar { it.uppercaseChar() }}NativeJars") {
            jars.from(original.filter { it.name.matches(nativeJars) })
            script.set(layout.projectDirectory.file("scripts/TrimDesktopNatives.java"))
            this.platform.set(platform)
            architecture.set(arch)
            outputDirectory.set(output)
        }
        image.dependsOn(prepare)
        image.files.setFrom(original.elements.map { entries ->
            entries.map { entry ->
                val file = entry.asFile
                if (file.name.matches(nativeJars)) output.get().file(file.name).asFile else file
            }
        })
    }
}

fun registerTarGzTask(
    taskName: String,
    appImageTaskName: String,
    binaryDirectoryName: String
) {
    val appImageDirectory = layout.buildDirectory.dir(
        "compose/binaries/$binaryDirectoryName/app/$desktopAppName"
    )
    val archiveDirectory = layout.buildDirectory.dir(
        "compose/binaries/$binaryDirectoryName/targz"
    )
    tasks.register<Tar>(taskName) {
        dependsOn(appImageTaskName)
        from(appImageDirectory)
        // Gradle 9 defaults archive files to 0644, which makes the launcher unusable.
        useFileSystemPermissions()
        archiveBaseName.set(desktopPackageName)
        archiveVersion.set(desktopPackageVersion)
        archiveExtension.set("tar.gz")
        compression = Compression.GZIP
        destinationDirectory.set(archiveDirectory)
        group = "compose desktop"
        description = "Package the app image as a .tar.gz archive."
        onlyIf { System.getProperty("os.name").lowercase().contains("linux") }
    }
}

// Compose's Deb and Rpm tasks consume the same app directory that AppImage produces.
tasks.configureEach {
    when (name) {
        "packageDeb", "packageRpm" -> dependsOn("packageAppImage")
        "packageReleaseDeb", "packageReleaseRpm" -> dependsOn("packageReleaseAppImage")
    }
}

registerTarGzTask("packageTarGz", "packageAppImage", "main")
registerTarGzTask("packageReleaseTarGz", "packageReleaseAppImage", "main-release")

fun registerGuidedDmgTask(taskName: String, distributableTaskName: String, binaryDirectoryName: String) {
    val installerDirectory = layout.projectDirectory.dir("installer")
    val appImageDirectory = layout.buildDirectory.dir("compose/binaries/$binaryDirectoryName/app/$desktopAppName.app")
    val dmgFile = layout.buildDirectory.file("compose/binaries/$binaryDirectoryName/dmg/$desktopAppName-$desktopPackageVersion.dmg")
    val signingEnabled = providers.gradleProperty("compose.desktop.mac.sign").orElse("false").get()
    val signingIdentity = providers.gradleProperty("compose.desktop.mac.signing.identity").orElse("").get()
    val signingKeychain = providers.gradleProperty("compose.desktop.mac.signing.keychain").orElse("").get()
    tasks.register<Exec>(taskName) {
        dependsOn(distributableTaskName)
        inputs.dir(appImageDirectory)
        inputs.files(fileTree(installerDirectory) { exclude(".build/**", ".swiftpm/**", "build/**") })
        inputs.files(packagingResourcesDir.file("icon.icns"), packagingResourcesDir.file("icon-1024.png"))
        inputs.property("version", desktopPackageVersion)
        inputs.property("sign", signingEnabled)
        inputs.property("identity", signingIdentity)
        inputs.property("keychain", signingKeychain)
        outputs.file(dmgFile)
        group = "compose desktop"
        description = "Package the native, bilingual FolderSpan installer as a DMG."
        onlyIf { System.getProperty("os.name").lowercase().contains("mac") }
        commandLine(
            "bash", installerDirectory.file("package-dmg.sh").asFile.absolutePath,
            appImageDirectory.get().asFile.absolutePath, dmgFile.get().asFile.absolutePath, desktopPackageVersion
        )
        environment("FOLDERSPAN_INSTALLER_SIGN", signingEnabled)
        environment("FOLDERSPAN_INSTALLER_SIGN_IDENTITY", signingIdentity)
        environment("FOLDERSPAN_INSTALLER_SIGN_KEYCHAIN", signingKeychain)
    }
}

if (System.getProperty("os.name").lowercase().contains("mac") && !macAppStoreEnabled) {
    registerGuidedDmgTask("packageGuidedDmg", "createDistributable", "main")
    registerGuidedDmgTask("packageReleaseGuidedDmg", "createReleaseDistributable", "main-release")
    // Keep existing local/CI commands and Compose's notarization input directory.
    afterEvaluate {
        tasks.named("packageDmg") {
            dependsOn("packageGuidedDmg")
            enabled = false
        }
        tasks.named("packageReleaseDmg") {
            dependsOn("packageReleaseGuidedDmg")
            enabled = false
        }
    }
    tasks.register<Exec>("testMacInstaller") {
        group = "verification"
        description = "Test installer localization and filesystem transactions."
        commandLine("swift", "test", "--package-path", layout.projectDirectory.dir("installer").asFile.absolutePath)
    }
    tasks.named("check") { dependsOn("testMacInstaller") }
}

tasks.withType<AbstractJLinkTask>().configureEach {
    // Pro Markdown rendering libraries contain Java 21 class files, even when Kotlin targets 17.
    val minimum = desktopMinimumJava
    inputs.property("desktopRuntimeMinimum", minimum)
    inputs.property("desktopRuntimeMajor", javaHome.map { DesktopJdk.major(it) })
    // Share constant strings; ZIP compression makes the outer installer/archive larger.
    freeArgs.add("--compress=1")
    doFirst {
        val javaHomePath = javaHome.get()
        check(DesktopJdk.major(javaHomePath) >= minimum) {
            "Desktop packaging requires JDK $minimum or newer. Set -Pcompose.desktop.java.home to a compatible JDK (current: $javaHomePath)."
        }
        check(File(javaHomePath, "jmods").isDirectory) {
            "Packaging requires a full JDK with jmods. Set compose.desktop.java.home, JAVA_HOME, or org.gradle.java.home."
        }
    }
}

val desktopRunClasspath = gradle.sharedServices.registerIfAbsent("folderspanDesktopRunClasspath", DesktopRunClasspath::class) {}
val desktopWorkspace = rootProject.layout.projectDirectory.asFile
tasks.withType<JavaExec>().configureEach {
    jvmArgs(desktopNoProxyJvmArgs)
    if (name == "run") {
        notCompatibleWithConfigurationCache("Snapshots the mutable local runtime classpath before launch")
        usesService(desktopRunClasspath)
        val launchClasspath = objects.fileCollection()
        doFirst {
            // Gradle can rewrite project jars while this JVM is still loading their classes.
            launchClasspath.setFrom(desktopRunClasspath.get().isolate(classpath.files, desktopWorkspace))
            classpath = launchClasspath
        }
    }
}

if (isStandardEdition) {
    tasks.matching { it.name == "prepareAppResources" }.configureEach {
        dependsOn(rootProject.tasks.named("prepareDesktopLicenseResources"))
    }
    // Compose marks appResourcesDir as internal; include it in packaging fingerprints.
    tasks.withType<AbstractJPackageTask>().configureEach {
        inputs.dir(appResourcesDir)
            .withPropertyName("applicationResources")
            .withPathSensitivity(PathSensitivity.RELATIVE)
            .optional()
    }
}

// The desktop runtime with plugins exceeds the classic ZIP entry limit.
tasks.withType<org.gradle.api.tasks.bundling.Zip>().configureEach {
    if (name.startsWith("packageUberJar")) {
        isZip64 = true
        // Dependency signatures describe their original manifests, not the merged JAR.
        exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "META-INF/*.EC")
    }
}
