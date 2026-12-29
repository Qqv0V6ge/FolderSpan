package com.folderspan.ui.screen.plugin

import com.folderspan.service.message.deviceMessageSha256
import com.folderspan.service.webui.WEB_UI_PLATFORM_PATH
import com.folderspan.service.webui.WebUiPlatformClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.uuid.Uuid

@Serializable
internal data class PluginHeadlessLimits(val maxRuntimeSeconds: Int, val maxPayloadBytes: Int, val maxConcurrent: Int,
    val maxQueue: Int? = null, val maxMemoryBytes: Int? = null, val maxCalls: Int? = null, val maxIoBytes: Int? = null,
) {
    fun valid() = maxRuntimeSeconds > 0 && maxPayloadBytes > 0 && maxConcurrent > 0
}

@Serializable
internal data class PluginHeadlessHost(
    val apiVersion: Int, val runnerReady: Boolean, val independentExecution: Boolean,
    val hostId: String, val evidenceKeySha256: String, val onlineAvailable: Boolean,
    val resources: PluginHeadlessLimits,
)

@Serializable
internal data class PluginHeadlessRequest(
    val hostId: String, val packagePath: String, val pluginId: String, val commandId: String,
    val payload: JsonObject, val read: Boolean, val write: Boolean, val networkHosts: List<String>,
    val trigger: String, val validSeconds: Int,
    val directory: String? = null, val at: Long? = null, val fileName: String? = null,
)

@Serializable
internal data class PluginHeadlessPlan(
    val planId: String, val planDigest: String, val expiresAt: Long,
    val hostId: String, val pluginId: String, val version: String, val packageDigest: String,
    val signerFingerprint: String, val commandId: String, val licensingMode: String,
    val scope: JsonObject, val limits: PluginHeadlessLimits, val status: String,
    val authorizedUntil: Long? = null,
)

@Serializable
internal data class PluginHeadlessRun(
    val runId: String, val pluginId: String, val commandId: String, val packageDigest: String,
    val trigger: String, val status: String, val progress: Double, val hasCheckpoint: Boolean,
    val headlessCompleted: Boolean, val updatedAt: Long, val resultDigest: String? = null,
    val reason: String? = null,
)

internal enum class PluginHeadlessAction(val route: String) {
    Stop("stop"), Disable("disable"), Revoke("revoke"), Logout("lease/logout")
}

private const val root = "$WEB_UI_PLATFORM_PATH/plugins/"
private val digest = Regex("[a-f0-9]{64}")
private val wire = Json { ignoreUnknownKeys = true }
private val hostContextFields = setOf("selection", "checkpoint", "interaction", "event")
internal fun pluginHeadlessPayloadAllowed(body: JsonObject) = body.keys.none(hostContextFields::contains)
private val states = setOf("scheduled", "queued", "running", "completed", "failed", "stopped", "disabled",
    "revoked", "needs_recheck", "expired")

private suspend fun webExchange(method: String, path: String, body: JsonObject?): JsonObject {
    val response = WebUiPlatformClient.exchange(
        method, path, body?.toString()?.encodeToByteArray(), if (body == null) null else "application/json",
    )
    return wire.parseToJsonElement(response.body.decodeToString(throwOnInvalidSequence = true)).jsonObject
}

/** This client and its unconsumed review belong to a single authenticated management connection. */
internal class PluginHeadlessClient(
    private val current: () -> Boolean,
    private val exchange: suspend (String, String, JsonObject?) -> JsonObject = ::webExchange,
    private val now: () -> Long = { Clock.System.now().epochSeconds },
) {
    private var host: PluginHeadlessHost? = null
    private var pending: PluginHeadlessPlan? = null
    private suspend fun call(route: String, body: JsonObject? = null): JsonObject {
        check(current())
        val result = exchange(if (body == null) "GET" else "POST", root + route, body)
        check(current())
        return result
    }

    suspend fun probe(): PluginHeadlessHost? {
        host = null
        pending = null
        // Public hosts, older hosts and disconnected sessions must never show an execution entry.
        val result = try {
            wire.decodeFromJsonElement<PluginHeadlessHost>(call("capabilities"))
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            return null
        }
        host = result.takeIf { it.apiVersion == 1 && it.runnerReady && it.independentExecution &&
            it.hostId.isNotBlank() && digest.matches(it.evidenceKeySha256) && it.resources.valid() }
        return host
    }

    fun discardPreview() { pending = null }

    suspend fun preview(request: PluginHeadlessRequest): PluginHeadlessPlan {
        val target = checkNotNull(host)
        pending = null
        require(request.hostId == target.hostId && request.validSeconds in 60..86400)
        require(request.networkHosts.size <= 32 && request.networkHosts.none { it.isBlank() || '*' in it })
        require(pluginHeadlessPayloadAllowed(request.payload))
        require(!request.read && !request.write && request.directory == null ||
            (request.read || request.write) && !request.directory.isNullOrBlank())
        when (request.trigger) {
            "manual" -> require(request.at == null && request.fileName == null)
            "timer" -> require(request.fileName == null && request.at != null && request.at > now() && request.at < now() + request.validSeconds)
            "file.created" -> require(request.at == null && request.read && !request.fileName.isNullOrBlank() &&
                request.fileName !in setOf(".", "..") && request.fileName.none { it == '/' || it == '\\' })
            else -> error("Unknown trigger")
        }
        val scope = wire.encodeToJsonElement(request).jsonObject
        require(scope.toString().encodeToByteArray().size <= target.resources.maxPayloadBytes)
        val plan = wire.decodeFromJsonElement<PluginHeadlessPlan>(call("plan", scope))
        // Serde includes nulls for absent optional values while the request omits them.
        val echoed = plan.scope.filterNot { (key, value) ->
            key in setOf("directory", "at", "fileName") && value == JsonNull
        }
        check(plan.hostId == target.hostId && plan.pluginId == request.pluginId && plan.commandId == request.commandId &&
            plan.status == "preview" && echoed == scope && plan.expiresAt > now() && plan.planId.isNotBlank() &&
            digest.matches(plan.planDigest) && digest.matches(plan.packageDigest) && plan.limits.valid() &&
            plan.signerFingerprint.isNotBlank() && plan.version.isNotBlank() && plan.licensingMode.isNotBlank())
        pending = plan
        return plan
    }

    /** Consume the preview before the first request. A lost response is reconciled via logs, never replayed. */
    suspend fun confirm(plan: PluginHeadlessPlan): String {
        check(plan === pending)
        pending = null
        check(now() < plan.expiresAt)
        val identity = buildJsonObject { put("planId", plan.planId); put("planDigest", plan.planDigest) }
        val confirmation = call("plan/confirm", identity).string("confirmation")
        check(now() < plan.expiresAt)
        val result = call("run", buildJsonObject {
            identity.forEach { (key, value) -> put(key, value) }
            put("confirmation", confirmation)
            put("requestId", Uuid.random().toString())
        })
        check(result.string("status") in states)
        return result.string("runId")
    }

    suspend fun logs(): List<PluginHeadlessRun> {
        checkNotNull(host)
        val runs = wire.decodeFromJsonElement<List<PluginHeadlessRun>>(call("logs").getValue("runs"))
        check(runs.all { it.runId.isNotBlank() && it.status in states && it.progress in 0.0..1.0 })
        return runs
    }

    suspend fun control(action: PluginHeadlessAction, runId: String?) {
        checkNotNull(host)
        pending = null
        require(if (action == PluginHeadlessAction.Logout) runId == null else !runId.isNullOrBlank())
        val result = call(action.route, buildJsonObject { runId?.let { put("runId", it) } })
        check(result["ok"] == JsonPrimitive(true))
    }

    suspend fun evidence(run: PluginHeadlessRun): String {
        val target = checkNotNull(host)
        check(run.status == "completed" && run.headlessCompleted)
        val envelope = call("evidence", buildJsonObject { put("runId", run.runId) })
        check(envelope.keys == setOf("format","publicKey","payload","signature") &&
            envelope.string("format") == "folderspan-headless-evidence-v1" && envelope.toString().encodeToByteArray().size <= 8192)
        val publicKey = Base64.decode(envelope.string("publicKey"))
        check(publicKey.size == 32 && publicKey.deviceMessageSha256() == target.evidenceKeySha256)
        check(Base64.decode(envelope.string("signature")).size == 64)
        val payload = Base64.decode(envelope.string("payload")).decodeToString(throwOnInvalidSequence = true)
        check(payload.count { it == ':' } == 5 && wire.parseToJsonElement(payload) == buildJsonObject {
            put("kind","headless-completed")
            put("runId",run.runId)
            put("pluginId",run.pluginId)
            put("commandId",run.commandId)
            put("artifactSha256",run.packageDigest)
        })
        // Studio independently verifies the signature against the exact release bytes.
        return envelope.toString()
    }
}

private fun JsonObject.string(key: String): String =
    getValue(key).jsonPrimitive.let { check(it.isString && it.content.isNotBlank()); it.content }
