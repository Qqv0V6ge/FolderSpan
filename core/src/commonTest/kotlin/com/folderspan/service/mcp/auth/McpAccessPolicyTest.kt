package com.folderspan.service.mcp.auth

import com.folderspan.service.mcp.auth.McpAccessDecision.Allow
import com.folderspan.service.mcp.auth.McpAccessDecision.Ask
import com.folderspan.service.mcp.auth.McpAccessDecision.Deny
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class McpAccessPolicyTest {
    private fun principal(vararg rules: McpAccessRule) = McpTokenPrincipal(
        "id", "Photos", McpActions.legacyScopes, McpAccessPolicy(rules.toList()),
    )

    @Test
    fun resourceAndPathBoundariesAreCheckedBeforeAnyApproval() = runTest {
        val rule = McpAccessRule("files.read", "id-1", Allow, "Device", "/photos")
        val denial = rule.copy(directory = "/photos/private", decision = Deny)
        val ask = rule.copy(directory = "/photos/review", decision = Ask)
        for (rules in listOf(listOf(rule, denial, ask), listOf(ask, denial, rule))) {
            val client = principal(*rules.toTypedArray())
            for ((target, expected) in mapOf(
                "/photos" to Allow,
                "/photos/sub/photo.jpg" to Allow,
                "/photos2" to Deny,
                "/photos/../outside" to Deny,
                "/photos/private" to Deny,
                "/photos/private/item" to Deny,
                "/photos//private/item" to Deny,
                "/photos\\private/item" to Deny,
                "/photos/private2" to Allow,
                "/photos/review/picture" to Ask,
            )) assertEquals(expected, client.decide("files.read", "id-1", "Device", target), target)
            assertEquals(Deny, client.decide("files.read", "id-2", "Device", "/photos"))
            assertEquals(Deny, client.decide("files.read", "id-1", "Network", "/photos"))
            assertEquals(Deny, client.decide("files.delete", "id-1", "Device", "/photos/sub"))
        }
    }

    @Test
    fun askIsBoundToTheActionAndRecipientAndCannotOverrideMissingScope() = runTest {
        val create = McpAccessRule("files.create", "nas", Allow, "Network", "/archive")
        val overwrite = create.copy(action = "files.overwrite", decision = Ask)
        val share = create.copy(action = "files.share", recipient = "phone")
        val client = principal(create, overwrite, share)
        val path = "/archive/data.txt"
        assertEquals(Allow, client.decide("files.create", "nas", "Network", path))
        assertEquals(Ask, client.decide("files.overwrite", "nas", "Network", path))
        assertEquals(Deny, client.decide("files.append", "nas", "Network", path))
        assertEquals(Allow, client.decide("files.share", "nas", "Network", path, "phone"))
        assertEquals(Deny, client.decide("files.share", "nas", "Network", path, "other"))
        assertEquals(Deny, client.decide("files.share", "nas", "Network", path))
        val readOnly = client.copy(scopes = setOf(McpTokenScope.FilesRead))
        assertEquals(Deny, readOnly.decide("files.overwrite", "nas", "Network", path))
        assertFalse(share.copy(recipient = null).isValid())
    }

    @Test
    fun disallowSelfAuthorizationAndExpiredOrDisabledRules() = runTest {
        val connect = McpAccessRule("device.connect", "phone-1", Allow, expiresAt = 1000)
        val client = principal(connect)
        assertEquals(Allow, client.decide("device.connect", "phone-1", now = 999))
        assertEquals(Deny, client.decide("device.connect", "phone-1", now = 1000))
        assertEquals(Deny, client.decide("device.connect", "phone-2", now = 999))
        assertEquals(Deny, principal(connect.copy(enabled = false)).decide("device.connect", "phone-1", now = 999))
        for (action in listOf("mcp.grant", "approvals.approve", "tokens.create", "settings.mcp")) {
            val invalid = connect.copy(action = action)
            assertFalse(invalid.isValid())
            assertEquals(Deny, principal(invalid).decide(action, "phone-1", now = 999))
        }
    }
}
