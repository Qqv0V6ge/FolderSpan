package com.folderspan.sync.rules

import com.folderspan.ignore.SupportedIgnoreFileNames
import com.folderspan.ui.state.main.SyncConflictPolicy
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncScheduleType
import com.folderspan.ui.state.main.parseSyncFilterPatterns
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlin.io.encoding.Base64
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

enum class SyncRulePackageError {
    TooLarge, InvalidFormat, UnsupportedVersion, Integrity, Protected, Unsafe, UnsupportedSelection, UnsupportedReference,
}

class SyncRulePackageException(val error: SyncRulePackageError) : IllegalArgumentException(error.name)

/** Each origin has a separate reader. A failed signature never falls back to a personal package. */
object SyncRulePackage {
    const val MAX_BYTES = 1 shl 20
    private val json = Json { encodeDefaults = true }
    private val fields = setOf("format", "version", "origin", "protection", "sha256", "payload")
    private val credential = Regex(
        """(?:password|passwd|secret|token|authorization|api[_-]?key)\s*[:=]|bearer\s+|-----BEGIN .*PRIVATE KEY""",
        RegexOption.IGNORE_CASE,
    )

    fun validate(rule: SyncRule) {
        try {
            require(rule.name.isNotBlank() && rule.name.length <= 128 && rule.description.length <= 4096)
            val groups = rule.folderGroups
            require(groups.first().sources.firstOrNull()?.location == rule.source && groups.first().targets == rule.targets)
            require(groups.validFolderCounts())
            for (group in groups) {
                require(group.targets.distinct().size == group.targets.size)
                require(group.sources.map { it.location }.distinct().size == group.sources.size)
                for (source in group.sources) {
                    require(validSyncSubdirectory(source.subdirectory, group.sources.size > 1))
                    if (rule.groups.isNotEmpty()) require(source.location.split('/').none { it == "\$sourceName" || it == "\$targetDeviceName" })
                }
            }
            require(rule.includeRaw.length <= 8192 && rule.filterRaw.length <= 8192)
            require(rule.ignoreFileNames.size <= SupportedIgnoreFileNames.size)
            require(rule.ignoreFileNames.all { it in SupportedIgnoreFileNames })
            require(!rule.useIgnoreFiles || rule.ignoreFileNames.isNotEmpty())
            require(rule.retryCount in 0..5 && rule.parallelism in 1..8)
            require(rule.timeoutSeconds == 0 || rule.timeoutSeconds in 30..3600)
            require(rule.recycleRetentionDays in 1..365 && rule.deleteThreshold in 1..100_000)
            require(rule.mode != SyncMode.BackupThenClean || rule.conflictPolicy != SyncConflictPolicy.Replace)
            require(rule.intervalMinutes in 0..525_600)
            require(rule.scheduleType != SyncScheduleType.Interval || rule.intervalMinutes > 0)
            require(rule.scheduleTimeMinutes in 0..1439 && rule.scheduleWeekdays in 0..127)
            require(rule.scheduleType != SyncScheduleType.Weekly || rule.scheduleWeekdays != 0)
            SyncRuleVariables.validate(rule.variables, rule.locations)
            checkText(rule.name)
            checkText(rule.description)
            rule.variables.forEach {
                checkText(it.label)
                checkText(it.description)
                it.defaultPath?.let(::checkPath)
                it.overrides.values.forEach(::checkPath)
            }
            rule.locations.forEach(::checkPath)
            for (filter in listOf(rule.includeRaw, rule.filterRaw)) {
                checkText(filter, allowSlash = true)
                for (pattern in parseSyncFilterPatterns(filter)) {
                    require(':' !in pattern && pattern.split('/').none { it.isEmpty() || it == "." || it == ".." })
                }
            }
        } catch (_: IllegalArgumentException) {
            fail(SyncRulePackageError.Unsafe)
        }
    }

    private fun checkText(text: String, allowSlash: Boolean = false) {
        text.encodeToByteArray(throwOnInvalidSequence = true)
        require(!credential.containsMatchIn(text) && '\\' !in text && (allowSlash || '/' !in text))
        require(text.none { it.isISOControl() && it !in "\r\n\t" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' })
    }

    internal fun checkPath(path: String) {
        path.encodeToByteArray(throwOnInvalidSequence = true)
        require(!credential.containsMatchIn(path))
    }

    fun encode(rule: SyncRule): ByteArray {
        validate(rule)
        val payload = json.encodeToString(rule)
        val digest = payload.encodeToByteArray().sha256().hexLower
        val bytes = ("""{"format":"fsrule","version":1,"origin":"personal","protection":"none",""" +
            """"sha256":"$digest","payload":$payload}""").encodeToByteArray()
        if (bytes.size > MAX_BYTES) fail(SyncRulePackageError.TooLarge)
        return bytes
    }

    /** File and download adapters must stop reading after MAX_BYTES + 1. */
    fun decode(bytes: ByteArray): SyncRule {
        if (bytes.size > MAX_BYTES) fail(SyncRulePackageError.TooLarge)
        try {
            val (envelope, rawPayload) = inspectedEnvelope(bytes)
            require(envelope["format"] == JsonPrimitive("fsrule"))
            require("version" in envelope && "origin" in envelope && "protection" in envelope)
            if (envelope["version"] != JsonPrimitive(1)) fail(SyncRulePackageError.UnsupportedVersion)
            if (envelope["origin"] != JsonPrimitive("personal") || envelope["protection"] != JsonPrimitive("none")) {
                fail(SyncRulePackageError.Protected)
            }
            require(envelope.keys == fields)
            val digest = rawPayload.sha256().hexLower
            if (envelope["sha256"] != JsonPrimitive(digest)) fail(SyncRulePackageError.Integrity)
            val payload = envelope.getValue("payload") as JsonObject
            // v1 requires explicit policy fields and JSON types, including booleans and integers.
            return validatedRule(payload)
        } catch (error: SyncRulePackageException) {
            throw error
        } catch (_: Exception) {
            // Do not expose the input, deserializer excerpt or any private package bytes.
            fail(SyncRulePackageError.InvalidFormat)
        }
    }

    /** Structural checks only. The caller still has to verify origin, identity and signature. */
    fun inspectedEnvelope(bytes: ByteArray): Pair<JsonObject, ByteArray> {
        if (bytes.size > MAX_BYTES) fail(SyncRulePackageError.TooLarge)
        try {
            val input = bytes.decodeToString(throwOnInvalidSequence = true)
            val raw = EnvelopeReader(input).payload().encodeToByteArray()
            require(raw.isNotEmpty())
            return json.parseToJsonElement(input).jsonObject to raw
        } catch (_: Exception) {
            fail(SyncRulePackageError.InvalidFormat)
        }
    }

    fun validatedPayload(bytes: ByteArray): SyncRule {
        if (bytes.size > MAX_BYTES) fail(SyncRulePackageError.TooLarge)
        try {
            val raw = bytes.decodeToString(throwOnInvalidSequence = true)
            EnvelopeReader(raw).payload()
            return validatedRule(json.parseToJsonElement(raw).jsonObject)
        } catch (error: SyncRulePackageException) {
            throw error
        } catch (_: Exception) {
            fail(SyncRulePackageError.InvalidFormat)
        }
    }

    private fun validatedRule(payload: JsonObject): SyncRule {
        val rule = json.decodeFromJsonElement<SyncRule>(payload)
        require(json.encodeToJsonElement(rule) == payload)
        validate(rule)
        return rule
    }

    /** The trust root is supplied by the installed edition, never by the package. */
    suspend fun decodeMarket(
        bytes: ByteArray,
        verify: suspend (key: String, input: ByteArray, signature: ByteArray) -> Boolean,
    ): MarketPackage {
        if (bytes.size > MAX_BYTES) fail(SyncRulePackageError.TooLarge)
        try {
            val (header, raw) = inspectedEnvelope(bytes)
            val names = listOf("keyId", "ruleId", "snapshotId", "ruleVersion", "artifactId", "buyerBinding")
            require(header.keys == fields + names + "signature")
            fun string(key: String) = (header.getValue(key) as JsonPrimitive).also { require(it.isString) }.content
            require(string("format") == "fsrule" && header["version"] == JsonPrimitive(1))
            require(string("origin") == "market" && string("protection") == "none" && string("buyerBinding").isEmpty())
            val ids = names.map(::string)
            require(ids.take(5).all { it.length in 1..256 && it.all { c -> c in '!'..'~' } })
            val digest = raw.sha256().hexLower
            if (digest != string("sha256")) fail(SyncRulePackageError.Integrity)
            val signature = Base64.decode(string("signature"))
            require(signature.size == 64 && Base64.encode(signature) == string("signature"))
            val lines = listOf("FolderSpan/sync-rule-package/v1", "fsrule", "1", "market", "none") + ids + digest + ""
            if (!verify(ids[0], lines.joinToString("\n").encodeToByteArray() + raw, signature)) {
                fail(SyncRulePackageError.Integrity)
            }
            val payload = header.getValue("payload").jsonObject
            val rule = validatedRule(payload)
            return MarketPackage(rule, ids[1], ids[2], ids[3], ids[4])
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SyncRulePackageException) {
            throw error
        } catch (_: Exception) {
            fail(SyncRulePackageError.InvalidFormat)
        }
    }

    data class MarketPackage(val rule: SyncRule, val ruleId: String, val snapshotId: String, val version: String, val artifactId: String)

    private fun fail(error: SyncRulePackageError): Nothing = throw SyncRulePackageException(error)
}

/**
 * kotlinx.serialization loses duplicate keys and exact byte ranges in a JsonObject.
 * Check both and bound the nesting before its parser allocates the tree.
 */
private class EnvelopeReader(private val input: String) {
    private var index = 0
    private var nodes = 0
    private var body = ""

    fun payload(): String {
        whitespace()
        require(input[index] == '{')
        value(0)
        whitespace()
        require(index == input.length)
        return body
    }

    private fun value(depth: Int) {
        require(depth <= 8 && ++nodes <= 8192)
        when (input[index]) {
            '{' -> {
                index++
                whitespace()
                val seen = mutableSetOf<String>()
                if (input[index] != '}') {
                    do {
                        whitespace()
                        val key = string()
                        require(seen.add(key))
                        whitespace()
                        require(input[index++] == ':')
                        whitespace()
                        val start = index
                        value(depth + 1)
                        if (depth == 0 && key == "payload") body = input.substring(start, index)
                        whitespace()
                    } while (input[index++] == ',')
                    require(input[index - 1] == '}')
                } else index++
            }
            '[' -> {
                index++
                whitespace()
                if (input[index] != ']') {
                    do {
                        whitespace()
                        value(depth + 1)
                        whitespace()
                    } while (input[index++] == ',')
                    require(input[index - 1] == ']')
                } else index++
            }
            '"' -> string()
            else -> {
                val start = index
                while (index < input.length && input[index] !in ",}]\t\r\n ") index++
                val raw = input.substring(start, index)
                require(raw == "true" || raw == "false" || raw == "null" || raw.toIntOrNull()?.toString() == raw)
            }
        }
    }

    private fun string(): String {
        val start = index
        require(input[index++] == '"')
        while (index < input.length && input[index] != '"') {
            require(input[index] >= ' ')
            if (input[index++] == '\\') index++
        }
        require(index < input.length)
        val result = Json.decodeFromString<String>(input.substring(start, ++index))
        result.encodeToByteArray(throwOnInvalidSequence = true)
        return result
    }

    private fun whitespace() {
        while (index < input.length && input[index] in " \t\r\n") index++
    }
}
