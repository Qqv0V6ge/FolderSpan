package com.folderspan.pro.domain.usecase

import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.AndroidContextHolder
import com.folderspan.service.http.client.createNoProxyHttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidLivePluginDeviceRecoveryTest {
    @Test
    fun physicalDeviceRestoresWebInstallationAndEncryptedSavedData() = runBlocking {
        val key = InstrumentationRegistry.getArguments().getString("acceptanceFixtureKey")
        assumeTrue("Requires the in-memory live acceptance fixture", key != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.folderspan.pro.test")
        AndroidContextHolder.initialize(context)
        val client = createNoProxyHttpClient {}
        val fixture = try {
            val response = client.get("http://127.0.0.1:18178/fixture") { header("Authorization", "Bearer ${requireNotNull(key)}") }
            assertEquals(200, response.status.value)
            Json.parseToJsonElement(response.bodyAsText()).jsonObject
        } finally { client.close() }
        val plugins = context.filesDir.resolve("plugins")
        try {
            verifyLivePluginDeviceRecovery(fixture) { plugins.deleteRecursively(); Unit }
        } finally { plugins.deleteRecursively() }
    }
}
