package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginBlobStore
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

private val uiTestSigningKey = KeyPairGenerator.getInstance("EC").run {
    initialize(ECGenParameterSpec("secp256r1")); generateKeyPair()
}

/** Independently encode the public protocol, then exercise the real formal installer. */
internal fun signedUiTestFiles(files: Map<String, ByteArray>): Map<String, ByteArray> {
    val output = ByteArrayOutputStream()
    DataOutputStream(output).use { input ->
        input.write("FolderSpan/plugin-signature/v1\u0000".encodeToByteArray())
        input.write(uiTestSigningKey.public.encoded)
        input.writeInt(files.size)
        files.entries.sortedWith { a, b -> java.util.Arrays.compareUnsigned(a.key.encodeToByteArray(), b.key.encodeToByteArray()) }.forEach { (path, bytes) ->
            val name = path.encodeToByteArray()
            input.writeInt(name.size); input.write(name); input.writeLong(bytes.size.toLong())
            input.write(MessageDigest.getInstance("SHA-256").digest(bytes))
        }
    }
    val signature = Signature.getInstance("SHA256withECDSAinP1363Format").run {
        initSign(uiTestSigningKey.private); update(output.toByteArray()); sign()
    }
    return files + ("signature.json" to buildJsonObject {
        put("format", "folderspan-plugin-signature-v1"); put("algorithm", "ECDSA-P256-SHA256")
        put("publicKey", Base64.encode(uiTestSigningKey.public.encoded)); put("signature", Base64.encode(signature))
    }.toString().encodeToByteArray())
}

internal class PluginTestBlobStore : PluginBlobStore {
    private val files = mutableMapOf<String, ByteArray>()
    override suspend fun get(path: String) = synchronized(files) { files[path]?.copyOf() }
    override suspend fun put(path: String, bytes: ByteArray) { synchronized(files) { files[path] = bytes.copyOf() } }
    override suspend fun delete(path: String) { synchronized(files) { files.remove(path) } }
    override suspend fun list(prefix: String) = synchronized(files) { files.keys.filter { it.startsWith(prefix) }.sorted() }
}
