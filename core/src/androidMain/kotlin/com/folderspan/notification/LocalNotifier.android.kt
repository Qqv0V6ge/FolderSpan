package com.folderspan.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.folderspan.androidContext
import androidx.core.net.toUri
import strings.AppStrings
import kotlin.time.Clock

actual object LocalNotifier {
    private val clickListeners = mutableSetOf<NotificationClickListener>()
    private val pendingClicks = mutableListOf<NotificationPayload>()
    private val actionAuthorizer = NotificationActionAuthorizer(
        nowMs = { Clock.System.now().toEpochMilliseconds() },
    )

    actual fun initialize(askPermissionOnStart: Boolean) {
        ensureChannel()
    }

    actual fun notify(
        id: Int,
        title: String,
        body: String,
        payloadData: NotificationPayload
    ): Boolean {
        ensureChannel()
        val context = androidContext()
        val manager = notificationManager(context)
        actionAuthorizer.removeNotification(id)
        val contentPayload = payloadData + (NotificationActionKeys.ACTION_ID to NotificationActionKeys.ACTION_DEFAULT)
        val contentIntent = buildPendingIntent(
            context = context,
            id = id,
            payloadData = contentPayload,
            actionId = NotificationActionKeys.ACTION_DEFAULT,
            requestCodeOffset = 0
        )
        val iconRes = context.applicationInfo.icon.takeIf { item ->  item != 0 }
            ?: android.R.drawable.ic_dialog_info
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(contentIntent)
            .setOnlyAlertOnce(true)

        if (RequestNotificationFactory.isPermissionReminderMetadata(payloadData)) {
            val openIntent = buildPendingIntent(
                context = context,
                id = id,
                payloadData = payloadData,
                actionId = NotificationActionKeys.ACTION_OPEN,
                requestCodeOffset = 1
            )
            val deleteIntent = buildPendingIntent(
                context = context,
                id = id,
                payloadData = payloadData,
                actionId = NotificationActionKeys.ACTION_DELETE,
                requestCodeOffset = 2
            )
            builder.addAction(android.R.drawable.ic_menu_view, AppStrings.android_action_open, openIntent)
            builder.addAction(android.R.drawable.ic_menu_delete, AppStrings.android_action_delete, deleteIntent)
        } else if (payloadData.containsKey(RequestNotificationFactory.META_REQUEST_KIND)) {
            val kind = payloadData[RequestNotificationFactory.META_REQUEST_KIND]?.trim()?.let { kindValue ->
                runCatching { RequestNotificationKind.valueOf(kindValue) }.getOrNull()
            }
            if (kind == RequestNotificationKind.DeviceShare) {
                val saveIntent = buildPendingIntent(
                    context = context,
                    id = id,
                    payloadData = payloadData,
                    actionId = NotificationActionKeys.ACTION_SAVE,
                    requestCodeOffset = 1
                )
                val viewIntent = buildPendingIntent(
                    context = context,
                    id = id,
                    payloadData = payloadData,
                    actionId = NotificationActionKeys.ACTION_VIEW,
                    requestCodeOffset = 2
                )
                val rejectIntent = buildPendingIntent(
                    context = context,
                    id = id,
                    payloadData = payloadData,
                    actionId = NotificationActionKeys.ACTION_REJECT,
                    requestCodeOffset = 3
                )
                builder.addAction(android.R.drawable.ic_menu_save, AppStrings.android_action_save, saveIntent)
                builder.addAction(android.R.drawable.ic_menu_view, AppStrings.android_action_view, viewIntent)
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    AppStrings.android_action_reject,
                    rejectIntent,
                )
            } else {
                val approveIntent = buildPendingIntent(
                    context = context,
                    id = id,
                    payloadData = payloadData,
                    actionId = NotificationActionKeys.ACTION_APPROVE,
                    requestCodeOffset = 1
                )
                val rejectIntent = buildPendingIntent(
                    context = context,
                    id = id,
                    payloadData = payloadData,
                    actionId = NotificationActionKeys.ACTION_REJECT,
                    requestCodeOffset = 2
                )
                builder.addAction(android.R.drawable.ic_menu_add, AppStrings.android_action_approve, approveIntent)
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    AppStrings.android_action_reject,
                    rejectIntent,
                )
            }
        }

        manager.notify(id, builder.build())
        return true
    }

    actual fun remove(id: Int) {
        actionAuthorizer.removeNotification(id)
        val manager = notificationManager(androidContext())
        manager.cancel(id)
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

    fun handleIntent(intent: Intent?): Boolean {
        if (intent?.action != ACTION_NOTIFICATION_CLICK) return false
        val payloadBundle = intent.getBundleExtra(EXTRA_PAYLOAD) ?: return false
        val payload = payloadBundle.keySet().associateWith { key ->
            payloadBundle.getString(key).orEmpty()
        }
        val actionId = intent.getStringExtra(EXTRA_ACTION_ID)
            ?: NotificationActionKeys.ACTION_DEFAULT
        val actionRequestId = intent.getStringExtra(EXTRA_ACTION_REQUEST_ID) ?: return false
        val actionToken = intent.getStringExtra(EXTRA_ACTION_TOKEN) ?: return false
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        if (
            notificationId == -1 ||
            !consumeActionToken(
                requestId = actionRequestId,
                token = actionToken,
                notificationId = notificationId,
                actionId = actionId,
                payload = payload,
            )
        ) {
            return false
        }
        val enrichedPayload = payload + (NotificationActionKeys.ACTION_ID to actionId)
        dispatchClick(enrichedPayload)
        remove(notificationId)
        return true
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

    private fun buildPendingIntent(
        context: Context,
        id: Int,
        payloadData: NotificationPayload,
        actionId: String,
        requestCodeOffset: Int
    ): PendingIntent {
        val actionCredential = actionAuthorizer.issue(
            notificationId = id,
            actionId = actionId,
            payload = payloadData,
            lifetimeMs = ACTION_TOKEN_LIFETIME_MS,
        )
        val intent = Intent(context, NotificationActionReceiver::class.java)
        intent.action = ACTION_NOTIFICATION_CLICK
        intent.putExtra(EXTRA_ACTION_ID, actionId)
        intent.putExtra(EXTRA_ACTION_REQUEST_ID, actionCredential.requestId)
        intent.putExtra(EXTRA_ACTION_TOKEN, actionCredential.token)
        intent.putExtra(EXTRA_NOTIFICATION_ID, id)
        intent.putExtra(EXTRA_PAYLOAD, Bundle().apply {
            payloadData.forEach { (key, value) ->
                putString(key, value)
            }
        })
        intent.data = "com.folderspan://notification/$id/$actionId/${actionCredential.requestId}".toUri()
        val requestCode = id + requestCodeOffset
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun consumeActionToken(
        requestId: String,
        token: String,
        notificationId: Int,
        actionId: String,
        payload: NotificationPayload,
    ): Boolean = actionAuthorizer.consume(
        requestId = requestId,
        token = token,
        notificationId = notificationId,
        actionId = actionId,
        payload = payload,
    )

    private fun notificationManager(context: Context): NotificationManager {
        return context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    private fun ensureChannel() {
        val context = androidContext()
        val manager = notificationManager(context)
        val channel = NotificationChannel(
            CHANNEL_ID,
            AppStrings.android_request_notification_channel,
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = AppStrings.android_request_notification_channel_description
        }
        manager.createNotificationChannel(channel)
    }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!LocalNotifier.handleIntent(intent)) return
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent().apply {
                setClassName(context.packageName, MAIN_ACTIVITY_CLASS)
            }
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
        )
        context.startActivity(launchIntent)
    }
}

private const val CHANNEL_ID = "request_notifications"
private const val ACTION_NOTIFICATION_CLICK = "com.folderspan.notification.CLICK"
private const val EXTRA_PAYLOAD = "com.folderspan.notification.payload"
private const val EXTRA_ACTION_ID = "com.folderspan.notification.action_id"
private const val EXTRA_ACTION_REQUEST_ID = "com.folderspan.notification.action_request_id"
private const val EXTRA_ACTION_TOKEN = "com.folderspan.notification.action_token"
private const val EXTRA_NOTIFICATION_ID = "com.folderspan.notification.notification_id"
private const val MAIN_ACTIVITY_CLASS = "com.folderspan.MainActivity"
private const val ACTION_TOKEN_LIFETIME_MS = 10L * 60L * 1000L
