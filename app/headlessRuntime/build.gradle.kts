import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.bundling.Jar
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val runtimePackageName = "com.folderspan.runtime"
val runtimeAppName = "FolderSpan-Runtime"
val runtimePackageVersion = providers.gradleProperty("releaseVersion")
    .map { item -> item.removePrefix("v") }
    .orElse("1.0.0")
    .get()

require(Regex("""\d+\.\d+\.\d+""").matches(runtimePackageVersion)) {
    "releaseVersion must use MAJOR.MINOR.PATCH format, but was '$runtimePackageVersion'."
}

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

val runtimeJavaHome = listOf(
    providers.gradleProperty("compose.desktop.java.home").orNull,
    providers.environmentVariable("JAVA_HOME").orNull,
    providers.gradleProperty("org.gradle.java.home").orNull,
    System.getProperty("java.home")
).firstNotNullOfOrNull(::resolveJdkHome)

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    implementation(projects.core)
    // Compose packaging requires its compiler plugin; the entry point itself has no UI.
    compileOnly(libs.compose.runtime)
    implementation(libs.multiplatform.settings)
    implementation(libs.napier)
    implementation(libs.kotlinx.coroutines.core)
}

val embedWebUi = tasks.register<Copy>("embedWebUiDistribution") {
    group = "distribution"
    description = "Embed the JS production Web UI into the headless runtime classpath."
    dependsOn(":app:webApp:jsBrowserDistribution")
    from(project(":app:webApp").layout.buildDirectory.dir("dist/js/productionExecutable"))
    into(layout.buildDirectory.dir("generated/web-ui"))
}

// Embed production assets only when packaging; IDE hot runs also consume processResources.
tasks.named<Jar>("jar") {
    dependsOn(embedWebUi)
    from(layout.buildDirectory.dir("generated/web-ui")) {
        into("web-ui")
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
}

compose.desktop {
    application {
        mainClass = "com.folderspan.runtime.MainKt"
        runtimeJavaHome?.let { item -> javaHome = item }
        jvmArgs += "--enable-native-access=ALL-UNNAMED"

        nativeDistributions {
            val hostOs = System.getProperty("os.name").lowercase()
            val hostFormats = when {
                hostOs.contains("mac") -> listOf(TargetFormat.Dmg, TargetFormat.Pkg)
                hostOs.contains("win") -> listOf(TargetFormat.Msi, TargetFormat.Exe)
                else -> listOf(TargetFormat.AppImage, TargetFormat.Deb, TargetFormat.Rpm)
            }
            targetFormats(*hostFormats.toTypedArray())
            packageVersion = runtimePackageVersion
            description = "FolderSpan headless runtime"
            vendor = "FolderSpan"
            packageName = runtimeAppName
            modules("java.sql")
        }
    }
}

// Compose's default run task depends on the packaged JAR, including the production Web UI.
// Local development needs only JVM classes and the unminified browser distribution.
afterEvaluate {
    tasks.named<JavaExec>("run") {
        setDependsOn(listOf("prepareAppResources"))
        classpath = files(sourceSets.main.get().output, configurations.runtimeClasspath)
    }
    tasks.withType<JavaExec>().matching { it.name == "run" || it.name == "hotRun" }.configureEach {
        dependsOn(":app:webApp:jsBrowserDevelopmentExecutableDistribution")
        systemProperty(
            "folderspan.webUi.root",
            project(":app:webApp").layout.buildDirectory.dir("dist/js/developmentExecutable").get().asFile.absolutePath,
        )
    }
    // The IDE can also launch hotRunAsync through this argument-file task.
    tasks.matching { it.name == "hotRunArgfile" }.configureEach {
        dependsOn(":app:webApp:jsBrowserDevelopmentExecutableDistribution")
    }
}

tasks.withType<AbstractJLinkTask>().configureEach {
    freeArgs.add("--compress=1")
    dependsOn(embedWebUi)
    doFirst {
        val javaHomePath = javaHome.get()
        check(File(javaHomePath, "jmods").isDirectory) {
            "Packaging requires a full JDK with jmods. Set compose.desktop.java_home, JAVA_HOME, or org.gradle.java.home."
        }
    }
}
