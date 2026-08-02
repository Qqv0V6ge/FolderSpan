package com.folderspan.pro.core.datastore

import com.russhwolf.settings.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

interface AuthSessionStore {
    fun load(): AuthSession?
    fun save(session: AuthSession)
    fun clear()
    fun loadRememberedEmail(): String? = load()?.userEmail
}

expect fun createPlatformAuthSessionStore(settings: Settings): AuthSessionStore

internal class ProtectedAuthSessionStore(
    private val secureSettings: Settings,
    private val rememberedEmailSettings: Settings,
) : AuthSessionStore {
    override fun load(): AuthSession? {
        val accessToken = secureSettings.getStringOrNull(KEY_ACCESS_TOKEN)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null

        return AuthSession(
            accessToken = accessToken,
            refreshToken = secureSettings.getStringOrNull(KEY_REFRESH_TOKEN)?.takeIf { it.isNotBlank() },
            expiresIn = secureSettings.getLongOrNull(KEY_EXPIRES_IN),
            userUuid = secureSettings.getStringOrNull(KEY_USER_UUID)?.takeIf { it.isNotBlank() },
            userEmail = secureSettings.getStringOrNull(KEY_USER_EMAIL)?.takeIf { it.isNotBlank() },
            loginData = secureSettings.getStringOrNull(KEY_LOGIN_DATA)?.toJsonObjectOrNull(),
            expiresAtEpochSeconds = secureSettings.getLongOrNull(KEY_EXPIRES_AT),
        )
    }

    override fun save(session: AuthSession) {
        secureSettings.putString(KEY_ACCESS_TOKEN, session.accessToken)
        secureSettings.putOptionalString(KEY_REFRESH_TOKEN, session.refreshToken)
        secureSettings.putOptionalLong(KEY_EXPIRES_IN, session.expiresIn)
        secureSettings.putOptionalString(KEY_USER_UUID, session.userUuid)
        secureSettings.putOptionalString(KEY_USER_EMAIL, session.userEmail)
        secureSettings.putOptionalString(KEY_LOGIN_DATA, session.loginData?.toString())
        secureSettings.putOptionalLong(KEY_EXPIRES_AT, session.expiresAtEpochSeconds)
        rememberedEmailSettings.rememberEmail(session.userEmail)
    }

    override fun clear() {
        AUTH_SESSION_SENSITIVE_KEYS.forEach(secureSettings::remove)
    }

    override fun loadRememberedEmail(): String? =
        rememberedEmailSettings.getStringOrNull(KEY_REMEMBERED_EMAIL)?.takeIf { it.isNotBlank() }
}

internal class EphemeralAuthSessionStore(
    private val rememberedEmailSettings: Settings,
) : AuthSessionStore {
    private var session: AuthSession? = null

    init {
        preserveRememberedEmailAndClearLegacySession(rememberedEmailSettings)
    }

    override fun load(): AuthSession? = session

    override fun save(session: AuthSession) {
        this.session = session
        rememberedEmailSettings.rememberEmail(session.userEmail)
    }

    override fun clear() {
        session = null
        clearLegacySensitiveAuthSettings(rememberedEmailSettings)
    }

    override fun loadRememberedEmail(): String? =
        rememberedEmailSettings.getStringOrNull(KEY_REMEMBERED_EMAIL)?.takeIf { it.isNotBlank() }
}

class InMemoryAuthSessionStore(
    initialSession: AuthSession? = null,
) : AuthSessionStore {
    private var session: AuthSession? = initialSession
    private var rememberedEmail: String? = initialSession?.userEmail

    override fun load(): AuthSession? = session

    override fun save(session: AuthSession) {
        this.session = session
        rememberedEmail = session.userEmail ?: rememberedEmail
    }

    override fun clear() {
        session = null
    }

    override fun loadRememberedEmail(): String? = rememberedEmail
}

internal fun migrateLegacyAuthSession(
    legacySettings: Settings,
    secureStore: AuthSessionStore,
) {
    val legacySession = readLegacyAuthSession(legacySettings)
    val rememberedEmail = legacySettings.getStringOrNull(KEY_REMEMBERED_EMAIL)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: legacySettings.getStringOrNull(KEY_USER_EMAIL)?.trim()?.takeIf { it.isNotEmpty() }

    if (rememberedEmail != null) {
        legacySettings.putString(KEY_REMEMBERED_EMAIL, rememberedEmail)
    }
    if (legacySession != null && runCatching { secureStore.load() }.getOrNull() == null) {
        runCatching { secureStore.save(legacySession) }
    }
    clearLegacySensitiveAuthSettings(legacySettings)
}

internal fun preserveRememberedEmailAndClearLegacySession(settings: Settings) {
    val rememberedEmail = settings.getStringOrNull(KEY_REMEMBERED_EMAIL)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: settings.getStringOrNull(KEY_USER_EMAIL)?.trim()?.takeIf { it.isNotEmpty() }
    if (rememberedEmail != null) {
        settings.putString(KEY_REMEMBERED_EMAIL, rememberedEmail)
    }
    clearLegacySensitiveAuthSettings(settings)
}

internal fun clearLegacySensitiveAuthSettings(settings: Settings) {
    AUTH_SESSION_SENSITIVE_KEYS.forEach(settings::remove)
}

internal fun encodeAuthSession(session: AuthSession): ByteArray {
    require(session.accessToken.isNotBlank()) { "access token must not be blank" }
    val payload = buildJsonObject {
        put("version", AUTH_SESSION_FORMAT_VERSION)
        put("accessToken", session.accessToken)
        session.refreshToken?.let { put("refreshToken", it) }
        session.expiresIn?.let { put("expiresIn", it) }
        session.userUuid?.let { put("userUuid", it) }
        session.userEmail?.let { put("userEmail", it) }
        session.loginData?.let { put("loginData", it) }
        session.expiresAtEpochSeconds?.let { put("expiresAtEpochSeconds", it) }
    }.toString().encodeToByteArray()
    require(payload.size <= MAX_AUTH_SESSION_BYTES) { "auth session is too large" }
    return payload
}

internal fun decodeAuthSession(payload: ByteArray): AuthSession? {
    if (payload.isEmpty() || payload.size > MAX_AUTH_SESSION_BYTES) return null
    val value = runCatching {
        Json.parseToJsonElement(payload.decodeToString()).jsonObject
    }.getOrNull() ?: return null
    if (value["version"]?.jsonPrimitive?.longOrNull != AUTH_SESSION_FORMAT_VERSION.toLong()) return null
    val accessToken = value["accessToken"]?.jsonPrimitive?.contentOrNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null
    return AuthSession(
        accessToken = accessToken,
        refreshToken = value["refreshToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        expiresIn = value["expiresIn"]?.jsonPrimitive?.longOrNull,
        userUuid = value["userUuid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        userEmail = value["userEmail"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
        loginData = value["loginData"] as? JsonObject,
        expiresAtEpochSeconds = value["expiresAtEpochSeconds"]?.jsonPrimitive?.longOrNull,
    )
}

private fun readLegacyAuthSession(settings: Settings): AuthSession? {
    val accessToken = settings.getStringOrNull(KEY_ACCESS_TOKEN)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: return null
    return AuthSession(
        accessToken = accessToken,
        refreshToken = settings.getStringOrNull(KEY_REFRESH_TOKEN)?.takeIf { it.isNotBlank() },
        expiresIn = settings.getLongOrNull(KEY_EXPIRES_IN),
        userUuid = settings.getStringOrNull(KEY_USER_UUID)?.takeIf { it.isNotBlank() },
        userEmail = settings.getStringOrNull(KEY_USER_EMAIL)?.takeIf { it.isNotBlank() },
        loginData = settings.getStringOrNull(KEY_LOGIN_DATA)?.toJsonObjectOrNull(),
        expiresAtEpochSeconds = settings.getLongOrNull(KEY_EXPIRES_AT),
    )
}

private fun Settings.rememberEmail(email: String?) {
    putOptionalString(KEY_REMEMBERED_EMAIL, email)
}

private fun Settings.putOptionalString(key: String, value: String?) {
    val normalized = value?.trim()?.takeIf { it.isNotEmpty() }
    if (normalized == null) {
        remove(key)
    } else {
        putString(key, normalized)
    }
}

private fun Settings.putOptionalLong(key: String, value: Long?) {
    if (value == null) {
        remove(key)
    } else {
        putLong(key, value)
    }
}

private fun String.toJsonObjectOrNull(): JsonObject? =
    runCatching { Json.parseToJsonElement(this).jsonObject }.getOrNull()

internal const val KEY_ACCESS_TOKEN = "auth.accessToken"
internal const val KEY_REFRESH_TOKEN = "auth.refreshToken"
internal const val KEY_EXPIRES_IN = "auth.expiresIn"
internal const val KEY_USER_UUID = "auth.userUuid"
internal const val KEY_USER_EMAIL = "auth.userEmail"
internal const val KEY_REMEMBERED_EMAIL = "auth.rememberedEmail"
internal const val KEY_LOGIN_DATA = "auth.loginData"
internal const val KEY_EXPIRES_AT = "auth.expiresAtEpochSeconds"

internal val AUTH_SESSION_SENSITIVE_KEYS = listOf(
    KEY_ACCESS_TOKEN,
    KEY_REFRESH_TOKEN,
    KEY_EXPIRES_IN,
    KEY_USER_UUID,
    KEY_USER_EMAIL,
    KEY_LOGIN_DATA,
    KEY_EXPIRES_AT,
)

private const val AUTH_SESSION_FORMAT_VERSION = 1
private const val MAX_AUTH_SESSION_BYTES = 1_048_576
