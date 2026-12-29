package com.folderspan.service.mcp.tools

import com.folderspan.data.file.FileShareHistory
import com.folderspan.data.file.ShareHistoryDirection
import com.folderspan.data.file.ShareHistoryInput
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.main.network.Network
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.FileShareStatus
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import kotlinx.coroutines.test.runTest
import com.folderspan.service.mcp.automation.McpAutomationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpNetworkAndSharingTest {
    private val history = object : ShareHistoryStore {
        override fun add(input: ShareHistoryInput): FileShareHistory = error("unexpected write")
        override fun query(direction: ShareHistoryDirection?, status: FileShareStatus?) = emptyList<FileShareHistory>()
        override fun delete(id: Long) = error("unexpected deletion")
        override fun clear() = error("unexpected deletion")
    }

    @Test
    fun credentialsCannotBeRetargetedOrEmbeddedInAddresses() {
        val existing = Network("private", "/", "WebDav", "https://original.invalid", "user", "test-secret")
        assertFailsWith<McpAutomationException> {
            networkCandidate(buildJsonObject { put("host", "https://other.invalid") }, existing)
        }
        for (host in listOf("https://user:password@example.invalid", "https://host.invalid?token=test-secret")) {
            assertFailsWith<McpAutomationException> {
                networkCandidate(buildJsonObject { put("host", host); put("name", "test"); put("protocol", "WebDav") })
            }
        }
        val changed = networkCandidate(buildJsonObject { put("name", "renamed") }, existing)
        assertEquals("renamed", changed.name)
        assertEquals(existing.host, changed.host)
    }

    @Test
    fun stoppingARedeemedShareInvalidatesOnlyItsBoundSessionsAndNeverExposesSecrets() = runTest {
        val state = FileShareState()
        val api = McpShareAccess(state, history)
        val fp = ShareTokenFingerprint("127.0.0.1", "fixture")
        fun session(client: String): com.folderspan.ui.state.file.LinkShareSession {
            val ticket = state.issueLinkShareTicket(false, false, emptyList())
            val origin = assertNotNull(state.consumeLinkShareTicket(ticket.token))
            assertEquals(null, state.consumeLinkShareTicket(ticket.token))
            return state.issueLinkShareSession(client, fp, false, false, emptyList(), origin = origin.access)
        }
        val first = session("one")
        val second = session("two")
        val id = assertNotNull(first.access.managementId)
        val caller = McpTokenPrincipal("owner", "local", setOf(McpTokenScope.SharesRead, McpTokenScope.SharesManage),
            McpAccessPolicy(listOf(
                McpAccessRule("shares.read", id, McpAccessDecision.Allow),
                McpAccessRule("shares.manage", id, McpAccessDecision.Allow),
            )))
        val list = api.list(caller, buildJsonObject {}, false).toString()
        assertTrue(id in list)
        assertFalse(first.token in list)
        assertFalse(second.token in list)
        assertFalse(assertNotNull(second.access.managementId) in list)
        val mutation = buildJsonObject {
            put("id", id)
            put("expectedVersion", api.describe(id).getValue("version"))
            put("requestId", "revoke-one")
        }
        assertFailsWith<McpAutomationException> {
            api.authorize(caller, buildJsonObject { mutation.forEach { (key, value) -> put(key, value) }; put("allowUpload", true) })
        }
        api.authorize(caller, mutation)
        api.change(mutation, stop = true)
        assertEquals(null, state.resolveLinkShareSession(first.token, "one", fp))
        assertNotNull(state.resolveLinkShareSession(second.token, "two", fp))
    }

    @Test
    fun stopUsesOpaqueManagementIdAndDoesNotInvalidateOtherTickets() {
        val state = FileShareState()
        val api = McpShareAccess(state, history)
        val first = state.issueLinkShareTicket(false, false, emptyList())
        val second = state.issueLinkShareTicket(false, false, emptyList())
        val id = assertNotNull(first.access.managementId)
        val snapshot = api.describe(id)
        assertFalse(snapshot.toString().contains(first.token))
        val request = buildJsonObject {
            put("id", id)
            put("expectedVersion", snapshot.getValue("version"))
        }
        api.change(request, stop = true)
        assertTrue(state.linkShareTickets.containsKey(second.token))
        assertFalse(state.linkShareTickets.containsKey(first.token))
        assertFailsWith<NoSuchElementException> { api.change(request, stop = true) }
    }
}
