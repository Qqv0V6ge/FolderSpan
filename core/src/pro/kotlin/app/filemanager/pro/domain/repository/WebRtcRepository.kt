package app.filemanager.pro.domain.repository

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.domain.model.WebRtcConfig
import app.filemanager.pro.domain.model.WebRtcConfigDraft
import app.filemanager.pro.domain.model.WebRtcConfigPage

interface WebRtcRepository {
    suspend fun ping(): JsonResult =
        ApiResult.Failure("暂时无法连接 WebRTC 配置服务，请稍后重试。")

    suspend fun listConfigs(
        token: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): ApiResult<WebRtcConfigPage> =
        ApiResult.Failure("暂时无法读取 WebRTC 配置，请稍后重试。")

    suspend fun getConfig(id: Long, token: String): ApiResult<WebRtcConfig> =
        ApiResult.Failure("暂时无法读取 WebRTC 配置，请稍后重试。")

    suspend fun createConfig(draft: WebRtcConfigDraft, token: String): ApiResult<WebRtcConfig> =
        ApiResult.Failure("暂时无法保存 WebRTC 配置，请稍后重试。")

    suspend fun updateConfig(id: Long, draft: WebRtcConfigDraft, token: String): ApiResult<WebRtcConfig> =
        ApiResult.Failure("暂时无法保存 WebRTC 配置，请稍后重试。")

    suspend fun deleteConfig(id: Long, token: String): ApiResult<Boolean> =
        ApiResult.Failure("暂时无法删除 WebRTC 配置，请稍后重试。")
}
