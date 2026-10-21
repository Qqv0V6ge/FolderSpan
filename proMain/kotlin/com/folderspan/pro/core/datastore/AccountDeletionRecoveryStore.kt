package com.folderspan.pro.core.datastore

import com.folderspan.pro.core.network.RequestSigner
import com.folderspan.pro.domain.model.AccountDeletionState
import com.folderspan.pro.domain.model.validAccountOperationId
import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AccountDeletionRecovery(
    val origin: String,
    val userUuid: String,
    val clientRequestId: String? = null,
    val serverRequestId: String? = null,
    val operationId: String? = null,
    val lastState: AccountDeletionState? = null,
    val pending: Boolean = false,
    val intentRevision: Long? = null,
    val version: Int = 1,
) {
    fun validate(): AccountDeletionRecovery = apply {
        require(intentRevision == null || intentRevision >= 0)
        require(version == 1 && origin.isNotBlank() && userUuid.isNotBlank())
        listOfNotNull(clientRequestId, serverRequestId, operationId).forEach { require(validAccountOperationId(it)) }
        lastState?.validate()
    }
}

class AccountDeletionRecoveryStore(private val settings: Settings) {
    fun read(origin: String, userUuid: String): AccountDeletionRecovery =
        settings.getStringOrNull(key(origin, userUuid))?.let {
            Json.decodeFromString<AccountDeletionRecovery>(it).validate().also { record ->
                require(record.origin == origin && record.userUuid == userUuid)
            }
        } ?: AccountDeletionRecovery(origin, userUuid)

    fun write(record: AccountDeletionRecovery) {
        record.validate()
        settings.putString(key(record.origin, record.userUuid), Json.encodeToString(record))
    }

    private fun key(origin: String, uuid: String) = "account.deletion." +
        RequestSigner.sha256Hex("$origin\u0000$uuid".encodeToByteArray())
}
