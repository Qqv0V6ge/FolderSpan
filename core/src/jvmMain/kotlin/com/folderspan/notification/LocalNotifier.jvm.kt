package com.folderspan.notification

import strings.AppStrings

import com.folderspan.isMacAppBundle
import com.folderspan.isMacOs
import com.folderspan.utils.LogKit
import io.github.kdroidfilter.knotify.builder.AppConfig
import io.github.kdroidfilter.knotify.builder.ExperimentalNotificationsApi
import io.github.kdroidfilter.knotify.builder.NotificationInitializer
import io.github.kdroidfilter.knotify.builder.notification
import io.github.kdroidfilter.knotify.builder.Notification as KNotification
import java.awt.Desktop
import java.util.concurrent.ConcurrentHashMap

actual object LocalNotifier {
    private val clickListeners = mutableSetOf<NotificationClickListener>()
    private val pendingClicks = mutableListOf<NotificationPayload>()
    private val payloadById = ConcurrentHashMap<Int, NotificationPayload>()
    private var knotifyUnavailableLogged = false
    private val allowKNotifyThisProcess = !(isMacOs && !isMacAppBundle)
    private val knotifyNotifier = if (allowKNotifyThisProcess) {
        KNotifyNotifier(::dispatchClick) { item ->  payloadById.remove(item) }
    } else null

    actual fun initialize(askPermissionOnStart: Boolean) {
        knotifyNotifier?.initialize()
        if (!allowKNotifyThisProcess) {
            logKNotifyUnavailableOnce()
        }
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ): Boolean {
        val payload = payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_DEFAULT)
        payloadById[id] = payload
        if (!allowKNotifyThisProcess) {
            logKNotifyUnavailableOnce()
            return false
        }
        if (knotifyNotifier != null) {
            val hasActions = payloadData.containsKey(RequestNotificationFactory.META_REQUEST_KIND)
            val requestKind = payloadData[RequestNotificationFactory.META_REQUEST_KIND]?.trim()?.let { kindValue ->
                runCatching { RequestNotificationKind.valueOf(kindValue) }.getOrNull()
            }
            knotifyNotifier.notify(
                id = id,
                title = title,
                body = body,
                payloadData = payloadData,
                hasActions = hasActions,
                requestKind = requestKind
            )
        }
        return knotifyNotifier != null
    }

    actual fun remove(id: Int) {
        payloadById.remove(id)
        if (!allowKNotifyThisProcess) {
            return
        }
        knotifyNotifier?.remove(id)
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

    private fun logKNotifyUnavailableOnce() {
        if (knotifyUnavailableLogged) return
        knotifyUnavailableLogged = true
        LogKit.w(AppStrings.ui_knotify_cannot_used_current_process_requires_app_package_macos)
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
            val requestForeground = appClass.getMethod("requestForeground", Boolean::class.javaPrimitiveType)
            requestForeground.invoke(app, true)
        }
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
            requestKind: RequestNotificationKind?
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
                    LogKit.w(AppStrings.ui_system_notification_failed_send_title_arg0.format(arg0 = (title).toString()))
                }
            ) {
                if (hasActions) {
                    if (requestKind == RequestNotificationKind.DeviceShare) {
                        button(title = AppStrings.android_action_save) {
                            notifications.remove(id)
                            onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_SAVE))
                            onPayloadConsumed(id)
                        }
                        button(title = AppStrings.android_action_view) {
                            notifications.remove(id)
                            onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_VIEW))
                            onPayloadConsumed(id)
                        }
                        button(title = AppStrings.android_action_reject) {
                            notifications.remove(id)
                            onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_REJECT))
                            onPayloadConsumed(id)
                        }
                    } else {
                        button(title = AppStrings.android_action_approve) {
                            notifications.remove(id)
                            onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_APPROVE))
                            onPayloadConsumed(id)
                        }
                        button(title = AppStrings.android_action_reject) {
                            notifications.remove(id)
                            onClick(payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_REJECT))
                            onPayloadConsumed(id)
                        }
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
            NotificationInitializer.configure(AppConfig(appName = "FolderSpan"))
            configured = true
        }
    }
}
