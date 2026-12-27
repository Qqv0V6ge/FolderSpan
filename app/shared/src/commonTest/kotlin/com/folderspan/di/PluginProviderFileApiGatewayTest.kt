package com.folderspan.di

import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginProviderConnection
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PluginProviderFileApiGatewayTest {
    private val connection = PluginProviderConnection(
        pluginId = "org.example.consumer",
        providerId = "device-source",
        providerKind = "FileSystemProvider",
        installationId = "install-1",
        connectionId = "connection-1",
        sourceId = "device-a",
        revision = 2,
        capabilities = setOf("read", "copy"),
    )

    @Test
    fun remoteReferenceMustMatchOpaqueConnectionSource() {
        validateProviderReference(connection, buildJsonObject {
            put("endpoint", "device:device-a")
            put("path", "/photos/a.jpg")
        })
        assertEquals("permission_denied", assertFailsWith<PluginApiException> {
            validateProviderReference(connection, buildJsonObject {
                put("endpoint", "device:device-b")
                put("path", "/photos/a.jpg")
            })
        }.code)
    }

    @Test
    fun localAndTraversalReferencesAreRejectedBeforeFileApi() {
        assertEquals("unsupported", assertFailsWith<PluginApiException> {
            validateProviderReference(connection, buildJsonObject {
                put("endpoint", "local")
                put("path", "/photos/a.jpg")
            })
        }.code)
        assertEquals("permission_denied", assertFailsWith<PluginApiException> {
            validateProviderReference(connection, buildJsonObject {
                put("endpoint", "device:device-a")
                put("path", "/photos/../secret")
            })
        }.code)
    }

    @Test
    fun providerBatchRejectsDuplicateAndRecursiveReferences() {
        val source = buildJsonObject {
            put("endpoint", "device:device-a")
            put("path", "/photos")
        }
        val duplicate = assertFailsWith<PluginApiException> {
            validateProviderBatchReferences(connection, listOf(source, source), buildJsonObject {
                put("endpoint", "device:device-a")
                put("path", "/out")
            })
        }
        assertEquals("conflict", duplicate.code)
        val recursive = assertFailsWith<PluginApiException> {
            validateProviderBatchReferences(connection, listOf(source), buildJsonObject {
                put("endpoint", "device:device-a")
                put("path", "/photos/nested")
            })
        }
        assertEquals("permission_denied", recursive.code)
    }
}
