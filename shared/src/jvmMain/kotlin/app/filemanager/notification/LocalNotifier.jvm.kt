package app.filemanager.notification

import app.filemanager.utils.LogKit
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.ActionListener
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.NotConnected
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

actual object LocalNotifier {
    private val clickListeners = mutableSetOf<NotificationClickListener>()
    private val pendingClicks = mutableListOf<NotificationPayload>()
    private val payloadById = ConcurrentHashMap<Int, NotificationPayload>()
    private var trayIcon: TrayIcon? = null
    private var listenerAttached = false
    private var lastPayload: NotificationPayload? = null
    private val macHelper = if (isMacOs) MacNotificationHelper(::dispatchClick) else null
    private val linuxHelper = if (isLinux) LinuxNotificationHelper(::dispatchClick) else null

    actual fun initialize(askPermissionOnStart: Boolean) {
        macHelper?.ensureStarted()
        linuxHelper?.initialize()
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
        if (isLinux) {
            val sent = linuxHelper?.notify(id, title, body, payloadData, payload) == true
            if (sent) {
                return
            }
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
        if (isLinux) {
            linuxHelper?.remove(id)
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

    private class LinuxNotificationHelper(
        private val onClick: (NotificationPayload) -> Unit
    ) {
        private val lock = Any()
        private val missingCommands = mutableSetOf<String>()
        private val systemIdByDbusId = ConcurrentHashMap<Int, Int>()
        private val dbusIdBySystemId = ConcurrentHashMap<Int, UInt32>()
        private var connection: DBusConnection? = null
        private var notifications: FreedesktopNotifications? = null
        private var handlersRegistered = false
        private var registeredOwner: String? = null
        private var dbusDisabledUntilMs = 0L
        private var lastDbusWarningMs = 0L

        fun initialize(): Boolean {
            return ensureConnection() != null
        }

        fun notify(
            systemId: Int,
            title: String,
            body: String,
            payloadData: NotificationPayload,
            payload: NotificationPayload
        ): Boolean {
            val hasActions = payloadData.containsKey(RequestNotificationFactory.META_REQUEST_KIND)
            val sent = notifyDbus(systemId, title, body, payload, hasActions)
            if (sent) return true
            return notifySend(title, body)
                || gdbusNotify(title, body)
                || dbusSendNotify(title, body)
        }

        fun remove(systemId: Int) {
            val dbusId = dbusIdBySystemId.remove(systemId)?.toInt()
            if (dbusId != null) {
                systemIdByDbusId.remove(dbusId)
                runCatching {
                    ensureConnection()?.CloseNotification(UInt32(dbusId.toLong()))
                }.onFailure { error ->
                    LogKit.w("Linux 通知关闭失败: ${error.message}", error)
                }
            }
        }

        private fun notifyDbus(
            systemId: Int,
            title: String,
            body: String,
            payload: NotificationPayload,
            hasActions: Boolean
        ): Boolean {
            if (!isDbusAvailable()) return false
            val notificationsProxy = ensureConnection() ?: return false
            val actions = buildActions(hasActions)
            val hints = emptyMap<String, Variant<*>>()
            val replacesId = dbusIdBySystemId[systemId] ?: UInt32(0)
            val result = runCatching {
                notificationsProxy.Notify(
                    LINUX_APP_NAME,
                    replacesId,
                    "",
                    title,
                    body,
                    actions,
                    hints,
                    LINUX_DEFAULT_EXPIRE_TIMEOUT
                )
            }
            val value = result.getOrNull()
            val resolved = if (value == null && result.exceptionOrNull() is NotConnected) {
                disableDbusTemporarily("Disconnected", result.exceptionOrNull())
                resetConnection()
                val retryProxy = ensureConnection() ?: return false
                val retryResult = runCatching {
                    retryProxy.Notify(
                        LINUX_APP_NAME,
                        replacesId,
                        "",
                        title,
                        body,
                        actions,
                        hints,
                        LINUX_DEFAULT_EXPIRE_TIMEOUT
                    )
                }
                val retryValue = retryResult.getOrNull()
                if (retryValue == null) {
                    val retryError = retryResult.exceptionOrNull()
                    disableDbusTemporarily("Disconnected", retryError)
                    resetConnection()
                    return false
                }
                retryValue
            } else {
                if (value == null) {
                    val error = result.exceptionOrNull()
                    LogKit.w("Linux 通知 DBus 发送失败: ${error?.message}", error)
                    resetConnection()
                    return false
                }
                value
            }
            val resultValue = resolved
            val dbusId = resultValue.toInt()
            if (dbusId <= 0) return false
            payloadById[systemId] = payload
            val previous = dbusIdBySystemId.put(systemId, resultValue)
            if (previous != null) {
                systemIdByDbusId.remove(previous.toInt())
            }
            systemIdByDbusId[dbusId] = systemId
            return true
        }

        private fun buildActions(hasActions: Boolean): Array<String> {
            return if (hasActions) {
                arrayOf(
                    NotificationActionKeys.ACTION_DEFAULT,
                    LINUX_ACTION_OPEN_LABEL,
                    NotificationActionKeys.ACTION_APPROVE,
                    LINUX_ACTION_APPROVE_LABEL,
                    NotificationActionKeys.ACTION_REJECT,
                    LINUX_ACTION_REJECT_LABEL
                )
            } else {
                arrayOf(
                    NotificationActionKeys.ACTION_DEFAULT,
                    LINUX_ACTION_OPEN_LABEL
                )
            }
        }

        private fun notifySend(title: String, body: String): Boolean {
            return runCommand(
                listOf(
                    "notify-send",
                    "-a",
                    LINUX_APP_NAME,
                    title,
                    body
                )
            )
        }

        private fun gdbusNotify(title: String, body: String): Boolean {
            return runCommand(
                listOf(
                    "gdbus",
                    "call",
                    "--session",
                    "--dest",
                    LINUX_DBUS_SERVICE,
                    "--object-path",
                    LINUX_DBUS_OBJECT_PATH,
                    "--method",
                    "org.freedesktop.Notifications.Notify",
                    LINUX_APP_NAME,
                    "0",
                    "",
                    title,
                    body,
                    "[]",
                    "{}",
                    "-1"
                )
            )
        }

        private fun dbusSendNotify(title: String, body: String): Boolean {
            return runCommand(
                listOf(
                    "dbus-send",
                    "--session",
                    "--dest=$LINUX_DBUS_SERVICE",
                    "--type=method_call",
                    LINUX_DBUS_OBJECT_PATH,
                    "org.freedesktop.Notifications.Notify",
                    "string:$LINUX_APP_NAME",
                    "uint32:0",
                    "string:",
                    "string:$title",
                    "string:$body",
                    "array:string:",
                    "dict:string:variant:",
                    "int32:-1"
                )
            )
        }

        private fun runCommand(args: List<String>): Boolean {
            val command = args.firstOrNull() ?: return false
            if (command in missingCommands) return false
            return runCatching {
                val process = ProcessBuilder(args).redirectErrorStream(true).start()
                val finished = process.waitFor(1, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroy()
                    return false
                }
                process.exitValue() == 0
            }.getOrElse { error ->
                if (error is IOException) {
                    missingCommands.add(command)
                } else {
                    LogKit.w("Linux 通知命令执行失败: ${error.message}", error)
                }
                false
            }
        }

        private fun ensureConnection(): FreedesktopNotifications? {
            synchronized(lock) {
                if (!isDbusAvailable()) return null
                if (connection != null && connection?.isConnected() != true) {
                    resetConnection()
                }
                if (notifications != null && connection != null) {
                    val owner = resolveNotificationOwner(connection!!)
                    registerHandlers(connection!!, owner)
                    return notifications
                }
                val conn = runCatching {
                    DBusConnectionBuilder.forSessionBus()
                        .withShared(false)
                        .build()
                }.getOrElse { error ->
                    if (error is DBusException) {
                        LogKit.w("Linux DBus 连接失败: ${error.message}", error)
                    } else {
                        LogKit.w("Linux DBus 初始化异常: ${error.message}", error)
                    }
                    disableDbusTemporarily("connect-failed", error)
                    return null
                }
                if (!conn.isConnected()) {
                    disableDbusTemporarily("not-connected", null)
                    runCatching { conn.disconnect() }
                    return null
                }
                val proxy = runCatching {
                    conn.getRemoteObject(
                        LINUX_DBUS_SERVICE,
                        LINUX_DBUS_OBJECT_PATH,
                        FreedesktopNotifications::class.java
                    )
                }.getOrElse { error ->
                    LogKit.w("Linux DBus 通知接口获取失败: ${error.message}", error)
                    runCatching { conn.disconnect() }
                    return null
                }
                connection = conn
                notifications = proxy
                val owner = resolveNotificationOwner(conn)
                registerHandlers(conn, owner)
                return proxy
            }
        }

        private fun registerHandlers(conn: DBusConnection, owner: String?) {
            if (owner.isNullOrBlank()) {
                LogKit.w("Linux DBus 通知回调注册跳过: 未获取到通知服务唯一名称")
                return
            }
            if (handlersRegistered && registeredOwner == owner) return
            runCatching {
                conn.addSigHandler(
                    FreedesktopNotifications.ActionInvoked::class.java,
                    owner,
                    object : DBusSigHandler<FreedesktopNotifications.ActionInvoked> {
                        override fun handle(signal: FreedesktopNotifications.ActionInvoked) {
                            handleAction(signal.id.toInt(), signal.actionKey)
                        }
                    }
                )
                conn.addSigHandler(
                    FreedesktopNotifications.NotificationClosed::class.java,
                    owner,
                    object : DBusSigHandler<FreedesktopNotifications.NotificationClosed> {
                        override fun handle(signal: FreedesktopNotifications.NotificationClosed) {
                            clearMappings(signal.id.toInt())
                        }
                    }
                )
                handlersRegistered = true
                registeredOwner = owner
            }.onFailure { error ->
                LogKit.w("Linux DBus 通知回调注册失败: ${error.message}", error)
            }
        }

        private fun handleAction(dbusId: Int, actionKey: String) {
            val systemId = systemIdByDbusId[dbusId] ?: return
            val payload = payloadById[systemId] ?: return
            val actionId = when (actionKey) {
                NotificationActionKeys.ACTION_APPROVE -> NotificationActionKeys.ACTION_APPROVE
                NotificationActionKeys.ACTION_REJECT -> NotificationActionKeys.ACTION_REJECT
                NotificationActionKeys.ACTION_DEFAULT -> NotificationActionKeys.ACTION_DEFAULT
                else -> NotificationActionKeys.ACTION_DEFAULT
            }
            onClick(payload + (NotificationActionKeys.ACTION_ID to actionId))
            clearMappings(dbusId)
        }

        private fun clearMappings(dbusId: Int) {
            val systemId = systemIdByDbusId.remove(dbusId) ?: return
            dbusIdBySystemId.remove(systemId)
            payloadById.remove(systemId)
        }

        private fun resetConnection() {
            synchronized(lock) {
                runCatching { connection?.disconnect() }
                connection = null
                notifications = null
                handlersRegistered = false
                registeredOwner = null
            }
        }

        private fun isDbusAvailable(): Boolean {
            return System.currentTimeMillis() >= dbusDisabledUntilMs
        }

        private fun disableDbusTemporarily(reason: String, error: Throwable?) {
            val now = System.currentTimeMillis()
            dbusDisabledUntilMs = now + LINUX_DBUS_RETRY_COOLDOWN_MS
            if (now - lastDbusWarningMs >= LINUX_DBUS_WARN_INTERVAL_MS) {
                val message = "Linux DBus 暂时不可用($reason)，将在 ${LINUX_DBUS_RETRY_COOLDOWN_MS / 1000}s 后重试"
                LogKit.w(message, error)
                lastDbusWarningMs = now
            }
        }

        private fun resolveNotificationOwner(conn: DBusConnection): String? {
            return runCatching {
                conn.getRemoteObject(
                    LINUX_DBUS_BUS_SERVICE,
                    LINUX_DBUS_BUS_PATH,
                    DBus::class.java
                ).GetNameOwner(LINUX_DBUS_SERVICE)
            }.getOrElse { error ->
                LogKit.w("Linux DBus 获取通知服务唯一名称失败: ${error.message}", error)
                null
            }
        }
    }
}

private val isMacOs: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("mac") || osName.contains("darwin")
}
private val isLinux: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("linux")
}

private const val MAC_HELPER_RESOURCE = "macos/notification-helper"
private const val MAC_HELPER_PLIST_RESOURCE = "macos/notification-helper-Info.plist"
private const val MAC_HELPER_NAME = "notification-helper"
private const val MAC_HELPER_APP_NAME = "FileManagerNotificationHelper.app"
private const val LINUX_APP_NAME = "FileManager"
private const val LINUX_DBUS_BUS_SERVICE = "org.freedesktop.DBus"
private const val LINUX_DBUS_BUS_PATH = "/org/freedesktop/DBus"
private const val LINUX_DBUS_SERVICE = "org.freedesktop.Notifications"
private const val LINUX_DBUS_OBJECT_PATH = "/org/freedesktop/Notifications"
private const val LINUX_DEFAULT_EXPIRE_TIMEOUT = -1
private const val LINUX_ACTION_OPEN_LABEL = "打开"
private const val LINUX_ACTION_APPROVE_LABEL = "同意"
private const val LINUX_ACTION_REJECT_LABEL = "拒绝"
private const val LINUX_DBUS_RETRY_COOLDOWN_MS = 30_000L
private const val LINUX_DBUS_WARN_INTERVAL_MS = 10_000L

@DBusInterfaceName(LINUX_DBUS_SERVICE)
private interface FreedesktopNotifications : DBusInterface {
    fun Notify(
        appName: String,
        replacesId: UInt32,
        appIcon: String,
        summary: String,
        body: String,
        actions: Array<String>,
        hints: Map<String, Variant<*>>,
        expireTimeout: Int
    ): UInt32

    fun CloseNotification(id: UInt32)

    class ActionInvoked(
        path: String,
        val id: UInt32,
        val actionKey: String
    ) : DBusSignal(path, id, actionKey)

    class NotificationClosed(
        path: String,
        val id: UInt32,
        val reason: UInt32
    ) : DBusSignal(path, id, reason)
}
