package com.folderspan.service.mcp.tools

import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.localization.AppLanguageMode
import com.folderspan.permission.PermissionIds
import com.folderspan.permission.PermissionStatus
import com.folderspan.permission.PlatformPermissionProvider
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.main.LocalDrawerState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.state.settings.ThemeMode
import korlibs.crypto.sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put

private class Setting(
    val schema: JsonObject,
    val effect: String,
    val read: suspend () -> JsonPrimitive,
    val write: ((JsonPrimitive) -> Unit)? = null,
    val validate: (JsonPrimitive) -> Unit = {},
)

private fun invalidSetting(): Nothing = throw McpAutomationException("invalid_argument", "invalid setting or value")

private fun flag(
    state: StateFlow<Boolean>,
    setter: (Boolean) -> Unit,
    effect: String = "immediate",
    exclusive: StateFlow<Boolean>? = null,
) = Setting(
    booleanSchema(), effect, { JsonPrimitive(state.value) }, { setter(it.boolean) },
) {
    if (it.boolean && exclusive?.value == true) {
        throw McpAutomationException("conflict", "disable the mutually exclusive setting first")
    }
}

private fun port(
    state: StateFlow<Int>,
    other: StateFlow<Int>,
    setter: (Int) -> Unit,
    effect: String,
) = Setting(
    integerSchema(1024, 65535), effect, { JsonPrimitive(state.value) }, { setter(it.int) },
) {
    if (it.int == other.value) throw McpAutomationException("conflict", "port already assigned to another service")
}

private fun version(key: String, value: JsonPrimitive) = "$key\n$value".encodeToByteArray().sha256().hexLower

class McpSettingsAccess(
    settings: SettingsState,
    drawer: LocalDrawerState,
    shares: FileShareState,
) {
    // Explicit public keys prevent a caller from reaching arbitrary preferences or credentials.
    private val catalog = with(settings) {
        buildMap {
            put("appearance.language", Setting(
                enumSchema(AppLanguageMode.entries.map { it.name }), "immediate",
                { JsonPrimitive(appLanguageMode.value.name) }, { setAppLanguageMode(AppLanguageMode.valueOf(it.content)) },
            ))
            put("appearance.theme", Setting(
                enumSchema(ThemeMode.entries.map { it.name }), "immediate",
                { JsonPrimitive(themeMode.value.name) }, { setThemeMode(ThemeMode.valueOf(it.content)) },
            ))
            val android = PlatformType == DeviceType.Android
            if (android) {
                put("appearance.dynamicColor", flag(dynamicColorEnabled, ::setDynamicColorEnabled, exclusive = customColorEnabled))
            }
            put("appearance.customColor", flag(customColorEnabled, ::setCustomColorEnabled,
                exclusive = dynamicColorEnabled.takeIf { android }))
            put("appearance.seedColor", Setting(
                buildJsonObject { put("type", "string"); put("pattern", "^#[a-fA-F0-9]{6}$") },
                "when_custom_color_enabled", { JsonPrimitive(customSeedColor.value) }, { setCustomSeedColor(it.content) },
            ) { if (!Regex("#[a-fA-F0-9]{6}").matches(it.content)) invalidSetting() })
            put("files.grid", flag(drawer.isFileGridView, drawer::updateFileGridView))
            put("remoteOpen.confirm", flag(remoteOpenConfirmEnabled, ::setRemoteOpenConfirmEnabled))
            put("sharing.enabled", flag(fileShareEnabled, ::setFileShareEnabled, "application_restart"))
            put("sharing.port", port(fileSharePort, easyFileSharePort, ::setFileSharePort, "application_restart"))
            put("devices.autoAuthorize", flag(fileShareAutoAuthorizeDeviceConnect, ::setFileShareAutoAuthorizeDeviceConnect))
            put("devices.autoConnectAccount", flag(fileShareAccountDeviceAutoConnectEnabled, ::setFileShareAccountDeviceAutoConnectEnabled))
            put("quickShare.port", port(easyFileSharePort, fileSharePort, ::setEasyFileSharePort, "service_restart"))
            put("quickShare.autoStart", flag(easyFileShareAutoStart, ::setEasyFileShareAutoStart, "application_restart", easyFileShareAutoStartOnOpen))
            put("quickShare.autoStartOnOpen", flag(easyFileShareAutoStartOnOpen, ::setEasyFileShareAutoStartOnOpen, "next_share", easyFileShareAutoStart))
            put("quickShare.autoStopOnExit", flag(easyFileShareAutoStopOnExit, ::setEasyFileShareAutoStopOnExit))
            put("quickShare.autoApprove", flag(easyFileShareAutoApprove, ::setEasyFileShareAutoApprove, "next_share", easyFileSharePasswordAccess))
            put("quickShare.passwordAccess", flag(easyFileSharePasswordAccess, ::setEasyFileSharePasswordAccess, "next_share", easyFileShareAutoApprove))
            put("quickShare.encryption", flag(easyFileShareEncryption, ::setEasyFileShareEncryption, "next_share"))
            put("quickShare.hideFiles", flag(easyFileShareHideFile, ::setEasyFileShareHideFile, "next_share"))
            put("quickShare.tapToSend", flag(easyFileShareTapToSend, ::setEasyFileShareTapToSend))
            put("quickShare.hideDeviceFiles", flag(easyFileShareDeviceHideFile, ::setEasyFileShareDeviceHideFile, "next_share"))
            put("quickShare.allowDeviceShare", flag(easyFileShareAllowDeviceShare, ::setEasyFileShareAllowDeviceShare, "next_share"))
            put("quickShare.allowUpload", flag(easyFileShareAllowUpload, {
                setEasyFileShareAllowUpload(it)
                shares.updateAllowUpload(it)
            }))
            put("quickShare.updateLinks", flag(easyFileShareAutoUpdateLinkShareFiles, ::setEasyFileShareAutoUpdateLinkShareFiles))
            put("quickShare.updateDevices", flag(easyFileShareAutoUpdateDeviceShareFiles, ::setEasyFileShareAutoUpdateDeviceShareFiles))
            PlatformPermissionProvider.permissions().firstOrNull { it.id == PermissionIds.Notifications }?.let { permission ->
                put("notifications.permission", Setting(
                    enumSchema(PermissionStatus.entries.map { it.name }), "system_settings",
                    { JsonPrimitive(PlatformPermissionProvider.status(permission).name) },
                ))
            }
        }
    }

    val keys = catalog.keys.toList()
    val writableKeys = catalog.filterValues { it.write != null }.keys.toList()

    internal suspend fun describe(key: String): JsonObject {
        val setting = catalog[key] ?: invalidSetting()
        val value = setting.read()
        return buildJsonObject {
            put("key", key)
            put("value", value)
            put("version", version(key, value))
            put("type", setting.schema.getValue("type"))
            put("constraints", setting.schema)
            put("writable", setting.write != null)
            put("effective", setting.effect)
            put("restartRequired", setting.effect.endsWith("_restart"))
        }
    }

    private suspend fun checkUpdate(args: JsonObject): Setting {
        args.requiredString("requestId")
        val key = args.requiredString("key")
        val setting = catalog[key] ?: invalidSetting()
        if (setting.write == null) throw McpAutomationException("permission_denied", "read-only setting")
        val next = args["value"] as? JsonPrimitive ?: invalidSetting()
        McpJsonSchemaValidator.validate(next, setting.schema)
        if (next.isString != (setting.schema["type"] == JsonPrimitive("string"))) invalidSetting()
        if (args.requiredString("expectedVersion") != version(key, setting.read())) {
            throw McpAutomationException("conflict", "setting changed since last read")
        }
        setting.validate(next)
        return setting
    }

    suspend fun validateUpdate(args: JsonObject) {
        withContext(Dispatchers.Main.immediate) { checkUpdate(args) }
    }

    // Writable settings have synchronous getters and setters. Serialize with edits from the application UI.
    internal suspend fun update(args: JsonObject): JsonObject = withContext(Dispatchers.Main.immediate) {
        val setting = checkUpdate(args)
        checkNotNull(setting.write)(args.getValue("value") as JsonPrimitive)
        describe(args.requiredString("key"))
    }
}

internal fun McpToolRegistry.settingsTools(access: McpSettingsAccess): List<McpRegisteredTool> = listOf(
    tool("folderspan_settings_list", "List accessible setting keys, types, constraints and current values.",
        McpTokenScope.SettingsRead, objectSchema(pageProperties()), readOnly = true) { args ->
        val page = McpPageWindow(this, "settings.read", args)
        val rows = access.keys.filter { decide("settings.read", it) == McpAccessDecision.Allow }
            .drop(page.offset).take(page.limit + 1)
        json(page.result(rows.take(page.limit).map { access.describe(it) }, rows.size > page.limit))
    },
    tool("folderspan_settings_get", "Read an accessible setting and its current version.", McpTokenScope.SettingsRead,
        objectSchema(mapOf("key" to enumSchema(access.keys)), setOf("key")), readOnly = true) { args ->
        access.describe(args.requiredString("key"))
    },
    tool("folderspan_settings_update", "Update one authorized setting if the version still matches.",
        McpTokenScope.SettingsWrite, objectSchema(
            mapOf(
                "key" to enumSchema(access.writableKeys),
                "requestId" to stringSchema(minLength = 1, maxLength = 256),
                "expectedVersion" to stringSchema(minLength = 1, maxLength = 64),
                "value" to buildJsonObject { put("oneOf", JsonArray(listOf(stringSchema(), integerSchema(), booleanSchema()))) },
            ), setOf("key", "value", "expectedVersion", "requestId"),
        ), destructive = true, extraScopes = setOf(McpTokenScope.SettingsRead)) { args ->
        access.update(args)
    },
)
