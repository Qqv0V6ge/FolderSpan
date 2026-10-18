package com.folderspan.pro.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class MarketplaceDetail(
    val pluginId: String,
    val name: String,
    val authorId: String,
    val authorName: String = "",
    val description: String = "",
    val shortDescription: String = "",
    val logo: String = "",
    val introImages: List<String>? = null,
    val isFree: Boolean,
    val priceMinor: Long,
    val currency: String,
    val unlocked: Boolean = false,
    val allVersionRating: Double = 0.0,
    val allVersionRatingCount: Long = 0,
)
@Serializable
data class MarketplacePackage(
    val pluginId: String,
    val versionId: Long,
    val version: String,
    val publishedSnapshotId: String,
    val quoteId: String,
    val authorId: String,
    val priceMinor: Long,
    val currency: String,
    val sha256: String,
    val size: Long,
    val publicKey: String,
    val platforms: List<String>,
    val minHostVersion: String = "",
    val maxHostVersion: String = "",
    val permissions: List<String> = emptyList(),
    val runtimeModules: Map<String, String>? = null,
    val apiVersion: Int,
    val canInstall: Boolean,
    val unavailableReason: String = "",
) {
    fun sameArtifact(other: MarketplacePackage): Boolean =
        pluginId == other.pluginId && versionId == other.versionId && version == other.version &&
            publicKey == other.publicKey && sha256 == other.sha256 && size == other.size &&
            publishedSnapshotId == other.publishedSnapshotId && permissions == other.permissions &&
            runtimeModules == other.runtimeModules && apiVersion == other.apiVersion
}
@Serializable
data class MarketplaceVersion(
    val versionId: Long, val versionNumber: String, val changelog: String = "",
    val supportedPlatforms: List<String> = emptyList(),
    val minVersionRequired: String = "", val maxVersionRequired: String = "",
) {
    fun supports(platform: String, hostVersion: String): Boolean = runCatching {
        platform in supportedPlatforms &&
            (minVersionRequired.isBlank() || !com.folderspan.plugin.isPluginVersionNewer(minVersionRequired, hostVersion)) &&
            (maxVersionRequired.isBlank() || !com.folderspan.plugin.isPluginVersionNewer(hostVersion, maxVersionRequired))
    }.getOrDefault(false)
}
@Serializable
data class MarketplaceVersions(val list: List<MarketplaceVersion>, val total: Long,
    @kotlinx.serialization.Transient val recommendedVersionId: Long? = null)
@Serializable
data class MarketplaceRatingUser(val name: String = "")
@Serializable
data class MarketplaceRating(val user: MarketplaceRatingUser, val score: Int, val comment: String, val createdAt: String)
@Serializable
data class MarketplaceRatings(val list: List<MarketplaceRating>, val totalCount: Long, val averageScore: Double = 0.0)
@Serializable
data class MarketplaceOrder(
    val orderNo: String, val status: String, val amountMinor: Long,
    val currency: String, val quoteId: String = "", val expiresAt: Long = 0,
    val userUuid: String = "", val bizType: String = "", val bizId: String = "",
)
@Serializable
data class MarketplacePaymentAction(val type: String = "", val value: String = "")
@Serializable
data class MarketplacePayment(
    val paymentNo: String, val orderNo: String, val status: String, val amountMinor: Long,
    val currency: String, val expiresAt: Long, val action: MarketplacePaymentAction,
    val channel: String, val scene: String,
)
@Serializable
data class MarketplaceEntitlement(val unlocked: Boolean)
@Serializable
data class MarketplaceDownload(val `package`: MarketplacePackage, val url: String, val expiresAt: Long)

fun marketplacePrice(amountMinor: Long, currency: String): String {
    require(amountMinor >= 0 && currency == "CNY")
    return "¥${amountMinor / 100}.${(amountMinor % 100).toString().padStart(2, '0')}"
}

@Serializable
data class MarketplacePurchaseAttempt(
    val account: String, val pluginId: String, val quoteId: String,
    val orderKey: String, val paymentKey: String,
    val orderNo: String = "", val paymentNo: String = "", val expiresAt: Long = 0,
    val channel: String = "", val scene: String = "",
    val amountMinor: Long? = null, val currency: String = "",
)

@Serializable
data class MarketplaceFacet(val slug: String, val name: String)
@Serializable
data class MarketplaceFacets(val categories: List<MarketplaceFacet>, val tags: List<MarketplaceFacet>)

// 价格输入只接受最多两位小数，避免浮点舍入改变下单金额。
fun marketplacePriceMinor(value: String): Long? {
    if (!Regex("[0-9]{1,13}(\\.[0-9]{0,2})?").matches(value)) return null
    val parts = value.split('.')
    val result = parts[0].toLong() * 100 + parts.getOrElse(1) { "" }.padEnd(2, '0').toLong()
    return result.takeIf { it <= 9007199254740991L }
}

/** 与正式插件清单共用 ID 约束，避免商城拒绝合法下划线身份。 */
internal fun requireMarketplacePluginId(value: String): String = value.also {
    require(it.length <= 128 && Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_-]*)+$").matches(it))
}
