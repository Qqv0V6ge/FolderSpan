package com.folderspan.di

import com.folderspan.notification.LocalNotifier
import com.folderspan.utils.SyncSnapshotChangeNotifier
import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginSystemServiceAdapter
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceDiscoveryStatus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/** A narrow host boundary for authenticated device actions. */
internal fun interface PluginDeviceActionGateway {
    suspend fun call(deviceId: String, action: String): JsonElement
}

internal class DeviceStatePluginDeviceActionGateway(private val state: DeviceState) : PluginDeviceActionGateway {
    override suspend fun call(deviceId: String, action: String): JsonElement {
        if (!deviceId.startsWith("device:") || deviceId.substringAfter(':').isBlank())
            throw PluginApiException("invalid_argument", "Invalid device id")
        val id = deviceId.substringAfter(':')
        val device = state.socketDevices.singleOrNull { it.id == id }
            ?: throw PluginApiException("not_connected", "Device is not connected")
        if (device.discoveryStatus == DeviceDiscoveryStatus.Unverified)
            throw PluginApiException("permission_denied", "Device identity is not verified")
        return when (action) {
            "connect" -> {
                state.connect(device)
                buildJsonObject { put("status", if (device.connectType == ConnectType.Connect) "connected" else "started"); put("device", deviceId) }
            }
            "disconnect" -> buildJsonObject {
                put("status", if (state.disconnectSocketDevice(device)) "disconnected" else "not_connected")
                put("device", deviceId)
            }
            "status" -> buildJsonObject {
                put("status", if (device.connectType == ConnectType.Connect) "connected" else device.connectType.name.lowercase())
                put("device", deviceId)
            }
            else -> throw PluginApiException("unsupported", "Device action is unavailable")
        }
    }
}

/** Connects only platform services that already have a shared, fail-closed host API. */
/** Bridges only device operations that already have an authenticated DeviceState session. */
internal class PluginSystemServiceHostBridge(
    private val deviceState: DeviceState? = null,
    private val closePluginPage: (pluginId: String, pageId: String) -> Boolean = { _, _ -> false },
    private val deviceActions: PluginDeviceActionGateway? = null,
    private val openTarget: suspend (String) -> Boolean = { false },
) : PluginSystemServiceAdapter {
    init {
        LocalNotifier.addClickListener { payload ->
            val pluginId = payload["pluginId"] ?: return@addClickListener
            val progressId = payload["pluginProgressId"] ?: return@addClickListener
            val actionId = payload["action_id"] ?: return@addClickListener
            if (actionId != "default") SyncSnapshotChangeNotifier.onPluginNotificationAction(pluginId, progressId, actionId)
        }
    }

    override suspend fun call(pluginId: String, method: String, args: JsonObject): JsonElement = when (method) {
        "system.open" -> buildJsonObject {
            val target = (args["target"] as? JsonPrimitive)?.content
                ?: throw PluginApiException("invalid_argument", "target is required")
            val routed = target in setOf("settings", "tasks", "plugins") && openTarget(target)
            put("status", if (routed) "handedOff" else "unsupported")
        }
        "ui.progress" -> {
            val notificationId = "folderspan.plugin.progress:$pluginId:${args["id"]?.jsonPrimitive?.content}".hashCode()
            val buttons = args["buttons"]?.jsonArray?.joinToString("|") { it.jsonPrimitive.content }.orEmpty()
            val shown = LocalNotifier.notify(
                notificationId,
                args["title"]?.jsonPrimitive?.content.orEmpty(),
                args["body"]?.jsonPrimitive?.content.orEmpty(),
                buildMap {
                    put("pluginId", pluginId)
                    put("pluginProgressId", args["id"]?.jsonPrimitive?.content.orEmpty())
                    if (buttons.isNotEmpty()) put("plugin_actions", buttons)
                },
            )
            buildJsonObject { put("status", if (shown) "shown" else "unsupported") }
        }
        "ui.haptic" -> buildJsonObject {
            put("status", if (PluginHaptics.perform(args["kind"]!!.jsonPrimitive.content)) "performed" else "unsupported")
        }
        "navigation.requestClose" -> buildJsonObject {
            val pageId = args["pageId"]?.jsonPrimitive?.content
                ?: throw PluginApiException("invalid_argument", "pageId is required")
            put("status", if (closePluginPage(pluginId, pageId)) "closed" else "unsupported")
        }
        "media.capturePhoto", "media.scan", "media.pickPhotos" -> {
            val status = PluginNativeMedia.call(method, args) ?: "unsupported"
            buildJsonObject { put("status", status) }
        }
        "devices.action" -> deviceAction(args)
        else -> throw PluginApiException("unsupported", "No safe platform adapter is connected for $method")
    }

    private suspend fun deviceAction(args: JsonObject): JsonElement {
        val id = args["device"]?.jsonPrimitive?.content
            ?: throw PluginApiException("invalid_argument", "device is required")
        val action = args["action"]?.jsonPrimitive?.content
            ?: throw PluginApiException("invalid_argument", "action is required")
        val gateway = deviceActions ?: deviceState?.let(::DeviceStatePluginDeviceActionGateway)
            ?: throw PluginApiException("unsupported", "No authenticated device session is connected")
        return gateway.call(id, action)
    }
}
