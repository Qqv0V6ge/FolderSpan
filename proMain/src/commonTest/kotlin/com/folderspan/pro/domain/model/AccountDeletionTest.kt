package com.folderspan.pro.domain.model

import kotlinx.serialization.json.*
import kotlin.test.*

class AccountDeletionTest {
    @Test fun initialActiveAndEveryPhaseUseTheBackendProjection() {
        val initial = fixture("active", 0)
        assertEquals(AccountPhase.Active, parseAccountDeletionState(initial).phase)
        assertNull(parseAccountDeletionState(initial).requestId)
        listOf("preparing", "cooling_off", "withdrawing", "pending_deletion", "deleting", "deleted").forEach { phase ->
            assertEquals(phase, Json.encodeToJsonElement(parseAccountDeletionState(fixture(phase))).jsonObject["phase"]?.jsonPrimitive?.content)
        }
        listOf("withdrawn", "blocked", "failed").forEach { status ->
            val active = JsonObject(fixture("active").jsonObject + ("status" to JsonPrimitive(status)))
            assertEquals(status, parseAccountDeletionState(active).status)
        }
        assertEquals("completed", parseAccountDeletionState(JsonObject(fixture("deleted").jsonObject + ("status" to JsonPrimitive("completed")))).status)
    }

    @Test fun incompleteOrUnknownContractsNeverBecomeActiveOrEligible() {
        val valid = fixture("cooling_off").jsonObject
        listOf("revision", "phase", "contractVersion", "blockers", "requestId", "acceptedAt", "coolingOffEndsAt").forEach { missing ->
            assertFails(missing) { parseAccountDeletionState(JsonObject(valid - missing)) }
        }
        assertFails { parseAccountDeletionState(JsonObject(valid + ("contractVersion" to JsonPrimitive("account-deletion.v2")))) }
        assertFails { parseAccountDeletionState(JsonObject(valid + ("phase" to JsonPrimitive("future")))) }
        val eligibility = buildJsonObject { put("canApply", true); put("contractVersion", ACCOUNT_DELETION_CONTRACT); put("ruleSetDigest", "a".repeat(64)); put("blockers", JsonArray(emptyList())) }
        assertTrue(parseAccountDeletionEligibility(eligibility).canApply)
        assertFails { parseAccountDeletionEligibility(JsonObject(eligibility - "blockers")) }
        assertFails { parseAccountDeletionEligibility(JsonObject(eligibility - "canApply")) }
    }

    @Test fun passwordByteLimitPreservesExactBytesAndRequestDoesNotPrintPassword() {
        assertTrue(validDeletionPassword("密".repeat(24)))
        assertFalse(validDeletionPassword("密".repeat(24) + "a"))
        assertFalse(validDeletionPassword(""))
        val request = AccountDeletionApplyRequest(ID, " password 密 ", true)
        assertTrue(request.isValid())
        assertFalse(request.toString().contains(request.password))
        assertFalse(validAccountOperationId("00000000-0000-0000-0000-000000000000"))
        assertFalse(validAccountOperationId(ID.uppercase()))
    }

    companion object {
        const val ID = "abcdefab-1111-4111-8111-111111111111"
        fun fixture(phase: String, revision: Long = 4): JsonElement = buildJsonObject {
            put("phase", phase); put("revision", revision); put("contractVersion", ACCOUNT_DELETION_CONTRACT)
            put("ruleSetDigest", "a".repeat(64)); put("blockers", JsonArray(emptyList()))
            if (revision > 0) {
                put("requestId", ID); put("status", if (phase == "active") "withdrawn" else phase)
                put("acceptedAt", "2026-10-20T00:00:00Z"); put("coolingOffEndsAt", "2026-11-04T00:00:00Z")
            }
        }
    }
}
