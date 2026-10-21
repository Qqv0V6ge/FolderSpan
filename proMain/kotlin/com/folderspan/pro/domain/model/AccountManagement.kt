package com.folderspan.pro.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class AccountManagementSection { Publications, Earnings, Settlements, Orders }

data class AccountPublication(
    val pluginId: String,
    val name: String,
    val version: String,
    val reviewState: String,
    val publishedSnapshotId: String?,
    val listed: Boolean,
    val listingKnown: Boolean,
)

@Serializable
data class AccountEarning(
    val earningId: String,
    val sourceOrderId: String,
    val kind: String,
    val originalEarningId: String,
    val grossMinor: Long,
    val feeMinor: Long?,
    val netMinor: Long?,
    val state: String,
    val reason: String,
    val settlementId: String,
    val currency: String,
    val createdAt: String,
)

@Serializable
data class AccountEarningsSummary(
    val currency: String,
    val grossMinor: Long,
    val feeMinor: Long,
    val pendingAccountingCount: Long,
    val payableMinor: Long,
    val settledMinor: Long,
    val settlementCycle: String,
)

@Serializable
data class AccountSettlement(
    val settlementId: String,
    val amountMinor: Long,
    val currency: String,
    val paidAt: Long,
    val externalReference: String,
    val earningIds: List<String>,
    val reason: String,
    val createdAt: String,
)

@Serializable
data class AccountOrder(
    val orderNo: String,
    val title: String,
    val currency: String,
    val amountMinor: Long,
    val status: String,
    val createdAt: String,
    val updatedAt: String,
)

data class AccountManagementData(
    val publications: List<AccountPublication> = emptyList(),
    val earnings: List<AccountEarning> = emptyList(),
    val settlements: List<AccountSettlement> = emptyList(),
    val orders: List<AccountOrder> = emptyList(),
    val summary: AccountEarningsSummary? = null,
    val total: Long = 0,
)

fun formatAccountAmount(minor: Long?, currency: String, unknown: String): String {
    if (minor == null) return unknown
    val digits = minor.toString().removePrefix("-").padStart(3, '0')
    return "$currency ${if (minor < 0) "-" else ""}${digits.dropLast(2)}.${digits.takeLast(2)}"
}
