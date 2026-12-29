package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.main.LocalDrawerState
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.state.settings.ThemeMode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpSettingsToolsTest {
    private val preferences = createInMemorySettings()
    private val settings = SettingsState(preferences)
    private val shares = FileShareState()
    private val access = McpSettingsAccess(settings, object : LocalDrawerState(preferences) {}, shares)
    private val registry = McpToolRegistry(settings = access)

    private suspend fun edit(key: String, value: JsonPrimitive): JsonObject {
        val current = access.describe(key)
        return buildJsonObject {
            put("key", key)
            put("value", value)
            put("requestId", "request-1")
            put("expectedVersion", current.getValue("version"))
        }
    }

    @Test
    fun uploadAccessIsNotImpliedByPortControlAndApprovalOnlyAppliesOnce() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = createMcpHttpTestDatabase(driver)
            val tokens = McpTokenRepository(db, driver)
            val store = McpOperationStore(db, driver)
            val queue = McpApprovalQueue(store, tokens, backgroundScope)
            val registry = McpToolRegistry(settings = access, tokens = tokens, operations = store, approvals = queue)
            val key = "quickShare.allowUpload"
            val policy = McpAccessPolicy(listOf(
                McpAccessRule("settings.read", key, McpAccessDecision.Allow),
                McpAccessRule("settings.write", key, McpAccessDecision.Ask),
                McpAccessRule("settings.write", "quickShare.port", McpAccessDecision.Allow),
            ))
            val token = tokens.create("upload", setOf(McpTokenScope.SettingsRead, McpTokenScope.SettingsWrite,
                McpTokenScope.OperationsRead), policy)
            val owner = checkNotNull(tokens.authenticate(token.token))
            settings.setEasyFileShareAllowUpload(false)
            val args = edit(key, JsonPrimitive(true))
            val name = "folderspan_settings_update"
            val pending = registry.call(name, args, owner)
            assertEquals(JsonPrimitive("pending_approval"), pending.structuredContent?.get("status"))
            assertFalse(settings.easyFileShareAllowUpload.value)
            val operation = queue.pending.value.single().operationId
            assertTrue(queue.respond(operation, true))
            assertTrue(settings.easyFileShareAllowUpload.value)
            assertTrue(shares.allowUpload.value)
            settings.setEasyFileShareAllowUpload(false)
            assertEquals(JsonPrimitive(operation), registry.call(name, args, owner).structuredContent?.get("operationId"))
            assertFalse(settings.easyFileShareAllowUpload.value)
            val newRequest = JsonObject(args + ("requestId" to JsonPrimitive("second")))
            assertEquals(JsonPrimitive("pending_approval"), registry.call(name, newRequest, owner).structuredContent?.get("status"))
            assertTrue(queue.respond(queue.pending.value.single().operationId, false))
            assertFalse(settings.easyFileShareAllowUpload.value)
        } finally {
            driver.close()
        }
    }

    @Test
    fun staleAndConcurrentEditsCannotOverwriteAnotherDecision() = runTest {
        val stale = edit("appearance.theme", JsonPrimitive("Dark"))
        settings.setThemeMode(ThemeMode.Light)
        assertEquals("conflict", assertFailsWith<McpAutomationException> { access.update(stale) }.code)
        assertEquals(ThemeMode.Light, settings.themeMode.value)
        val changes = listOf("Dark", "System").map { edit("appearance.theme", JsonPrimitive(it)) }
        val results = changes.map { async { runCatching { access.update(it) } } }.awaitAll()
        assertEquals(1, results.count { it.isSuccess })
        assertEquals("conflict", (results.single { it.isFailure }.exceptionOrNull() as McpAutomationException).code)
    }

    @Test
    fun rawKeysSecretsAndMcpControlsAreNeverExposed() = runTest {
        for (key in listOf("settings.mcp.port", "settings.fileShare.accessKey", "mcp.enabled", "settings.appearance.themeMode")) {
            assertFalse(key in access.keys)
            assertEquals("invalid_argument", assertFailsWith<McpAutomationException> { access.describe(key) }.code)
        }
        assertFalse("notifications.permission" in access.writableKeys)
        val caller = McpTokenPrincipal(
            "owner", "test", setOf(McpTokenScope.SettingsRead, McpTokenScope.SettingsWrite),
            McpAccessPolicy(listOf(
                McpAccessRule("settings.read", "appearance.theme", McpAccessDecision.Allow),
                McpAccessRule("settings.read", "quickShare.allowUpload", McpAccessDecision.Allow),
                McpAccessRule("settings.write", "quickShare.allowUpload", McpAccessDecision.Ask),
            )),
        )
        val result = registry.call("folderspan_settings_list", buildJsonObject {}, caller)
        val items = result.structuredContent!!.getValue("items").jsonArray
        assertEquals(listOf(JsonPrimitive("appearance.theme"), JsonPrimitive("quickShare.allowUpload")),
            items.map { it.jsonObject.getValue("key") })
        val update = edit("quickShare.allowUpload", JsonPrimitive(true))
        val response = registry.call("folderspan_settings_update", update, caller)
        assertEquals(JsonPrimitive("approval_required"), response.structuredContent!!.getValue("code"))
        assertFalse(settings.easyFileShareAllowUpload.value)
        assertFalse(shares.allowUpload.value)
        access.update(update)
        assertTrue(settings.easyFileShareAllowUpload.value)
        assertTrue(shares.allowUpload.value)
    }

    @Test
    fun validatesTypesAndEffectsBeforeChangingAnySetting() = runTest {
        for ((key, value) in listOf(
            "files.grid" to JsonPrimitive("true"),
            "quickShare.port" to JsonPrimitive(80),
            "quickShare.port" to JsonPrimitive("5050"),
            "appearance.seedColor" to JsonPrimitive("not-a-color"),
            "appearance.theme" to JsonPrimitive("other"),
        )) {
            val request = edit(key, value)
            assertEquals("invalid_argument", assertFailsWith<McpAutomationException> { access.validateUpdate(request) }.code)
        }
        val crossing = edit("quickShare.autoStart", JsonPrimitive(true))
        assertEquals("conflict", assertFailsWith<McpAutomationException> { access.update(crossing) }.code)
        assertFalse(settings.easyFileShareAutoStart.value)
        assertTrue(settings.easyFileShareAutoStartOnOpen.value)
        val collision = edit("quickShare.port", JsonPrimitive(settings.fileSharePort.value))
        assertEquals("conflict", assertFailsWith<McpAutomationException> { access.validateUpdate(collision) }.code)
        val result = access.update(edit("quickShare.port", JsonPrimitive(5050)))
        assertEquals(JsonPrimitive(5050), result["value"])
        assertEquals(JsonPrimitive(true), result["restartRequired"])
    }
}
