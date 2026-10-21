package com.folderspan.pro.domain.usecase

import com.folderspan.plugin.createPluginBlobStore
import com.folderspan.plugin.PluginBusinessChangeKind
import com.folderspan.plugin.PluginRepository
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.apiDataOrSelf
import com.folderspan.pro.core.network.DeviceIdentity
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.installCommonConfig
import com.folderspan.pro.data.remote.api.*
import com.folderspan.pro.data.remote.dto.LoginRequest
import com.folderspan.pro.data.repository.DefaultPluginRepository
import com.folderspan.pro.data.repository.DefaultSettingRepository
import com.folderspan.service.http.client.applyConfiguredHttpProxy
import com.folderspan.service.http.client.createNoProxyHttpClient
import com.folderspan.utils.DataEncryptionKey
import com.folderspan.utils.PluginRecoveryStatus
import com.russhwolf.settings.MapSettings
import io.ktor.client.plugins.HttpTimeout
import kotlinx.serialization.json.*
import kotlin.test.*

internal suspend fun verifyLivePluginDeviceRecovery(fixture: JsonObject, resetStorage: () -> Unit) {
    fun field(name: String) = fixture.getValue(name).jsonPrimitive.content
    val target = field("deviceKey")
    require(target.startsWith("remaining-recovery-"))
    val id = "org.example.remaining-20261020-paid"
    val config = GatewayConfig("https://api.folderspan.com")
    val client = createNoProxyHttpClient {
        installCommonConfig(deviceIdentity = DeviceIdentity(field("deviceType"), target, field("deviceName")), useProxy = false)
        applyConfiguredHttpProxy(field("proxy"))
    }
    val download = createNoProxyHttpClient {}
    val offline = createNoProxyHttpClient {
        install(HttpTimeout) { requestTimeoutMillis = 5000; connectTimeoutMillis = 2000 }
        applyConfiguredHttpProxy("http://127.0.0.1:18177")
    }
    var settings = MapSettings()
    var store = createPluginBlobStore()
    var host = PluginRepository(store, { true }, {})
    fun <T> success(value: ApiResult<T>): T {
        check(value is ApiResult.Success) { "Live acceptance API operation failed" }
        return value.data
    }
    val pluginApi = PluginApiService(client, config)
    val marketApi = MarketplaceApiService(client, config)
    val remote = DefaultSettingRepository(SettingApiService(client, config))
    fun market() = DefaultPluginRepository(pluginApi, marketApi, download, settings) { host }
    try {
        val login = success(UserApiService(client, config).login(LoginRequest(field("email"), field("password")))).apiDataOrSelf().jsonObject
        var token = login.getValue("token").jsonPrimitive.content
        val account = login.getValue("user").jsonObject.getValue("uuid").jsonPrimitive.content
        assertEquals(field("account"), account)
        assertTrue(success(market().entitlement(id, token)).unlocked)
        if (field("phase") == "prepare") {
            when (val initial = remote.listDeviceSettings(target, 1L, token)) {
                is ApiResult.Success -> assertTrue(initial.data.isEmpty())
                is ApiResult.Failure -> assertEquals(404, initial.statusCode)
            }
            println("FOLDERSPAN_LIVE_DEVICE prepared closed target; same-account entitlement restored on ${field("deviceName")}")
            return
        }
        require(field("phase") == "restore")
        val entries = success(remote.listDeviceSettings(target, 1L, token))
        val intent = entries.single { it.key == PluginInstallRecord.PREFIX + id }.value.jsonObject
        assertEquals(JsonPrimitive(true), intent["desiredInstalled"])
        val pack = success(market().descriptor(id, intent.getValue("versionId").jsonPrimitive.long))
        val failedMarket = DefaultPluginRepository(pluginApi, marketApi, offline, settings) { host }
        assertIs<ApiResult.Failure>(failedMarket.install(pack, token, false) { _, _ -> })
        assertTrue(host.plugins.value.isEmpty())
        fun service() = PluginDeviceSettingsSync(settings, remote, market(), { host }, { target }, { account }, { token })
        DataEncryptionKey.init(settings)
        var sync = service()
        success(sync.synchronize(target, token))
        assertEquals(pack.version, host.plugins.value.getValue(id).manifest.version)
        store.put("data/$id/kv.json", "{\"saved\":\"手机和桌面验收数据\"}".encodeToByteArray())
        sync.changed(id, PluginBusinessChangeKind.Changed)
        success(sync.synchronize(target, token))
        val saved = success(remote.listDeviceSettings(target, 1L, token))
        assertTrue(saved.any { it.key.startsWith("plugin.backup.") })
        assertTrue(saved.filter { it.key.startsWith("plugin.blob.") }.none { it.value.toString().contains("手机和桌面") })
        assertTrue(host.uninstall(id, confirmed = true))
        sync.changed(id, PluginBusinessChangeKind.Removed)
        success(sync.synchronize(target, token))
        val removed = success(remote.listDeviceSettings(target, 1L, token)).single { it.key == PluginInstallRecord.PREFIX + id }
        assertEquals(JsonPrimitive(false), removed.value.jsonObject["desiredInstalled"])
        success(sync.synchronize(target, token))
        assertTrue(host.plugins.value.isEmpty())
        assertTrue(success(market().install(pack, token, false) { _, _ -> }))
        sync.installed(pack, token)
        success(sync.synchronize(target, token))
        resetStorage()
        val restoredLogin = success(UserApiService(client, config).login(LoginRequest(field("email"), field("password")))).apiDataOrSelf().jsonObject
        assertEquals(account, restoredLogin.getValue("user").jsonObject.getValue("uuid").jsonPrimitive.content)
        token = restoredLogin.getValue("token").jsonPrimitive.content
        settings = MapSettings()
        DataEncryptionKey.init(settings)
        assertNull(DataEncryptionKey.encodedOrNull())
        store = createPluginBlobStore()
        host = PluginRepository(store, { true }, {})
        sync = service()
        success(sync.synchronize(target, token))
        assertEquals(pack.version, host.plugins.value.getValue(id).manifest.version)
        assertTrue(host.plugins.value.getValue(id).enabled)
        assertEquals("{\"saved\":\"手机和桌面验收数据\"}", store.get("data/$id/kv.json")?.decodeToString())
        assertNotNull(DataEncryptionKey.encodedOrNull())
        println("FOLDERSPAN_LIVE_DEVICE passed Web intent, real offline retry, OSS install, encrypted backup, uninstall, full local reset and saved data restore")
    } finally {
        client.close(); download.close(); offline.close()
        DataEncryptionKey.init(MapSettings())
        PluginRecoveryStatus.replace(emptyMap())
    }
}
