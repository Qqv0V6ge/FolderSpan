package com.folderspan.service.http.server.linkshare

import com.folderspan.utils.secureRandomBytes

// 同一出口下使用相同浏览器的接收端不能共享审批。
internal fun newLinkShareClientId(): String = secureRandomBytes(16).toHexString()

internal fun String.isSafeLinkShareToken(): Boolean {
    return length in 16..128 && all { item ->
        item in 'a'..'z' || item in 'A'..'Z' || item in '0'..'9' || item == '-' || item == '_'
    }
}
