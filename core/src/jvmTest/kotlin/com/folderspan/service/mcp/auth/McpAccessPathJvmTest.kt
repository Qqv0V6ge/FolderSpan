package com.folderspan.service.mcp.auth

import com.folderspan.service.mcp.auth.McpAccessDecision.Allow
import com.folderspan.service.mcp.auth.McpAccessDecision.Deny
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class McpAccessPathJvmTest {
    @Test
    fun localAuthorizationRejectsLinksAndProtectedFilesystems() = runTest {
        val root = Files.createTempDirectory("mcp-policy").toRealPath()
        val allowed = Files.createDirectory(root.resolve("allowed"))
        val outside = Files.createDirectory(root.resolve("outside"))
        val alias = allowed.resolve("alias")
        try {
            val policy = McpAccessPolicy(listOf(McpAccessRule("files.create", "", Allow, "Local", allowed.toString())))
            val client = McpTokenPrincipal("id", "Test", setOf(McpTokenScope.FilesWrite), policy)
            assertEquals(Allow, client.decide("files.create", "", "Local", allowed.resolve("new").toString()))
            assertEquals(Deny, client.decide("files.create", "", "Local", outside.resolve("new").toString()))
            if (java.io.File.separator == "/") {
                Files.createSymbolicLink(alias, outside)
                assertEquals(Deny, client.decide("files.create", "", "Local", alias.resolve("new").toString()))
                val ask = client.copy(policy = McpAccessPolicy(policy.rules.map { it.copy(decision = McpAccessDecision.Ask) }))
                assertEquals(Deny, ask.decide("files.create", "", "Local", alias.resolve("new").toString()))
                assertEquals(McpAccessDecision.Ask, ask.decide("files.create", "", "Local", allowed.resolve("new").toString()))
                val all = client.copy(policy = McpAccessPolicy(listOf(McpAccessRule("files.create", "", Allow, "Local", "/"))))
                assertEquals(Deny, all.decide("files.create", "", "Local", "/proc/self/status"))
            }
        } finally {
            Files.deleteIfExists(alias)
            Files.deleteIfExists(allowed)
            Files.deleteIfExists(outside)
            Files.deleteIfExists(root)
        }
    }
}
