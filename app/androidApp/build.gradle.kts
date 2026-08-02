import java.io.File
import java.util.Properties
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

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
val debugStoreFile = project.file("signing/debug.keystore")
val hasDebugSigning = debugStoreFile.exists()
val releaseNetworkSecurityConfig = layout.projectDirectory.file(
    "src/main/res/xml/network_security_config.xml"
)
val verifyReleaseNetworkSecurityConfig by tasks.registering {
    group = "verification"
    description = "Verifies that release-wide Android TLS trust remains system-CA-only."
    inputs.file(releaseNetworkSecurityConfig)
    doLast {
        val config = inputs.files.singleFile.readText()
        check(!Regex("""<certificates\s+[^>]*src\s*=\s*[\"']user[\"']""").containsMatchIn(config)) {
            "Release network security config must not globally trust user-installed CAs"
        }
        check(Regex("""<certificates\s+[^>]*src\s*=\s*[\"']system[\"']""").containsMatchIn(config)) {
            "Release network security config must retain the Android system CA trust anchor"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(projects.app.shared)
    implementation(projects.core)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.material3)
    implementation(libs.koin.android)
    implementation(libs.koin.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.multiplatform.settings)
    implementation(libs.napier)
    implementation(libs.compose.uiToolingPreview)

    debugImplementation(libs.compose.ui.tooling)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

android {
    namespace = "com.folderspan"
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
        applicationId = "com.folderspan"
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
            pickFirsts += "/META-INF/LICENSE.md"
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

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(verifyReleaseNetworkSecurityConfig)
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}
