package com.folderspan

import com.folderspan.plugin.*
import com.folderspan.runtime.installRuntimeShutdownHook
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

private const val CLI_PLUGIN = "org.example.online"
private const val CLI_PEER = "org.example.peer"
private const val PRIVATE_FAILURE = "SIMULATED-PRIVATE-KEY another buyer refunded internal.Stack.frame"

class DesktopPluginCliProcessTest {
    @Test fun coldDenialIsExplicitAndDoesNotStartAuthorCode() = withFixture("cold") { child, dir ->
        child.finish(3)
        val records = child.records()
        assertEquals(listOf("purchase_required"), records.map { it["reasonCode"]?.jsonPrimitive?.content })
        assertEquals(PluginAuthorizationException(PluginLicenseFailure.PURCHASE_REQUIRED).message, records.last()["message"]!!.jsonPrimitive.content)
        assertEquals(0, dir.metrics()["starts"]!!.jsonPrimitive.int)
        assertEquals(0, dir.metrics()["peerStarts"]!!.jsonPrimitive.int)
    }

    @Test fun liveRefundStopsRealEngineWithinFiveSecondsAndRetainsCompletedWork() = liveFailure("refund", "refunded")
    @Test fun accountSwitchHidesPreviousBuyersRefundAndStopsWithinFiveSeconds() = liveFailure("account", "account_required")

    private fun liveFailure(mode: String, reason: String) = withFixture(mode) { child, dir ->
        child.awaitRecord { it["phase"]?.jsonPrimitive?.content == "running" }
        waitFor { dir.resolve("completed.txt").exists() }
        val start = System.nanoTime()
        dir.resolve("change").writeText("change")
        child.finish(3)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        assertTrue(elapsed <= 5_000, "$mode 停用耗时 $elapsed ms")
        val records = child.records()
        assertEquals(reason, records.last()["reasonCode"]!!.jsonPrimitive.content)
        assertEquals("blocked", records.last()["phase"]!!.jsonPrimitive.content)
        if (mode == "account") assertFalse(child.lines.joinToString().contains("退款"))
        val metrics = dir.metrics()
        assertEquals(1, metrics["starts"]!!.jsonPrimitive.int)
        assertEquals(0, metrics["peerStarts"]!!.jsonPrimitive.int)
        assertEquals(1, metrics["closed"]!!.jsonPrimitive.int)
        assertTrue(metrics["ticks"]!!.jsonPrimitive.int > 0)
        assertTrue(dir.resolve("completed.txt").readText() == "completed-before-revocation")
        dir.resolve("parent-result.json").writeText(buildJsonObject { put("stopElapsedMillis", elapsed); put("reasonCode", reason) }.toString())
    }

    @Test fun engineExceptionIsSanitizedAndDisabledPluginHasActionableDiagnostic() {
        withFixture("crash") { child, dir ->
            child.finish(1)
            val record = child.records().last()
            assertEquals("crashed", record["phase"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, record["reasonCode"])
            assertTrue(record["message"]!!.jsonPrimitive.content.contains("插件执行"))
            assertFalse(child.lines.joinToString().contains(PRIVATE_FAILURE))
            assertTrue(dir.metrics()["internalFailureRetained"]!!.jsonPrimitive.boolean)
        }
        withFixture("disabled") { child, dir ->
            child.finish(1)
            assertTrue(child.lines.joinToString().contains("启用状态与权限"))
            assertFalse(child.lines.joinToString().contains("尚未购买"))
            assertEquals(0, dir.metrics()["starts"]!!.jsonPrimitive.int)
        }
    }

    @Test fun terminationClosesRealEngineAndRetainsCompletedWork() = verifyShutdown("shutdown")

    @Test fun sigtermClosesRealEngineAndRetainsCompletedWork() {
        // Windows Process.destroy() forcibly terminates the JVM without running shutdown hooks.
        org.junit.Assume.assumeTrue("SIGTERM requires a Unix process", File.separatorChar != '\\')
        verifyShutdown("signal")
    }

    private fun verifyShutdown(mode: String) = withFixture(mode) { child, dir ->
        child.awaitRecord { it["phase"]?.jsonPrimitive?.content == "running" }
        waitFor { dir.resolve("completed.txt").exists() }
        if (mode == "signal") {
            child.process.destroy()
            child.finish(143)
        } else {
            child.process.outputStream.bufferedWriter().use { it.write("shutdown\n") }
            child.finish(0)
        }
        assertEquals(1, dir.metrics()["closed"]!!.jsonPrimitive.int)
        assertEquals(0, dir.metrics()["peerStarts"]!!.jsonPrimitive.int)
        assertTrue(dir.resolve("completed.txt").exists())
    }

    private fun withFixture(mode: String, body: (CliChild, File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("folderspan-cli-$mode-").toFile()
        val process = startCliProcess(dir, "com.folderspan.DesktopPluginCliFixtureProcess", listOf(mode, dir.absolutePath))
        CliChild(process).use { child ->
            try { body(child, dir) } catch (failure: Throwable) {
                dir.resolve("failed-stdout.log").writeText(child.lines.joinToString("\n"))
                throw AssertionError("${failure.message}; fixture=${dir.absolutePath}; output=${child.lines.joinToString()}", failure)
            }
            val records = child.lines.filter { it.startsWith("{") }.map { Json.parseToJsonElement(it).jsonObject }
            records.forEach { assertEquals(setOf("pluginId", "phase", "reasonCode", "message"), it.keys) }
            assertEquals(records.distinct(), records, "公共状态相同不得重复输出")
            assertFalse(child.lines.joinToString().contains("SIMULATED-PRIVATE-KEY"))
            assertFalse(child.lines.joinToString().contains("Exception"))
            val metrics = dir.metrics()
            assertTrue(metrics["headless"]!!.jsonPrimitive.boolean)
            assertEquals(0, metrics["windows"]!!.jsonPrimitive.int)
            assertTrue(metrics["displayAbsent"]!!.jsonPrimitive.boolean)
            val evidence = File(System.getProperty("java.io.tmpdir"), "paid-plugin-desktop-cli-20261105/process-$mode")
            evidence.mkdirs()
            evidence.resolve("stdout.log").writeText(child.lines.joinToString("\n", postfix = "\n"))
            evidence.resolve("metrics.json").writeText(dir.resolve("metrics.json").readText())
            if (dir.resolve("parent-result.json").exists()) evidence.resolve("parent-result.json").writeText(dir.resolve("parent-result.json").readText())
            evidence.resolve("process.json").writeText(buildJsonObject { put("pid", process.pid()); put("exitCode", process.exitValue()); put("profile", dir.absolutePath); put("alive", process.isAlive) }.toString())
        }
    }
}

private class CliChild(val process: Process) : AutoCloseable {
    val lines = CopyOnWriteArrayList<String>()
    private val reader = Thread { process.inputStream.bufferedReader().useLines { source -> source.forEach(lines::add) } }.apply { isDaemon = true; start() }
    fun records(): List<JsonObject> = lines.filter { it.startsWith("{") }.map { Json.parseToJsonElement(it).jsonObject }
    fun awaitRecord(predicate: (JsonObject) -> Boolean) { waitFor { records().any(predicate) || !process.isAlive }; assertTrue(records().any(predicate), lines.joinToString("\n")) }
    fun finish(code: Int) { assertTrue(process.waitFor(25, TimeUnit.SECONDS), "子进程未退出: ${lines.joinToString()}"); reader.join(2_000); assertEquals(code, process.exitValue(), lines.joinToString("\n")) }
    override fun close() { if (process.isAlive) { process.destroy(); if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS) } }; reader.join(2_000); assertFalse(process.isAlive) }
}
private fun File.metrics(): JsonObject = Json.parseToJsonElement(resolve("metrics.json").readText()).jsonObject
private fun waitFor(test: () -> Boolean) { val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12); while (!test() && System.nanoTime() < until) Thread.sleep(20); assertTrue(test(), "等待条件超时") }

/** 仅测试源码提供隔离账号授权；正式 MainKt 和 CLI 参数均无测试开关。 */
object DesktopPluginCliFixtureProcess {
    @JvmStatic fun main(args: Array<String>) {
        val mode = args[0]
        val dir = File(args[1])
        desktopMain(arrayOf("plugin", "run", CLI_PLUGIN)) { command ->
            runDesktopPluginCliIfRequested(command) { id, output, error -> coroutineScope {
                val owner = checkNotNull(currentCoroutineContext()[Job])
                val hook = Thread { runBlocking { owner.cancelAndJoin() } }
                Runtime.getRuntime().addShutdownHook(hook)
                if (mode == "shutdown") {
                    kotlin.concurrent.thread(isDaemon = true, name = "fixture-shutdown") {
                        if (System.`in`.bufferedReader().readLine() == "shutdown") kotlin.system.exitProcess(0)
                    }
                }
                val counts = Metrics()
                val fixture = paidPackage("import {storage} from '@folderspan/sdk'; setInterval(() => { void storage.set('tick', true); }, 20);")
                val authority = FixtureAuthority(dir, mode, fixture.key)
                lateinit var manager: PluginRuntimeManager
                val repository = PluginRepository(MemoryStore(), { true }, { manager.stop(it) }, onlineAuthorization = authority, trustedPlatformKeys = { fixture.trusted })
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                manager = PluginRuntimeManager(repository, scope, { plugin, method, _ ->
                    if (plugin == CLI_PLUGIN && method == "storage.set") {
                        counts.ticks.incrementAndGet()
                        dir.resolve("completed.txt").writeText("completed-before-revocation")
                    }
                    JsonNull
                }, {}, engineFactory = {
                    val native = createPluginEngine()
                    object : PluginEngine by native {
                        var startedId: String? = null
                        var closed = false
                        override suspend fun start(pack: PluginPackage): PluginSliceResult {
                            startedId = pack.manifest.id
                            if (startedId == CLI_PLUGIN) counts.starts.incrementAndGet()
                            if (startedId == CLI_PEER) counts.peerStarts.incrementAndGet()
                            return native.start(pack).also { if (mode == "crash" && startedId == CLI_PLUGIN) throw IllegalStateException(PRIVATE_FAILURE) }
                        }
                        override suspend fun close() {
                            native.close()
                            if (!closed && startedId == CLI_PLUGIN) { closed = true; counts.closed.incrementAndGet() }
                        }
                    }
                })
                try {
                    check(repository.install(fixture.bytes))
                    check(repository.install(standalonePeer()))
                    repository.updateState(CLI_PEER) { it.copy(alarms = listOf(PluginAlarm("must-not-run", 0))) }
                    if (mode == "disabled") repository.setEnabled(CLI_PLUGIN, false)
                    authority.installed = true
                    manager.initialize()
                    runPluginCommandSession(manager, id, output, error)
                } finally {
                    withContext(NonCancellable) {
                        manager.close(); scope.cancel(); scope.coroutineContext[Job]!!.join()
                        dir.resolve("internal-diagnostics-test-only.txt").writeText("states=${manager.states.value}\nlogs=${manager.logs.value}\ndiagnostics=${manager.diagnostics.value}\n")
                        dir.resolve("metrics.json").writeText(buildJsonObject {
                            put("starts", counts.starts.get()); put("peerStarts", counts.peerStarts.get()); put("closed", counts.closed.get()); put("ticks", counts.ticks.get())
                            put("headless", GraphicsEnvironment.isHeadless()); put("displayAbsent", System.getenv("DISPLAY") == null && System.getenv("WAYLAND_DISPLAY") == null)
                            put("windows", Window.getWindows().size)
                            put("internalFailureRetained", manager.diagnostics.value[CLI_PLUGIN].orEmpty().any { it.message.contains("SIMULATED-PRIVATE-KEY") })
                        }.toString())
                        runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
                    }
                }
            } }
        }
    }
}
private class Metrics { val starts = AtomicInteger(); val peerStarts = AtomicInteger(); val closed = AtomicInteger(); val ticks = AtomicInteger() }
private class MemoryStore : PluginBlobStore {
    private val data = ConcurrentHashMap<String, ByteArray>()
    override suspend fun get(path: String) = data[path]?.copyOf()
    override suspend fun put(path: String, bytes: ByteArray) { data[path] = bytes.copyOf() }
    override suspend fun delete(path: String) { data.remove(path) }
    override suspend fun list(prefix: String) = data.keys.filter { it.startsWith(prefix) }.sorted()
}
private class FixtureAuthority(val dir: File, val mode: String, val key: ByteArray) : PluginOnlineAuthorization {
    var installed = false
    private val a = PluginAuthorizationAccount("11111111-1111-4111-8111-111111111111", 1)
    private val b = PluginAuthorizationAccount("22222222-2222-4222-8222-222222222222", 2)
    override fun currentAccount() = if (mode == "account" && dir.resolve("change").exists()) b else a
    private fun refusal(): PluginLicenseFailure? = when {
        installed && mode == "cold" -> PluginLicenseFailure.PURCHASE_REQUIRED
        installed && dir.resolve("change").exists() -> PluginLicenseFailure.REFUNDED
        else -> null
    }
    override suspend fun credential(artifact: PluginLicenseArtifact, refresh: Boolean): PluginAuthorizationResult<PluginLicenseCredential> {
        refusal()?.let { return PluginAuthorizationResult.Denied(it) }
        val now = System.currentTimeMillis()
        return PluginAuthorizationResult.Success(PluginLicenseCredential("cli-credential", currentAccount().accountUuid, "cli-device", "a".repeat(64), artifact, now, now + 60_000, 1, 1))
    }
    override suspend fun renew(credential: PluginLicenseCredential, runtimeSessionId: String, sequence: Long, includeKey: Boolean): PluginAuthorizationResult<PluginOnlineLease> {
        refusal()?.let { return PluginAuthorizationResult.Denied(it) }
        return PluginAuthorizationResult.Success(PluginOnlineLease("cli-lease", credential, currentAccount(), runtimeSessionId, sequence, 1, markPluginAuthorizationTime() + 4_000.milliseconds, if (includeKey) key else null))
    }
    override suspend fun release(lease: PluginOnlineLease, sequence: Long): PluginAuthorizationResult<Unit> { lease.close(); return PluginAuthorizationResult.Success(Unit) }
}
private data class PaidFixture(val bytes: ByteArray, val key: ByteArray, val trusted: Map<String, ByteArray>)
private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }
private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
private fun sign(key: KeyPair, bytes: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSAinP1363Format").run { initSign(key.private); update(bytes); sign() }
private fun signedZip(manifest: PluginManifest, script: String): Pair<ByteArray, KeyPair> {
    val author = keyPair()
    val files = mapOf("manifest.json" to Json.encodeToString(PluginManifest.serializer(), manifest).encodeToByteArray(), "main.js" to script.encodeToByteArray())
    val canonical = ByteArrayOutputStream().also { output -> DataOutputStream(output).use { data ->
        data.write("FolderSpan/plugin-signature/v1\u0000".encodeToByteArray()); data.write(author.public.encoded); data.writeInt(files.size)
        files.entries.sortedBy { it.key }.forEach { (name, bytes) -> val path = name.encodeToByteArray(); data.writeInt(path.size); data.write(path); data.writeLong(bytes.size.toLong()); data.write(sha(bytes)) }
    } }.toByteArray()
    val signature = buildJsonObject { put("format", "folderspan-plugin-signature-v1"); put("algorithm", "ECDSA-P256-SHA256"); put("publicKey", Base64.encode(author.public.encoded)); put("signature", Base64.encode(sign(author, canonical))) }.toString().encodeToByteArray()
    return ByteArrayOutputStream().also { output -> ZipOutputStream(output).use { zip -> (files + ("signature.json" to signature)).forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } } }.toByteArray() to author
}
private fun standalonePeer(): ByteArray = signedZip(PluginManifest(1, CLI_PEER, "Peer", "1.0.0", 1, "main.js", licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0"), "setInterval(() => {}, 20);").first
private fun paidPackage(script: String): PaidFixture {
    val manifest = PluginManifest(1, CLI_PLUGIN, "CLI online", "1.0.0", 1, "main.js", permissions = setOf("storage"), runtimeModules = mapOf("@folderspan/sdk" to "1"), licensing = PluginLicensing("account-online"), buildSdkVersion = "0.1.0")
    val (zip, author) = signedZip(manifest, script)
    val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
    val key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
    val platform = keyPair()
    val metadata = buildJsonObject {
        put("format", "folderspan-platform-online-v1"); put("keyId", "cli-test"); put("pluginId", CLI_PLUGIN); put("version", "1.0.0")
        put("artifactId", "33333333-3333-4333-8333-333333333333"); put("authorPublicKey", Base64.encode(author.public.encoded))
        put("sourceSha256", sha(zip).joinToString("") { "%02x".format(it) }); put("sourceSize", zip.size)
        put("licensingMode", "account-online"); put("nonce", Base64.encode(nonce))
    }.toString().encodeToByteArray()
    val header = "FSPKG001".encodeToByteArray() + byteArrayOf(3) + ByteArray(4) { (metadata.size ushr (24 - it * 8)).toByte() } + metadata
    val encrypted = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD(header); doFinal(zip) }
    val digest = sha(encrypted)
    return PaidFixture(header + digest + sign(platform, "FolderSpan/platform-online/v1\u0000".encodeToByteArray() + header + digest) + encrypted, key, mapOf("cli-test" to platform.public.encoded))
}
