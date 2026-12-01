package com.folderspan.ui.state.file

import com.folderspan.createSettings
import com.folderspan.service.http.clipboard.DEFAULT_DOWNLOAD_CONNECTIONS
import com.folderspan.service.http.clipboard.DownloadRequestOptions
import com.folderspan.service.http.clipboard.isUnsafeHeaderCharacter
import com.folderspan.service.http.clipboard.validateClipboardCookie
import com.folderspan.service.http.clipboard.validateClipboardUserAgent
import com.folderspan.settings.SensitiveSettingKeys
import com.russhwolf.settings.Settings
import io.ktor.http.Url
import io.ktor.util.PlatformUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal class UrlDownloadSource(
    val url: String,
    val cookie: String = "",
    val authorization: String = "",
    val userAgent: String = "",
    val connections: Int = DEFAULT_DOWNLOAD_CONNECTIONS,
    val headers: Map<String, String> = emptyMap(),
) {
    init {
        require(
            url.length <= 16_384 &&
                (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) &&
                url.none { it.isWhitespace() || it.isISOControl() || it == '\\' },
        ) { "Invalid download URL" }
        val authorityStart = url.indexOf("://") + 3
        require(authorityStart < url.length && url[authorityStart] !in "/?#") { "Invalid download URL" }
        val parsed = runCatching { Url(url) }.getOrNull()
        require(parsed != null && parsed.host.isNotBlank() && parsed.user == null && parsed.password == null) {
            "Invalid download URL"
        }
        require(validateClipboardCookie(cookie) == null) { "Invalid download cookie" }
        require(authorization.length <= 8_192 && authorization.none(::isUnsafeHeaderCharacter)) {
            "Invalid download authorization"
        }
        require(validateClipboardUserAgent(userAgent, required = false) == null) { "Invalid download user agent" }
        DownloadRequestOptions(connections, cookie, authorization, headers)
    }

    override fun toString(): String = "UrlDownloadSource"
}

internal class UrlDownloadSourceStore(private val platformSettings: Settings?) {
    private val session = mutableMapOf<Long, Entry>()

    fun save(record: UrlDownloadRecord, source: UrlDownloadSource) {
        val revision = requireNotNull(record.sourceRevision)
        val entry = Entry(revision, source)
        session[record.id] = entry
        val settings = platformSettings ?: return
        runCatching {
            settings.putString(key(record.id), Json.encodeToString(Entry.serializer(), entry))
        }
    }

    fun load(record: UrlDownloadRecord): UrlDownloadSource? {
        val revision = record.sourceRevision ?: return null
        val memory = session[record.id]
        if (memory?.revision == revision) return memory.source
        return runCatching {
            val encoded = platformSettings?.getStringOrNull(key(record.id)) ?: return null
            Json.decodeFromString(Entry.serializer(), encoded).takeIf { it.revision == revision }?.source
        }.getOrNull()
    }

    fun remove(id: Long) {
        session.remove(id)
        val settings = platformSettings ?: return
        val key = key(id)
        check(runCatching {
            if (settings.hasKey(key)) settings.remove(key)
        }.isSuccess) { "Could not clear saved download source" }
    }

    private fun key(id: Long) = SensitiveSettingKeys.URL_DOWNLOAD_SOURCE_PREFIX + id

    @Serializable
    private data class Entry(val revision: String, val source: UrlDownloadSource)

    companion object {
        fun forPlatform(): UrlDownloadSourceStore {
            val settings = if (PlatformUtils.IS_JS || PlatformUtils.IS_WASM_JS) null else {
                runCatching { createSettings() }.getOrNull()
            }
            return UrlDownloadSourceStore(settings)
        }
    }
}
