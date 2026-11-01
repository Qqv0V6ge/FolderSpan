package com.folderspan.service.network

import com.folderspan.data.main.network.CloudDriveExtras
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiManagementConnection
import com.folderspan.service.webui.WebUiPlatformClient
import com.folderspan.service.webui.WebUiRuntimeAddress
import com.folderspan.settings.RuntimeScopedSettings
import com.folderspan.test.runSuspendTest
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.StorageSettings
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class StorageContentPlatformBrowserTest {
    @Test
    fun contextHandlesFollowSessionsWhileTaskReferencesFollowTheSelectedRuntime() = runSuspendTest {
        coroutineScope {
            val fixtureUrl = js("globalThis.__karma__ && globalThis.__karma__.config.storageContentTestUrl") as? String
                ?: error("Start storage-content-browser-fixture.cjs and set FOLDERSPAN_STORAGE_CONTENT_TEST_URL")
            val first = WebUiRuntimeAddress.parse(fixtureUrl)
            val taskKey = Random.nextInt(1, Int.MAX_VALUE).toLong()
            val config = NetworkConnectionConfig("GoogleDrive", "", "", "",
                extras = NetworkDriveExtras(cloud = CloudDriveExtras(connectionId = "browser-fixture", rootId = "root")))
            val originalConnection = WebUiPlatformClient.connection
            val stores = linkedMapOf<WebUiRuntimeAddress, Pair<RuntimeScopedSettings, Set<String>>>()
            suspend fun attach(target: WebUiRuntimeAddress, token: String) {
                WebUiPlatformClient.connection?.takeIf { it !== originalConnection }?.close()
                WebUiPlatformClient.connection = null
                WebUiAttachment.target = target
                WebUiAttachment.sessionToken = token
                if (stores.keys.none { it.origin == target.origin }) {
                    val settings = RuntimeScopedSettings(StorageSettings(), target.origin)
                    stores[target] = settings to settings.keys
                }
                WebUiPlatformClient.connection = WebUiManagementConnection.connect(
                    target.origin.replaceFirst("http://", "ws://") + "/api/web-ui/socket", token, this, {})
            }
            suspend fun stage(entry: String) = Json.parseToJsonElement(
                StorageContentPlatform.createStage(taskKey, entry).getOrThrow()).jsonObject
            try {
                attach(first, "test-session-first")
                val firstStatus = StorageContentPlatform.status(config).getOrThrow()
                assertTrue(firstStatus.available && firstStatus.metadataProtectionAvailable)
                assertFalse(firstStatus.hasKey || firstStatus.enabled || firstStatus.backupVerified || firstStatus.unlocked)
                val initial = stage("first")
                val repeated = stage("same-session")
                assertEquals(initial["handle"], repeated["handle"])
                assertEquals(initial["openCount"], repeated["openCount"])
                assertEquals(initial["taskReference"], repeated["taskReference"])
                val target = StoragePath("/chosen-target", StorageReference(id = "stable-target"))
                StorageContentPlatform.beginUpload(config, taskKey, "begin-entry", target).getOrThrow()
                val begun = stage("after-begin").getValue("begin").jsonObject
                assertEquals(initial["taskReference"], begun["taskReference"])
                assertEquals("begin-entry", begun.getValue("entryId").jsonPrimitive.content)
                val sentTarget = begun.getValue("target").jsonObject
                assertEquals(target.path, sentTarget.getValue("path").jsonPrimitive.content)
                assertEquals(target.reference!!.id,
                    sentTarget.getValue("reference").jsonObject.getValue("id").jsonPrimitive.content)

                attach(first, "test-session-renewed")
                val renewed = stage("renewed-session")
                assertNotEquals(initial["handle"], renewed["handle"])
                assertEquals(initial["taskReference"], renewed["taskReference"])
                assertTrue(renewed.getValue("openCount").jsonPrimitive.content.toInt() >
                    initial.getValue("openCount").jsonPrimitive.content.toInt())

                val second = WebUiRuntimeAddress.parse(initial.getValue("otherRuntime").jsonPrimitive.content)
                attach(second, "test-session-second")
                val secondStatus = StorageContentPlatform.status(config).getOrThrow()
                assertTrue(secondStatus.available)
                assertFalse(secondStatus.metadataProtectionAvailable)
                val switched = stage("second-runtime")
                assertNotEquals(renewed["handle"], switched["handle"])
                assertNotEquals(initial["taskReference"], switched["taskReference"])
                assertNotEquals(initial["runtime"], switched["runtime"])

                attach(first, "test-session-return")
                val returned = stage("first-runtime-again")
                assertNotEquals(renewed["handle"], returned["handle"])
                assertEquals(initial["taskReference"], returned["taskReference"])
                assertEquals(initial["runtime"], returned["runtime"])
            } finally {
                try {
                    WebUiPlatformClient.connection?.takeIf { it !== originalConnection }?.close()
                } finally {
                    WebUiPlatformClient.connection = originalConnection
                    for ((runtime, captured) in stores) {
                        val (settings, before) = captured
                        val referenceKey = "storage.content.task." +
                            Base64.UrlSafe.encode(runtime.httpUrl("/").encodeToByteArray()) + "." + taskKey
                        for (key in setOf(referenceKey, SettingsUtils.KEY_DEVICE_ID)) {
                            if (key !in before) settings.remove(key)
                        }
                    }
                    WebUiAttachment.reset()
                }
            }
        }
    }
}
