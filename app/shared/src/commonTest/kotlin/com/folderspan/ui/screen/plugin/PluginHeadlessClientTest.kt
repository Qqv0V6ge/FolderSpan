package com.folderspan.ui.screen.plugin

import com.folderspan.service.message.deviceMessageSha256
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlin.uuid.Uuid

class PluginHeadlessClientTest {
    private val release = "a".repeat(64)
    private val hash = "b".repeat(64)
    private val key = ByteArray(32) { it.toByte() }
    private val limits = PluginHeadlessLimits(300,65536,2)
    private val capabilities = PluginHeadlessHost(1,true,true,"host",key.deviceMessageSha256(),false,limits)
    private val request = PluginHeadlessRequest("host","/plugins/sample.fsplugin","org.example.sample","inspect",
        JsonObject(emptyMap()),false,false,emptyList(),"manual",3600)
    private val run = PluginHeadlessRun("00000000-0000-4000-8000-000000000001",request.pluginId,request.commandId,
        release,"manual","completed",1.0,false,true,110)

    private inner class Relay {
        var connected = true
        var now = 100L
        var host = capabilities
        var alter: (PluginHeadlessPlan) -> PluginHeadlessPlan = { it }
        var after: (String) -> Unit = {}
        var evidenceDigest = release
        val calls = mutableListOf<Pair<String,JsonObject?>>()
        val client = PluginHeadlessClient({ connected }, ::exchange, { now })

        private suspend fun exchange(method: String, path: String, body: JsonObject?): JsonObject {
            val root = "/api/web-ui/platform/plugins/"
            assertTrue(path.startsWith(root))
            val route = path.removePrefix(root)
            assertEquals(if (route == "logs" || route == "capabilities") "GET" else "POST", method)
            assertEquals(method == "GET",body == null)
            calls += route to body
            val result = when (route) {
                "capabilities" -> Json.encodeToJsonElement(host).jsonObject
                "plan" -> {
                    val scope = buildJsonObject {
                        listOf("at","directory","fileName").forEach { put(it, JsonNull) }
                        body!!.forEach { (key,value) -> put(key,value) }
                    }
                    val plan = PluginHeadlessPlan("preview",hash,200,"host",request.pluginId,"1.2.3",release,hash,
                        request.commandId,"standalone",scope,limits,"preview")
                    Json.encodeToJsonElement(alter(plan)).jsonObject
                }
                "plan/confirm" -> buildJsonObject { put("confirmation","once") }
                "run" -> buildJsonObject { put("runId",run.runId); put("status","queued") }
                "logs" -> buildJsonObject { put("runs",Json.encodeToJsonElement(listOf(run))) }
                "stop","disable","revoke","lease/logout" -> buildJsonObject { put("ok",true) }
                "evidence" -> buildJsonObject {
                    val payload = buildJsonObject {
                        put("kind","headless-completed")
                        put("runId",run.runId)
                        put("pluginId",run.pluginId)
                        put("commandId",run.commandId)
                        put("artifactSha256",evidenceDigest)
                    }
                    put("format","folderspan-headless-evidence-v1")
                    put("publicKey",Base64.encode(key))
                    put("payload",Base64.encode(payload.toString().encodeToByteArray()))
                    put("signature",Base64.encode(ByteArray(64)))
                }
                else -> error("Unexpected route")
            }
            after(route)
            return result
        }
    }

    @Test fun unsupportedOrStaleConnectionNeverActivates() = runTest {
        for (host in listOf(capabilities.copy(apiVersion=2),capabilities.copy(runnerReady=false),
            capabilities.copy(independentExecution=false),capabilities.copy(evidenceKeySha256=""))) {
            val relay = Relay()
            relay.host = host
            assertNull(relay.client.probe())
            assertFails { relay.client.preview(request) }
            assertEquals(listOf("capabilities"),relay.calls.map { it.first })
        }
        assertNull(PluginHeadlessClient({ true }, { _,_,_ -> error("404") }).probe())
        val relay = Relay()
        relay.after = { relay.connected = false }
        assertNull(relay.client.probe())
        assertFails { relay.client.logs() }
        assertEquals(1,relay.calls.size)
    }

    @Test fun approvalIsSeparateBoundAndSingleUse() = runTest {
        val relay = Relay()
        assertEquals(capabilities,relay.client.probe())
        val plan = relay.client.preview(request)
        assertEquals(listOf("capabilities","plan"),relay.calls.map { it.first })
        assertEquals(setOf("hostId","packagePath","pluginId","commandId","payload","read","write","networkHosts",
            "trigger","validSeconds"),relay.calls.last().second!!.keys)
        assertFails { relay.client.confirm(plan.copy(planDigest=release)) }
        assertEquals(run.runId,relay.client.confirm(plan))
        val identity = buildJsonObject { put("planId","preview"); put("planDigest",hash) }
        assertEquals(identity,relay.calls[2].second)
        val submit = relay.calls[3].second!!
        assertEquals(identity.keys + setOf("confirmation","requestId"),submit.keys)
        assertEquals("once",submit.getValue("confirmation").jsonPrimitive.content)
        Uuid.parse(submit.getValue("requestId").jsonPrimitive.content)
        assertFails { relay.client.confirm(plan) }
        assertEquals(4,relay.calls.size)
    }

    @Test fun onlyHostMaySupplyTopLevelExecutionContext() = runTest {
        val relay = Relay()
        relay.client.probe()
        for (name in listOf("selection", "checkpoint", "interaction", "event")) {
            val body = buildJsonObject { put(name, JsonNull) }
            assertFalse(pluginHeadlessPayloadAllowed(body))
            assertFails { relay.client.preview(request.copy(payload = body)) }
        }
        assertEquals(1,relay.calls.size)
        val nested = buildJsonObject { putJsonObject("data") { put("event", "note") } }
        assertTrue(pluginHeadlessPayloadAllowed(nested))
        relay.client.preview(request.copy(payload = nested))
    }

    @Test fun dismissedReviewCannotBeSubmitted() = runTest {
        val relay = Relay()
        relay.client.probe()
        val preview = relay.client.preview(request)
        relay.client.discardPreview()
        assertFails { relay.client.confirm(preview) }
        assertEquals(2,relay.calls.size)
    }

    @Test fun alteredScopeExpiredPlanAndChangedSessionFailClosed() = runTest {
        val relay = Relay()
        relay.client.probe()
        relay.alter = { it.copy(scope=JsonObject(it.scope + ("write" to JsonPrimitive(true)))) }
        assertFails { relay.client.preview(request) }
        relay.alter = { it.copy(hostId="other") }
        assertFails { relay.client.preview(request) }
        relay.alter = { it }
        val old = relay.client.preview(request)
        relay.now = 200
        assertFails { relay.client.confirm(old) }
        assertFalse(relay.calls.any { it.first == "plan/confirm" })
        relay.now = 110
        val plan = relay.client.preview(request)
        relay.after = { if (it == "plan/confirm") relay.connected = false }
        assertFails { relay.client.confirm(plan) }
        assertFalse(relay.calls.any { it.first == "run" })
    }

    @Test fun unknownResultCanOnlyBeRecheckedWithoutResubmission() = runTest {
        val relay = Relay()
        relay.client.probe()
        val plan = relay.client.preview(request)
        relay.after = { if (it == "run") error("lost reply") }
        assertFails { relay.client.confirm(plan) }
        assertFails { relay.client.confirm(plan) }
        assertEquals(listOf(run),relay.client.logs())
        assertEquals(1,relay.calls.count { it.first == "run" })
    }

    @Test fun triggerScopeControlAndProofStayOnHost() = runTest {
        val relay = Relay()
        relay.client.probe()
        val watch = request.copy(trigger="file.created",directory="/docs",read=true,fileName="report.txt")
        for (invalid in listOf(watch.copy(read=false),watch.copy(fileName="../report.txt"),request.copy(write=true),
            request.copy(trigger="timer",at=100),request.copy(validSeconds=59),request.copy(trigger="timer",at=3700),
            request.copy(networkHosts=listOf("*.example.com")),request.copy(payload=buildJsonObject { put("checkpoint",1) }))) {
            assertFails { relay.client.preview(invalid) }
        }
        assertEquals(1,relay.calls.size)
        relay.client.preview(watch)
        assertEquals("report.txt",relay.calls.last().second!!["fileName"]?.jsonPrimitive?.content)
        relay.client.preview(request.copy(trigger="timer",at=101))
        assertEquals(101L,relay.calls.last().second!!["at"]?.jsonPrimitive?.long)
        for (action in PluginHeadlessAction.entries) {
            val logout = action == PluginHeadlessAction.Logout
            relay.client.control(action,if (logout) null else run.runId)
            assertEquals(action.route,relay.calls.last().first)
            assertEquals(if (logout) emptySet() else setOf("runId"),relay.calls.last().second!!.keys)
        }
        assertFails { relay.client.evidence(run.copy(headlessCompleted=false)) }
        assertFails { relay.client.evidence(run.copy(status="queued")) }
        val exported = Json.parseToJsonElement(relay.client.evidence(run)).jsonObject
        assertEquals(setOf("format","publicKey","payload","signature"),exported.keys)
        assertEquals(setOf("runId"),relay.calls.last().second!!.keys)
        relay.evidenceDigest = hash
        assertFails { relay.client.evidence(run) }
    }
}
