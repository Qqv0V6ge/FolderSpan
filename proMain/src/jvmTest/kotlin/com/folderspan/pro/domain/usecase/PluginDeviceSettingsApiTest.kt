package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.api.SettingApiService
import com.folderspan.pro.data.repository.DefaultSettingRepository
import com.folderspan.pro.domain.model.DeviceSettingEntry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PluginDeviceSettingsApiTest {
    @Test fun longestLegalPluginIdAndExplicitSchemaReachTheSharedSettingsEndpointUnchanged() = runTest {
        val id = "a." + "b".repeat(126)
        val record = PluginInstallRecord(pluginId = id, versionId = 9007199254740991, version = "1.0.0", desiredInstalled = true).validate()
        val key = PluginInstallRecord.PREFIX + id
        assertEquals(143, key.length)
        val value = Json { encodeDefaults = true }.encodeToJsonElement(record)
        val client = HttpClient(MockEngine { request ->
            assertEquals("/api/v1/settings/entries", request.url.encodedPath)
            assertEquals("Bearer token", request.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
            assertEquals("device", body.getValue("type").jsonPrimitive.content)
            assertEquals("device-key", body.getValue("targetId").jsonPrimitive.content)
            assertEquals(key, body.getValue("key").jsonPrimitive.content)
            assertEquals(value, body.getValue("value"))
            assertEquals(JsonPrimitive(1), body.getValue("value").jsonObject["schemaVersion"])
            respond("""{"code":0,"data":{}}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(defaultJson) } }
        try {
            val repository = DefaultSettingRepository(SettingApiService(client, GatewayConfig("https://gateway.test")))
            assertIs<ApiResult.Success<JsonElement>>(repository.saveDeviceSetting("device-key", DeviceSettingEntry(key, value), "token"))
        } finally { client.close() }
    }
}
