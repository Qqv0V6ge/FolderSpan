package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.ui.state.main.ToolboxPluginState
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private object PluginPreferencesBridgeState : KoinComponent {
    val pluginState: ToolboxPluginState by inject()
}

internal suspend fun handlePreferencesRequest(
    sessionContext: PluginWebViewSessionContext?,
    request: PluginBridgeRequest,
): PluginBridgeResponse {
    val context = sessionContext ?: return errorResponse("当前调用缺少插件上下文")
    ensureBridgeCapability(context, PluginBridgeCapability.Preferences, PluginPreferencesBridgeState.pluginState)

    return when (request.action) {
        "getString" -> resultOf {
            nullableStringResponse(
                PluginPreferencesStoreManager.getString(
                    sessionContext = context,
                    key = request.requireKey(),
                ),
            )
        }
        "putString" -> resultOf {
            PluginPreferencesStoreManager.putString(
                sessionContext = context,
                key = request.requireKey(),
                value = request.requireContent(),
            )
            booleanResponse(true)
        }
        "getBoolean" -> resultOf {
            PluginBridgeResponse(
                success = true,
                boolValue = PluginPreferencesStoreManager.getBoolean(
                    sessionContext = context,
                    key = request.requireKey(),
                ),
            )
        }
        "putBoolean" -> resultOf {
            PluginPreferencesStoreManager.putBoolean(
                sessionContext = context,
                key = request.requireKey(),
                value = request.requireBooleanValue(),
            )
            booleanResponse(true)
        }
        "getLong" -> resultOf {
            nullableStringResponse(
                PluginPreferencesStoreManager.getLong(
                    sessionContext = context,
                    key = request.requireKey(),
                )?.toString(),
            )
        }
        "putLong" -> resultOf {
            PluginPreferencesStoreManager.putLong(
                sessionContext = context,
                key = request.requireKey(),
                value = request.requireLongString().toLong(),
            )
            booleanResponse(true)
        }
        "getDouble" -> resultOf {
            nullableStringResponse(
                PluginPreferencesStoreManager.getDouble(
                    sessionContext = context,
                    key = request.requireKey(),
                )?.toString(),
            )
        }
        "putDouble" -> resultOf {
            val value = request.requireDoubleString().toDouble()
            require(value.isFinite()) { "double 值必须是有限数字" }
            PluginPreferencesStoreManager.putDouble(
                sessionContext = context,
                key = request.requireKey(),
                value = value,
            )
            booleanResponse(true)
        }
        "contains" -> resultOf {
            booleanResponse(
                PluginPreferencesStoreManager.contains(
                    sessionContext = context,
                    key = request.requireKey(),
                ),
            )
        }
        "remove" -> resultOf {
            booleanResponse(
                PluginPreferencesStoreManager.remove(
                    sessionContext = context,
                    key = request.requireKey(),
                ),
            )
        }
        "keys" -> resultOf {
            val keyPage = PluginPreferencesStoreManager.keys(
                sessionContext = context,
                prefix = request.prefix.orEmpty(),
                cursor = request.cursor,
                limit = request.limit,
            )
            keyPageResponse(
                keys = keyPage.keys,
                nextCursor = keyPage.nextCursor,
            )
        }
        "removeByPrefix" -> resultOf {
            longResponse(
                PluginPreferencesStoreManager.removeByPrefix(
                    sessionContext = context,
                    prefix = request.requirePrefix(),
                ).toLong(),
            )
        }
        "clear" -> resultOf {
            longResponse(PluginPreferencesStoreManager.clear(context).toLong())
        }
        else -> errorResponse("不支持的 Preferences 方法: ${request.action}")
    }
}
