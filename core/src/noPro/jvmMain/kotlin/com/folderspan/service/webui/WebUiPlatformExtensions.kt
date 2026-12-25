package com.folderspan.service.webui

import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse

internal fun WebUiHostInfo.withEditionCapabilities(): WebUiHostInfo = this

internal suspend fun additionalDevicePlatformRequest(
    operation: String,
    request: LinkShareHttpRequest,
    session: WebUiPlatformSession,
): LinkShareHttpResponse? = null
