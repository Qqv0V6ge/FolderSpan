package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncConflictPolicy
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncScheduleType
import korlibs.crypto.sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncRulePackageTest {
    private val sample = SyncRule(
        name = "Photo backup",
        source = "\$photos",
        targets = listOf("\$backup/\$deviceName/Photos"),
        scheduleType = SyncScheduleType.Daily,
    )
    private val digest = "db27d37374e903dc2cfa63f1eed08deba0510cdb27736bc732d65dcd21adab14"
    private val encoded = SyncRulePackage.encode(sample).decodeToString()
    private val payload = encoded.substringAfter("\"payload\":").dropLast(1)

    @Test
    fun commonPhotoFixtureAndRawPayloadBytes() {
        assertTrue(encoded.contains("\"sha256\":\"$digest\""))
        assertFalse(encoded.contains("enabled"))
        assertEquals(sample, decode(encoded))
        val formatted = payload.replaceFirst("{", "{ \n ")
        assertEquals(sample, decode(withPayload(formatted)))
        reject(encoded.replace(payload, formatted), SyncRulePackageError.Integrity)
        val unicode = sample.copy(name = "相册 📸", source = "\$photos/旅行")
        assertEquals(unicode, SyncRulePackage.decode(SyncRulePackage.encode(unicode)))
    }

    @Test
    fun rejectsTruncationMalformedBytesDuplicateKeysInvalidTypesAndOversizedInput() {
        reject(encoded.take(10))
        reject(encoded.dropLast(1))
        reject("$encoded{}")
        reject(encoded.replace("\"version\":1", "\"version\":2,\"\\u0076ersion\":1"))
        reject(withPayload(payload.replace("\"backup\":false", "\"backup\":true,\"backup\":false")))
        reject(withPayload(payload.replace("\"backup\":false", "\"sourceRef\":\"private\",\"backup\":false")))
        reject(withPayload(payload.replace("\"backup\":false", "\"backup\":\"false\"")))
        reject(withPayload(payload.replace("\"parallelism\":1", "\"parallelism\":01")))
        reject(withPayload(payload.replace("Photo backup", "\\ud800")))
        reject(withPayload("[".repeat(1000) + "]".repeat(1000)))
        reject(withPayload("[" + "0,".repeat(8192) + "0]"))
        reject(encoded.replace("\"origin\":", "\"unknown\":1,\"origin\":"))
        reject(encoded.replace("\"version\":1", "\"version\":2"), SyncRulePackageError.UnsupportedVersion)
        reject(encoded.replace(digest, "0".repeat(64)), SyncRulePackageError.Integrity)
        reject(byteArrayOf(0xc0.toByte(), 0x80.toByte()))
        reject(ByteArray(SyncRulePackage.MAX_BYTES + 1), SyncRulePackageError.TooLarge)
        assertEquals(sample, decode(encoded.padEnd(SyncRulePackage.MAX_BYTES)))
    }

    @Test
    fun marketAndProtectedOriginsAreNeverDowngraded() {
        reject(encoded.replace("personal", "market"), SyncRulePackageError.Protected)
        reject(encoded.replace("none", "paid"), SyncRulePackageError.Protected)
        reject(encoded.replace("\"origin\":", "\"signature\":\"forged\",\"origin\":"))
        reject(encoded.replace("\"protection\":\"none\",", ""))
    }

    @Test
    fun validatesUntrustedContentEvenWhenDigestMatches() {
        reject(withPayload(payload.replace("Photo backup", "/private/file")), SyncRulePackageError.Unsafe)
        val unsafe = listOf(
            sample.copy(description = "File C:\\Users\\private"),
            sample.copy(description = "token=private"),
            sample.copy(filterRaw = "*.jpg; /home/private"),
            sample.copy(ignoreFileNames = listOf("secret.txt")),
            sample.copy(includeRaw = "../private"),
            sample.copy(source = "\$photos/../private"),
            sample.copy(targets = emptyList()),
            sample.copy(targets = listOf("\$backup", "\$backup")),
            sample.copy(variables = listOf(SyncRuleVariable("work", label = "https://private"))),
            sample.copy(variables = listOf(SyncRuleVariable("work", defaultPath = "/private"))),
            sample.copy(scheduleType = SyncScheduleType.Weekly, scheduleWeekdays = 0),
            sample.copy(mode = SyncMode.BackupThenClean, conflictPolicy = SyncConflictPolicy.Replace),
            sample.copy(retryCount = 10),
            sample.copy(deleteThreshold = 0),
        )
        unsafe.forEach {
            assertEquals(SyncRulePackageError.Unsafe, assertFailsWith<SyncRulePackageException> {
                SyncRulePackage.encode(it)
            }.error)
        }
    }

    private fun withPayload(body: String): String =
        encoded.replace(payload, body).replace(digest, body.encodeToByteArray().sha256().hexLower)

    private fun decode(text: String): SyncRule = SyncRulePackage.decode(text.encodeToByteArray())

    private fun reject(text: String, error: SyncRulePackageError = SyncRulePackageError.InvalidFormat) =
        reject(text.encodeToByteArray(), error)

    private fun reject(bytes: ByteArray, error: SyncRulePackageError = SyncRulePackageError.InvalidFormat) {
        val cause = assertFailsWith<SyncRulePackageException> { SyncRulePackage.decode(bytes) }
        assertEquals(error, cause.error)
        assertEquals(error.name, cause.message)
    }
}
