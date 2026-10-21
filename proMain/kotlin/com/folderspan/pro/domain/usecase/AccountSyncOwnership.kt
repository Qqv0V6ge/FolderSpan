package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.network.GatewayConfig
import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared local configuration cannot be silently reassigned when an account changes. */
class AccountSyncOwnership(private val settings: Settings, private val origin: String = GatewayConfig().baseUrl.trimEnd('/')) {
    @Serializable private data class Owner(val origin: String, val userUuid: String, val mixed: Boolean = false)
    private fun current(): Owner? = SessionManager.currentSession()?.userUuid?.takeIf(String::isNotBlank)?.let { Owner(origin, it) }
    private fun read(): Owner? = settings.getStringOrNull(Key)?.let { Json.decodeFromString<Owner>(it) }

    fun canUse(): Boolean = runCatching {
        val account = current() ?: return false
        val owner = read()
        if (owner == null) settings.putString(Key, Json.encodeToString(account))
        owner == null || owner == account
    }.getOrDefault(false)

    fun localChanged() {
        runCatching {
            val account = current()
            val owner = read()
            if (owner == null && account != null) settings.putString(Key, Json.encodeToString(account))
            else if (owner != null && owner != account) settings.putString(Key, Json.encodeToString(owner.copy(mixed = true)))
        }
    }

    private companion object { const val Key = "account.sync.localOwner" }
}
