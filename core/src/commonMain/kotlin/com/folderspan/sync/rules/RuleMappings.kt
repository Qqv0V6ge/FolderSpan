package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncEndpointType
import com.russhwolf.settings.Settings
import korlibs.crypto.sha256
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun String.ruleDigest() = encodeToByteArray().sha256().hexLower

/** Device-local settings, deliberately outside the configuration snapshot. */
class RuleMappings(private val settings: Settings, account: String, host: String) {
    // Keep each preference key under the JVM limit of 80 characters, even for custom locations.
    private val prefix = accountPrefix(account) + host.ruleDigest().take(24) + "."
    private fun storageKey(key: String) = prefix + key.ruleDigest().take(24)

    @Serializable
    private data class Binding(val key: String, val location: RuleLocation)
    private val available = host.isNotBlank() && account.isNotBlank()

    fun read(): Map<String, RuleLocation> {
        if (!available) return emptyMap()
        return settings.keys.filter { it.startsWith(prefix) }.associate { key ->
            val binding = Json.decodeFromString<Binding>(settings.getString(key, ""))
            check(storageKey(binding.key) == key)
            binding.key to binding.location
        }
    }

    fun update(key: String, value: RuleLocation?) {
        require(available && (key in SyncRuleVariables.positions ||
            Regex("[a-f0-9]{64}/[a-zA-Z][a-zA-Z0-9_]{0,63}").matches(key)))
        if (value == null) {
            settings.remove(storageKey(key))
            return
        }
        require(value.path.isNotBlank())
        when (value.type) {
            SyncEndpointType.Network -> require(value.ref.isNotBlank() && value.networkEntryId != null && value.connectionBinding.isNotBlank())
            SyncEndpointType.Device -> require(value.ref.isNotBlank())
            SyncEndpointType.Local -> require(value.ref.isEmpty())
        }
        val encoded = Json.encodeToString(Binding(key, value))
        require(encoded.length <= 8192)
        settings.putString(storageKey(key), encoded)
    }

    companion object {
        private fun accountPrefix(account: String) = "srl." + account.ruleDigest().take(24) + "."

        fun clearAccount(settings: Settings, account: String) {
            val prefix = accountPrefix(account)
            settings.keys.filter { it.startsWith(prefix) }.forEach(settings::remove)
        }
    }
}
