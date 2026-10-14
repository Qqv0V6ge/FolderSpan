package com.folderspan.pro.data.repository

import com.folderspan.pro.core.common.*
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.api.PluginApiService
import com.folderspan.pro.data.remote.api.MarketplaceApiService
import com.folderspan.pro.data.remote.dto.*
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.MarketplaceRepository
import com.folderspan.plugin.PluginRepository as HostPluginRepository
import com.folderspan.utils.currentAppVersion
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import kotlin.time.Clock
import strings.AppStrings

class DefaultPluginRepository(
    private val pluginApiService: PluginApiService,
    private val marketplace: MarketplaceApiService,
    private val downloadClient: HttpClient,
    private val settings: com.russhwolf.settings.Settings,
    private val host: () -> HostPluginRepository,
) : MarketplaceRepository {
    private fun attemptKey(account: String, id: String, quote: String) = "marketplace.purchase." +
        com.folderspan.pro.core.network.RequestSigner.sha256Hex("$account/$id/$quote".encodeToByteArray())
    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    override fun purchaseAttempt(account: String, id: String, quote: String): MarketplacePurchaseAttempt {
        val saved = settings.getStringOrNull(attemptKey(account, id, quote))?.let {
            runCatching { defaultJson.decodeFromString<MarketplacePurchaseAttempt>(it) }.getOrNull()
        }
        if (saved != null && saved.account == account && saved.pluginId == id && saved.quoteId == quote) return saved
        return MarketplacePurchaseAttempt(account, id, quote, kotlin.uuid.Uuid.random().toString(), kotlin.uuid.Uuid.random().toString()).also(::savePurchaseAttempt)
    }
    override fun savePurchaseAttempt(attempt: MarketplacePurchaseAttempt) {
        settings.putString(attemptKey(attempt.account, attempt.pluginId, attempt.quoteId), defaultJson.encodeToString(attempt))
    }
    override fun clearPurchaseAttempt(attempt: MarketplacePurchaseAttempt) {
        settings.remove(attemptKey(attempt.account, attempt.pluginId, attempt.quoteId))
    }
    override val installedVersions = flow {
        val repository = host()
        repository.initialize()
        emitAll(repository.plugins.map { it.mapValues { entry -> entry.value.manifest.version } })
    }
    override suspend fun list(query: MarketplaceQuery): JsonResult = pluginApiService.list(
        PluginListQuery(page = query.page, pageSize = query.pageSize, keyword = query.keyword,
            platform = query.platform, isFree = query.isFree, securityChecked = query.securityChecked,
            authorId = query.authorId, category = query.category, tag = query.tag,
            minPriceMinor = query.minPriceMinor, maxPriceMinor = query.maxPriceMinor,
            license = query.license, orderBy = query.orderBy, sort = query.sort),
    )
    private fun path(id: String) = "/api/v1/plugins/" + id.also {
        require(Regex("[a-z0-9]+(?:[.-][a-z0-9-]+)+").matches(it) && it.length <= 128)
    }
    private fun identifier(value: String): String = value.also {
        require(it.isNotBlank() && it.length <= 128 && it.all { c -> c.isLetterOrDigit() || c == '-' })
    }
    private fun packagePath(id: String, version: Long) =
        path(id) + "/versions/" + version.also { require(it > 0) }
    private fun compatibilityQuery() = "?platform=${marketplacePlatform()}&hostVersion=${currentAppVersion().encodeURLParameter()}"
    override suspend fun facets() = decode<MarketplaceFacets>(marketplace.read("/api/v1/plugins/catalog/facets"))
    override suspend fun detail(id: String, token: String?) = decode<MarketplaceDetail>(marketplace.read(path(id), token))
    override suspend fun versions(id: String): ApiResult<MarketplaceVersions> =
        when (val result = decode<MarketplaceVersions>(marketplace.read(path(id) + "/versions?pageSize=100"))) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(result.data.copy(recommendedVersionId = result.data.list
                .firstOrNull { it.supports(marketplacePlatform(), currentAppVersion()) }?.versionId))
        }
    override suspend fun descriptor(id: String, versionId: Long) =
        decode<MarketplacePackage>(marketplace.read(packagePath(id, versionId) + "/package" + compatibilityQuery()))
    override suspend fun ratings(id: String, versionId: Long, page: Int) =
        decode<MarketplaceRatings>(marketplace.read(packagePath(id, versionId) + "/rating?page=$page&pageSize=20"))
    override suspend fun rate(id: String, versionId: Long, score: Int, comment: String, token: String): ApiResult<Unit> =
        when (val result = marketplace.write(packagePath(id, versionId) + "/rating", token, buildJsonObject {
            put("score", score); put("comment", comment)
        })) { is ApiResult.Success -> ApiResult.Success(Unit); is ApiResult.Failure -> result }
    override suspend fun entitlement(id: String, token: String) =
        decode<MarketplaceEntitlement>(marketplace.read(path(id) + "/entitlement", token))
    override suspend fun createOrder(pack: MarketplacePackage, key: String, token: String) =
        decode<MarketplaceOrder>(marketplace.write("/api/v1/orders/plugins/${pack.pluginId.also { path(it) }}/orders", token, buildJsonObject {
            put("quoteId", pack.quoteId); put("idempotencyKey", key)
        }))
    override suspend fun order(number: String, token: String) =
        decode<MarketplaceOrder>(marketplace.read("/api/v1/orders/orders/${identifier(number)}", token))
    override suspend fun createPayment(order: String, channel: String, key: String, token: String) =
        decode<MarketplacePayment>(marketplace.write("/api/v1/payments/", token, buildJsonObject {
            put("orderNo", order); put("channel", channel); put("scene", "qr"); put("idempotencyKey", key)
        }))
    override suspend fun payment(number: String, token: String) =
        decode<MarketplacePayment>(marketplace.read("/api/v1/payments/${identifier(number)}", token))

    override suspend fun install(pack: MarketplacePackage, token: String?, onProgress: (Long, Long) -> Unit): ApiResult<Boolean> {
        var installing = false
        try {
            require(pack.canInstall && pack.size in 1..20L * 1024 * 1024)
            var bytes: ByteArray? = null
            repeat(2) {
                if (bytes != null) return@repeat
                val result = decode<MarketplaceDownload>(marketplace.write(packagePath(pack.pluginId, pack.versionId) + "/download" + compatibilityQuery(), token))
                val authorization = when (result) {
                    is ApiResult.Success -> result.data
                    is ApiResult.Failure -> return result
                }
                require(pack.sameArtifact(authorization.`package`))
                require(authorization.expiresAt > Clock.System.now().epochSeconds)
                val url = Url(authorization.url)
                require(url.protocol == URLProtocol.HTTPS && url.user.isNullOrBlank() && url.password.isNullOrBlank())
                downloadClient.prepareGet(authorization.url).execute { response ->
                    if (response.status == HttpStatusCode.Forbidden && it == 0) return@execute
                    require(response.status == HttpStatusCode.OK)
                    require(response.headers[HttpHeaders.ContentEncoding].let { encoding -> encoding == null || encoding == "identity" })
                    response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.let { require(it == pack.size) }
                    bytes = response.bodyAsChannel().readMarketplaceBytes(pack.size, onProgress)
                    require(bytes.size.toLong() == pack.size)
                }
            }
            val downloaded = requireNotNull(bytes)
            currentCoroutineContext().ensureActive()
            installing = true
            val installed = withContext(Dispatchers.Default) {
                host().installFromMarketplace(downloaded, pack.pluginId, pack.version, pack.publicKey, pack.sha256,
                    pack.size, pack.permissions.toSet(), pack.runtimeModules.orEmpty(), pack.apiVersion)
            }
            return ApiResult.Success(installed)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { return ApiResult.Failure(if (installing) AppStrings.marketplace_install_failed else AppStrings.marketplace_download_failed) }
    }
    override suspend fun media(path: String): ApiResult<ByteArray> = marketplace.media(path)

    private inline fun <reified T> decode(result: JsonResult): ApiResult<T> = when (result) {
        is ApiResult.Failure -> result
        is ApiResult.Success -> try {
            ApiResult.Success(defaultJson.decodeFromJsonElement<T>(result.data.apiDataOrSelf()))
        } catch (_: Exception) { ApiResult.Failure(AppStrings.ui_operation_failed_please_try_again_later) }
    }
}

internal suspend fun ByteReadChannel.readMarketplaceBytes(limit: Long, progress: (Long, Long) -> Unit): ByteArray {
    require(limit in 1..20L * 1024 * 1024)
    val output = ByteArray(limit.toInt())
    var offset = 0
    progress(0, limit)
    while (offset < output.size) {
        currentCoroutineContext().ensureActive()
        val count = readAvailable(output, offset, minOf(64 * 1024, output.size - offset))
        if (count < 0) break
        if (count == 0) { yield(); continue }
        offset += count
        progress(offset.toLong(), limit)
    }
    require(readAvailable(ByteArray(1), 0, 1) == -1) { "下载内容超过限制" }
    return output.copyOf(offset)
}
internal expect fun marketplacePlatform(): String
