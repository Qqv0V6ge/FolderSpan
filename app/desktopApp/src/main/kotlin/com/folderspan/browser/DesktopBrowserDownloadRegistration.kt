package com.folderspan.browser

import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal const val BROWSER_HOST_NAME = "com.folderspan.download"
internal const val CHROME_EXTENSION_ORIGIN = "chrome-extension://lblhomklcaplndjanbhelepfmfhphlao/"
internal const val FIREFOX_EXTENSION_ID = "download@folderspan.com"

internal fun packagedBrowserLauncher(): Path? {
    val launcher = sequenceOf(
        System.getProperty("jpackage.app-path"),
        ProcessHandle.current().info().command().orElse(null),
    ).filterNotNull().map { Path.of(it).normalize() }.firstOrNull { path ->
        val name = path.fileName.toString().lowercase()
        path.isAbsolute && Files.isExecutable(path) && (name == "folderspan" || name == "folderspan.exe")
    } ?: return null
    val appDir = System.getenv("APPDIR")?.let { Path.of(it).normalize() }
    val appImage = System.getenv("APPIMAGE")?.let { Path.of(it).normalize() }
    return appImage?.takeIf {
        appDir != null && launcher.startsWith(appDir) && it.isAbsolute && Files.isExecutable(it)
    } ?: launcher
}

internal fun handleBrowserDownloadRegistration(args: Array<String>): Boolean {
    val install = when (args.singleOrNull()) {
        "--install-browser-download" -> true
        "--remove-browser-download" -> false
        else -> return false
    }
    val home = Path.of(System.getProperty("user.home"))
    val launcher = if (install) {
        packagedBrowserLauncher() ?: throw IOException("Run this command with an installed FolderSpan launcher.")
    } else null
    val os = System.getProperty("os.name").lowercase()
    when {
        os.startsWith("windows") -> updateWindowsManifests(home, launcher)
        os.startsWith("mac") -> {
            val support = home.resolve("Library/Application Support")
            listOf("Google/Chrome", "Chromium", "Microsoft Edge").forEach { browser ->
                updateManifest(support.resolve("$browser/NativeMessagingHosts"), launcher, firefox = false)
            }
            updateManifest(support.resolve("Mozilla/NativeMessagingHosts"), launcher, firefox = true)
        }
        else -> {
            val config = System.getenv("XDG_CONFIG_HOME")?.let { Path.of(it) }
                ?.takeIf { it.isAbsolute } ?: home.resolve(".config")
            listOf("google-chrome", "chromium", "microsoft-edge").forEach { browser ->
                updateManifest(config.resolve("$browser/NativeMessagingHosts"), launcher, firefox = false)
            }
            updateManifest(home.resolve(".mozilla/native-messaging-hosts"), launcher, firefox = true)
        }
    }
    if (install) extractBrowserExtension(resolveDesktopApplicationDataDirectory().resolve("browser-extension"))
    return true
}

private fun extractBrowserExtension(directory: Path) {
    val resources = listOf("manifest.json", "background.js", "_locales/en/messages.json", "_locales/zh_CN/messages.json")
    resources.forEach { name ->
        val target = directory.resolve(name)
        Files.createDirectories(target.parent)
        val source = checkNotNull(DesktopBrowserDownloadInbox::class.java.getResourceAsStream("/browser-download/$name"))
        source.use { Files.copy(it, target, REPLACE_EXISTING) }
    }
    println(directory)
}

private fun updateWindowsManifests(home: Path, launcher: Path?) {
    val directory = System.getenv("LOCALAPPDATA")?.let { Path.of(it) }
        ?.takeIf { it.isAbsolute } ?: home.resolve("AppData/Local")
    val manifests = directory.resolve("FolderSpan/browser-download")
    val registryPaths = mapOf(
        "Google\\Chrome\\NativeMessagingHosts" to false,
        "Chromium\\NativeMessagingHosts" to false,
        "Microsoft\\Edge\\NativeMessagingHosts" to false,
        "Mozilla\\NativeMessagingHosts" to true,
    )
    registryPaths.values.distinct().forEach { firefox ->
        val target = manifests.resolve(if (firefox) "firefox" else "chromium")
        if (launcher != null) updateManifest(target, launcher, firefox)
        registryPaths.filterValues { it == firefox }.keys.forEach { key ->
            val registryKey = "HKCU\\Software\\$key\\$BROWSER_HOST_NAME"
            if (launcher == null) {
                if (runRegistry("QUERY", registryKey) == 0) {
                    check(runRegistry("DELETE", registryKey, "/f") == 0)
                }
            } else {
                val manifest = target.resolve("$BROWSER_HOST_NAME.json")
                check(runRegistry("ADD", registryKey, "/ve", "/t", "REG_SZ", "/d", manifest.toString(), "/f") == 0)
            }
        }
        if (launcher == null) updateManifest(target, null, firefox)
    }
}

private fun runRegistry(vararg arguments: String): Int =
    ProcessBuilder(listOf(Path.of(System.getenv("SystemRoot"), "System32", "reg.exe").toString()) + arguments)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start().waitFor()

private fun updateManifest(directory: Path, launcher: Path?, firefox: Boolean) {
    val manifest = directory.resolve("$BROWSER_HOST_NAME.json")
    if (launcher == null) {
        Files.deleteIfExists(manifest)
        return
    }
    val definition = buildJsonObject {
        put("name", BROWSER_HOST_NAME)
        put("description", "Send a selected link to FolderSpan")
        put("path", launcher.toString())
        put("type", "stdio")
        val allowed = if (firefox) "allowed_extensions" else "allowed_origins"
        put(allowed, JsonArray(listOf(JsonPrimitive(if (firefox) FIREFOX_EXTENSION_ID else CHROME_EXTENSION_ORIGIN))))
    }
    Files.createDirectories(directory)
    Files.writeString(manifest, definition.toString())
}
