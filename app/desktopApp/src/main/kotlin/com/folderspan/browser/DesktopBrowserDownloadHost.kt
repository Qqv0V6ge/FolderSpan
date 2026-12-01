package com.folderspan.browser

import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory
import com.folderspan.ui.screen.main.parseDownloadShareLink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val MAX_BROWSER_MESSAGE_BYTES = 32 * 1_024

internal fun isDesktopBrowserDownloadHost(args: Array<String>): Boolean =
    args.firstOrNull() == CHROME_EXTENSION_ORIGIN || args.getOrNull(1) == FIREFOX_EXTENSION_ID

internal fun handleDesktopBrowserDownloadHost() {
    val request = runCatching { readBrowserDownloadRequest(DataInputStream(System.`in`)) }.getOrNull()
    val status = when {
        request == null -> "invalidUrl"
        runCatching { deliverBrowserDownloadRequest(request) }.getOrDefault(false) -> "accepted"
        else -> "unavailable"
    }
    val output = DataOutputStream(System.out)
    val response = """{"status":"$status"}""".toByteArray(Charsets.UTF_8)
    output.writeInt(Integer.reverseBytes(response.size))
    output.write(response)
    output.flush()
}

internal fun readBrowserDownloadRequest(input: DataInputStream): BrowserDownloadRequest? {
    val size = Integer.reverseBytes(input.readInt())
    if (size !in 1..MAX_BROWSER_MESSAGE_BYTES) return null
    val bytes = ByteArray(size).also(input::readFully)
    val message = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    val data = Json.parseToJsonElement(message) as? JsonObject ?: return null
    if (data.keys != setOf("id", "url")) return null
    fun field(key: String): String? = (data[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val id = field("id")?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: return null
    val url = field("url")?.takeIf { it.length <= MAX_BROWSER_LINK_LENGTH }?.let(::parseDownloadShareLink) ?: return null
    return BrowserDownloadRequest(id, url)
}

private fun deliverBrowserDownloadRequest(request: BrowserDownloadRequest): Boolean {
    val directory = resolveDesktopApplicationDataDirectory()
    if (DesktopBrowserDownloadInbox.send(directory, request)) return true
    val launcher = packagedBrowserLauncher() ?: return false
    val command = if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
        listOf("/usr/bin/open", "-n", "-a", launcher.parent.parent.parent.toString())
    } else {
        listOf(launcher.toString())
    }
    val launched = ProcessBuilder(command)
        .apply {
            // jpackage uses this variable for its own relaunch of the current process.
            environment().remove("_JPACKAGE_LAUNCHER")
        }
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    launched.outputStream.close()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
    while (System.nanoTime() < deadline) {
        if (DesktopBrowserDownloadInbox.send(directory, request)) return true
        Thread.sleep(100)
    }
    return false
}
