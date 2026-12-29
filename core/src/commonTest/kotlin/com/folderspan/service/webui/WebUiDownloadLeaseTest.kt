package com.folderspan.service.webui

import com.folderspan.ui.state.file.McpDownloadLease
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebUiDownloadLeaseTest {
    private val json = WebUiPlatformClient.json
    private val lease = McpDownloadLease(
        "a".repeat(64), 7L, "b".repeat(32), 1_800_000_000_000L, "https://files.test:443", false,
    )
    private val target = WebUiDownloadTarget(WebUiDownloadEndpoint("local"), "/reports", "june.zip")
    private val request = WebUiDownloadAdmission(
        lease.leaseId, target, WebUiDownloadSource("https://files.test/report?signature=private"), false,
    )

    @Test
    fun admissionIsOptInAndRefreshCannotChangeOriginOrDestination() {
        fun fields(input: WebUiDownloadAdmission) =
            json.parseToJsonElement(json.encodeToString(WebUiDownloadAdmission.serializer(), input)).jsonObject
        assertFalse("mcpLease" in fields(request))
        val delegated = fields(request.copy(mcpLease = lease))
        assertEquals(setOf("owner", "generation", "leaseId", "expiresAt", "boundOrigin", "allowOverwrite"),
            delegated.getValue("mcpLease").jsonObject.keys)
        val revoked = DownloadLeaseUpdate(lease.leaseId, lease.owner, lease.generation, 0)
        assertEquals(setOf("leaseId", "owner", "generation", "expiresAt"),
            json.parseToJsonElement(json.encodeToString(DownloadLeaseUpdate.serializer(), revoked)).jsonObject.keys)
        val capability = json.decodeFromString<WebUiDownloadCapability>("""{"version":1,"destinations":["local"]}""")
        assertEquals(0, capability.mcpLeaseVersion)
        assertEquals(1, json.decodeFromString<WebUiDownloadCapability>("""{"version":1,"mcpLeaseVersion":1}""").mcpLeaseVersion)
    }

    @Test
    fun receiptMustBindSameLeaseAndDirectoryEvenIfKeepBothChangedTheName() {
        val input = request.copy(mcpLease = lease)
        val committed = WebUiDownloadStatus(
            "c".repeat(32), target.copy(fileName = "june (1).zip"), WebUiDownloadProgress("completed"),
            mcpLeaseId = lease.leaseId, mcpLease = lease,
        )
        val wire = json.encodeToString(WebUiDownloadStatus.serializer(), committed)
        assertFalse(wire.contains("signature"))
        assertTrue(json.decodeFromString<WebUiDownloadStatus>(wire).acknowledges(input))
        assertTrue(committed.copy(mcpLease = lease.copy(expiresAt = lease.expiresAt - 1)).acknowledges(input))
        assertFalse(committed.copy(mcpLease = lease.copy(expiresAt = 0)).acknowledges(input))
        assertFalse(committed.copy(mcpLease = lease.copy(allowOverwrite = true)).acknowledges(input))
        assertFalse(committed.copy(mcpLease = null).acknowledges(input))
        assertFalse(committed.copy(mcpLeaseId = "d".repeat(32)).acknowledges(input))
        assertFalse(committed.copy(mcpLease = lease.copy(generation = 8)).acknowledges(input))
        assertFalse(committed.copy(target = target.copy(directory = "/elsewhere")).acknowledges(input))
        assertFalse(committed.copy(target = target.copy(endpoint = WebUiDownloadEndpoint("device", "new"))).acknowledges(input))
    }
}
