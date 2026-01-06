package app.filemanager.notification

import app.filemanager.utils.LogKit
import io.github.kdroidfilter.knotify.builder.AppConfig
import io.github.kdroidfilter.knotify.builder.ExperimentalNotificationsApi
import io.github.kdroidfilter.knotify.builder.NotificationInitializer
import io.github.kdroidfilter.knotify.builder.notification
import io.github.kdroidfilter.knotify.builder.Notification as KNotification
import java.awt.Desktop
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.ActionListener
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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
    private var knotifyUnavailableLogged = false
    private val allowKNotifyThisProcess = !(isMacOs && !isMacAppBundle)
    private val knotifyNotifier = if (allowKNotifyThisProcess && useKNotify) {
        KNotifyNotifier(::dispatchClick) { payloadById.remove(it) }
    } else null
    private val linuxHelper = if (isLinux) LinuxNotificationHelper(::dispatchClick) else null

    actual fun initialize(askPermissionOnStart: Boolean) {
        knotifyNotifier?.initialize()
        linuxHelper?.initialize()
        if (!allowKNotifyThisProcess) {
            logKNotifyUnavailableOnce()
        }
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
        if (!allowKNotifyThisProcess) {
            logKNotifyUnavailableOnce()
            fallbackToTray(title, body)
            return
        }
        if (useKNotify && knotifyNotifier != null) {
            val hasActions = payloadData.containsKey(RequestNotificationFactory.META_REQUEST_KIND)
            knotifyNotifier.notify(
                id = id,
                title = title,
                body = body,
                payloadData = payloadData,
                hasActions = hasActions,
                onFailed = {
                    if (isLinux) {
                        val sent = linuxHelper?.notify(id, title, body, payloadData, payload) == true
                        if (sent) return@notify
                    }
                    fallbackToTray(title, body)
                }
            )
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
        if (!allowKNotifyThisProcess) {
            return
        }
        if (useKNotify && knotifyNotifier != null) {
            knotifyNotifier.remove(id)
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
        bringAppToFront()
        if (clickListeners.isEmpty()) {
            pendingClicks.add(payload)
            return
        }
        clickListeners.forEach { listener ->
            runCatching { listener(payload) }
        }
    }

    private fun fallbackToTray(title: String, body: String) {
        val icon = ensureTrayIcon() ?: return
        runCatching {
            icon.displayMessage(title, body, TrayIcon.MessageType.NONE)
        }
    }

    private fun logKNotifyUnavailableOnce() {
        if (knotifyUnavailableLogged) return
        knotifyUnavailableLogged = true
        LogKit.w("当前进程无法使用 KNotify（macOS 需 .app 包），已回退到托盘/系统辅助通知。")
    }

    private fun bringAppToFront() {
        // Try the standard Desktop API first
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().requestForeground(true)
                return
            }
        }
        // Fallback to com.apple.eawt.Application when available
        runCatching {
            val appClass = Class.forName("com.apple.eawt.Application")
            val getApp = appClass.getMethod("getApplication")
            val app = getApp.invoke(null)
            val requestForeground = appClass.getMethod("requestForeground", java.lang.Boolean.TYPE)
            requestForeground.invoke(app, true)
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

    private class KNotifyNotifier(
        private val onClick: (NotificationPayload) -> Unit,
        private val onPayloadConsumed: (Int) -> Unit
    ) {
        private val notifications = ConcurrentHashMap<Int, KNotification>()
        private var configured = false

        fun initialize() {
            ensureConfigured()
        }

        @OptIn(ExperimentalNotificationsApi::class)
        fun notify(
            id: Int,
            title: String,
            body: String,
            payloadData: NotificationPayload,
            hasActions: Boolean,
            onFailed: () -> Unit
        ) {
            ensureConfigured()
            val defaultPayload = payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_DEFAULT)
            val notification = notification(
                title = title,
                message = body,
                onActivated = {
                    notifications.remove(id)
                    onClick(defaultPayload)
                    onPayloadConsumed(id)
                },
                onDismissed = { _ ->
                    notifications.remove(id)
                    onPayloadConsumed(id)
                },
                onFailed = {
                    notifications.remove(id)
                    onPayloadConsumed(id)
                    LogKit.w("系统通知发送失败: title=$title")
                    onFailed()
                }
            ) {
                if (hasActions) {
                    button(title = MAC_ACTION_APPROVE_LABEL) {
                        notifications.remove(id)
                        onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_APPROVE))
                        onPayloadConsumed(id)
                    }
                    button(title = MAC_ACTION_REJECT_LABEL) {
                        notifications.remove(id)
                        onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_REJECT))
                        onPayloadConsumed(id)
                    }
                }
            }
            notifications.remove(id)?.hide()
            notifications[id] = notification
            notification.send()
        }

        fun remove(id: Int) {
            notifications.remove(id)?.hide()
            onPayloadConsumed(id)
        }

        private fun ensureConfigured() {
            if (configured) return
            NotificationInitializer.configure(AppConfig(appName = MAC_APP_NAME))
            configured = true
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
private val isMacAppBundle: Boolean = run {
    val marker = ".app/Contents"
    val javaHome = System.getProperty("java.home").orEmpty()
    val classPath = System.getProperty("java.class.path").orEmpty()
    val userDir = System.getProperty("user.dir").orEmpty()
    listOf(javaHome, classPath, userDir).any { it.contains(marker) }
}
private val isWindows: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("win")
}
private val isLinux: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("linux")
}
private const val useKNotify: Boolean = true

private const val MAC_APP_NAME = "FileManager"
private const val MAC_ACTION_APPROVE_LABEL = "同意"
private const val MAC_ACTION_REJECT_LABEL = "拒绝"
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
