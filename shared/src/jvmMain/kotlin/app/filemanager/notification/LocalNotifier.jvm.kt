package app.filemanager.notification

import app.filemanager.utils.LogKit
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.ActionListener
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive

actual object LocalNotifier {
    private val clickListeners = mutableSetOf<NotificationClickListener>()
    private val pendingClicks = mutableListOf<NotificationPayload>()
    private val payloadById = mutableMapOf<Int, NotificationPayload>()
    private var trayIcon: TrayIcon? = null
    private var listenerAttached = false
    private var lastPayload: NotificationPayload? = null
    private val macHelper = if (isMacOs) MacNotificationHelper(::dispatchClick) else null

    actual fun initialize(askPermissionOnStart: Boolean) {
        macHelper?.ensureStarted()
        ensureTrayIcon()
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ) {
        val payload = payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_DEFAULT)
        payloadById[id] = payload
        lastPayload = payload
        if (isMacOs) {
            val hasActions = payloadData.containsKey(RequestNotificationFactory.META_REQUEST_KIND)
            val sent = macHelper?.sendNotify(id, title, body, payloadData, hasActions) == true
            if (!sent) {
                showMacNotificationFallback(title, body)
            }
            ensureTrayIcon()
            return
        }
        val icon = ensureTrayIcon() ?: return
        runCatching {
            icon.displayMessage(title, body, TrayIcon.MessageType.NONE)
        }
    }

    actual fun remove(id: Int) {
        payloadById.remove(id)
        if (isMacOs) {
            macHelper?.sendRemove(id)
            return
        }
    }

    actual fun addClickListener(listener: NotificationClickListener) {
        clickListeners.add(listener)
        if (pendingClicks.isNotEmpty()) {
            val pending = pendingClicks.toList()
            pendingClicks.clear()
            pending.forEach { payload ->
                runCatching { listener(payload) }
            }
        }
    }

    private fun dispatchClick(payload: NotificationPayload) {
        if (clickListeners.isEmpty()) {
            pendingClicks.add(payload)
            return
        }
        clickListeners.forEach { listener ->
            runCatching { listener(payload) }
        }
    }

    private fun ensureTrayIcon(): TrayIcon? {
        if (!SystemTray.isSupported()) return null
        trayIcon?.let { return it }
        val tray = SystemTray.getSystemTray()
        val existing = tray.trayIcons.firstOrNull() ?: return null
        trayIcon = existing
        attachClickListener(existing)
        return existing
    }

    private fun attachClickListener(icon: TrayIcon) {
        if (listenerAttached) return
        icon.addActionListener(ActionListener {
            val payload = lastPayload ?: return@ActionListener
            dispatchClick(payload)
        })
        listenerAttached = true
    }

    private fun showMacNotificationFallback(title: String, body: String) {
        val safeTitle = escapeAppleScriptString(title)
        val safeBody = escapeAppleScriptString(body)
        val script = "display notification \"$safeBody\" with title \"$safeTitle\""
        runCatching {
            ProcessBuilder("/usr/bin/osascript", "-e", script).start()
        }.onFailure { error ->
            LogKit.w("macOS 通知 helper 发送失败且回退也失败: ${error.message}", error)
        }
    }

    private fun escapeAppleScriptString(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
    }

    private class MacNotificationHelper(
        private val onClick: (NotificationPayload) -> Unit
    ) {
        private val json = Json { ignoreUnknownKeys = true }
        private val lock = Any()
        private var process: Process? = null
        private var writer: BufferedWriter? = null
        private var readerThread: Thread? = null
        private var helperPath: Path? = null

        fun ensureStarted(): Boolean {
            synchronized(lock) {
                if (process?.isAlive == true && writer != null) return true
                cleanupProcess()
                val extracted = extractHelper() ?: return false
                return startProcess(extracted)
            }
        }

        fun sendNotify(
            id: Int,
            title: String,
            body: String,
            payloadData: NotificationPayload,
            hasActions: Boolean
        ): Boolean {
            val message = buildJsonObject {
                put("type", JsonPrimitive("notify"))
                put("id", JsonPrimitive(id))
                put("title", JsonPrimitive(title))
                put("body", JsonPrimitive(body))
                put("hasActions", JsonPrimitive(hasActions))
                put("payload", payloadToJson(payloadData))
            }
            return sendMessage(message)
        }

        fun sendRemove(id: Int) {
            val message = buildJsonObject {
                put("type", JsonPrimitive("remove"))
                put("id", JsonPrimitive(id))
            }
            sendMessage(message)
        }

        private fun sendMessage(message: JsonObject): Boolean {
            if (!ensureStarted()) return false
            val payload = json.encodeToString(JsonObject.serializer(), message)
            if (writeLine(payload)) return true
            synchronized(lock) {
                if (!ensureStarted()) return false
                return writeLine(payload)
            }
        }

        private fun writeLine(line: String): Boolean {
            val currentWriter = writer ?: return false
            return runCatching {
                currentWriter.write(line)
                currentWriter.newLine()
                currentWriter.flush()
                true
            }.getOrElse { error ->
                LogKit.w("macOS 通知 helper 写入失败: ${error.message}", error)
                false
            }
        }

        private fun startProcess(executable: Path): Boolean {
            return runCatching {
                val builder = ProcessBuilder(executable.toAbsolutePath().toString())
                val started = builder.start()
                process = started
                writer = BufferedWriter(OutputStreamWriter(started.outputStream, Charsets.UTF_8))
                startReader(started)
                drainErrors(started)
                true
            }.getOrElse { error ->
                LogKit.w("macOS 通知 helper 启动失败: ${error.message}", error)
                false
            }
        }

        private fun startReader(started: Process) {
            readerThread = thread(name = "MacNotificationHelper-stdout", isDaemon = true) {
                val reader = BufferedReader(InputStreamReader(started.inputStream, Charsets.UTF_8))
                reader.useLines { lines ->
                    lines.forEach { handleLine(it) }
                }
            }
        }

        private fun drainErrors(started: Process) {
            thread(name = "MacNotificationHelper-stderr", isDaemon = true) {
                val reader = BufferedReader(InputStreamReader(started.errorStream, Charsets.UTF_8))
                reader.useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) {
                            LogKit.w("macOS 通知 helper stderr: $line")
                        }
                    }
                }
            }
        }

        private fun handleLine(line: String) {
            val element = runCatching { json.parseToJsonElement(line) }.getOrNull() as? JsonObject
                ?: return
            val type = element["type"]?.jsonPrimitive?.content ?: return
            if (type != "click") return
            val payload = payloadFromJson(element["payload"])
            val actionId = element["actionId"]?.jsonPrimitive?.content
                ?: NotificationActionKeys.ACTION_DEFAULT
            onClick(payload + (NotificationActionKeys.ACTION_ID to actionId))
        }

        private fun payloadToJson(payload: NotificationPayload): JsonObject {
            return buildJsonObject {
                payload.forEach { (key, value) ->
                    put(key, JsonPrimitive(value))
                }
            }
        }

        private fun payloadFromJson(element: JsonElement?): NotificationPayload {
            val obj = element as? JsonObject ?: return emptyMap()
            return obj.mapValues { (_, value) ->
                runCatching { value.jsonPrimitive.content }.getOrElse { value.toString() }
            }
        }

        private fun extractHelper(): Path? {
            val loader = LocalNotifier::class.java.classLoader
            val binaryStream = loader?.getResourceAsStream(MAC_HELPER_RESOURCE)
            if (binaryStream == null) {
                LogKit.w("未找到 macOS 通知 helper 资源: $MAC_HELPER_RESOURCE")
                return null
            }
            val plistStream = loader.getResourceAsStream(MAC_HELPER_PLIST_RESOURCE)
            if (plistStream == null) {
                LogKit.w("未找到 macOS 通知 helper 配置: $MAC_HELPER_PLIST_RESOURCE")
                return null
            }
            val appSupportDir = Paths.get(
                System.getProperty("user.home"),
                "Library",
                "Application Support",
                "FileManager"
            )
            val appDir = appSupportDir.resolve(MAC_HELPER_APP_NAME)
            val contentsDir = appDir.resolve("Contents")
            val macosDir = contentsDir.resolve("MacOS")
            Files.createDirectories(macosDir)
            val binaryTarget = macosDir.resolve(MAC_HELPER_NAME)
            val plistTarget = contentsDir.resolve("Info.plist")
            if (Files.exists(binaryTarget) && Files.exists(plistTarget)) {
                helperPath = binaryTarget
                removeQuarantine(appDir)
                return binaryTarget
            }
            binaryStream.use { binary ->
                plistStream.use { plist ->
                    Files.copy(binary, binaryTarget, StandardCopyOption.REPLACE_EXISTING)
                    Files.copy(plist, plistTarget, StandardCopyOption.REPLACE_EXISTING)
                    binaryTarget.toFile().setExecutable(true, false)
                    removeQuarantine(appDir)
                    helperPath = binaryTarget
                    return binaryTarget
                }
            }
        }

        private fun removeQuarantine(appDir: Path) {
            runCatching {
                ProcessBuilder(
                    "/usr/bin/xattr",
                    "-dr",
                    "com.apple.quarantine",
                    appDir.toAbsolutePath().toString()
                ).start().waitFor()
            }.onFailure { error ->
                LogKit.w("macOS 通知 helper 清理 quarantine 失败: ${error.message}", error)
            }
        }

        private fun cleanupProcess() {
            runCatching { writer?.close() }
            writer = null
            process?.destroy()
            process = null
        }
    }
}

private val isMacOs: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("mac") || osName.contains("darwin")
}

private const val MAC_HELPER_RESOURCE = "macos/notification-helper"
private const val MAC_HELPER_PLIST_RESOURCE = "macos/notification-helper-Info.plist"
private const val MAC_HELPER_NAME = "notification-helper"
private const val MAC_HELPER_APP_NAME = "FileManagerNotificationHelper.app"
