package com.folderspan.notification

import java.awt.Desktop
import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

fun initializeDesktopNotificationBackend(notificationIconPath: String?) {
    LocalNotifier.installPlatformBackend(
        DesktopLocalNotificationBackend(notificationIconPath)
    )
}

internal class DesktopLocalNotificationBackend(
    notificationIconPath: String?,
) : LocalNotificationBackend {
    private data class ActiveNotification(
        val trayIcon: TrayIcon,
        val cleanupTask: ScheduledFuture<*>,
    )

    private val activeNotifications = ConcurrentHashMap<Int, ActiveNotification>()
    private val cleanupExecutor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "folderspan-notification-cleanup").apply { isDaemon = true }
    }
    private val notificationImage = loadNotificationImage(notificationIconPath)

    override fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload,
        onClick: (NotificationPayload) -> Unit,
    ): Boolean {
        if (!isSupported()) return false
        remove(id)
        val tray = runCatching { SystemTray.getSystemTray() }.getOrNull() ?: return false
        val trayIcon = TrayIcon(notificationImage).apply {
            isImageAutoSize = true
            toolTip = title
        }
        trayIcon.addActionListener {
            if (!removeIfActive(id, trayIcon)) return@addActionListener
            bringAppToFront()
            onClick(payloadData)
        }
        return runCatching {
            tray.add(trayIcon)
            val cleanupTask = cleanupExecutor.schedule(
                { removeIfActive(id, trayIcon) },
                DISPLAY_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
            )
            activeNotifications[id] = ActiveNotification(trayIcon, cleanupTask)
            trayIcon.displayMessage(title, body, TrayIcon.MessageType.NONE)
            true
        }.getOrElse {
            removeIfActive(id, trayIcon)
            runCatching { tray.remove(trayIcon) }
            false
        }
    }

    override fun remove(id: Int) {
        val active = activeNotifications.remove(id) ?: return
        removeFromTray(active)
    }

    private fun removeIfActive(id: Int, trayIcon: TrayIcon): Boolean {
        val active = activeNotifications[id] ?: return false
        if (active.trayIcon !== trayIcon || !activeNotifications.remove(id, active)) return false
        removeFromTray(active)
        return true
    }

    private fun removeFromTray(active: ActiveNotification) {
        active.cleanupTask.cancel(false)
        runCatching { SystemTray.getSystemTray().remove(active.trayIcon) }
    }

    private fun isSupported(): Boolean = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    private fun bringAppToFront() {
        Window.getWindows()
            .filter { window -> window.isDisplayable }
            .forEach { window ->
                window.isVisible = true
                window.toFront()
                window.requestFocus()
            }
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().requestForeground(true)
            }
        }
    }

    private fun loadNotificationImage(path: String?): Image {
        return path
            ?.let(::File)
            ?.takeIf { file -> file.isFile }
            ?.let { file -> runCatching { ImageIO.read(file) }.getOrNull() }
            ?: BufferedImage(FALLBACK_ICON_SIZE, FALLBACK_ICON_SIZE, BufferedImage.TYPE_INT_ARGB)
    }
}

private const val DISPLAY_TIMEOUT_SECONDS = 15L
private const val FALLBACK_ICON_SIZE = 32
