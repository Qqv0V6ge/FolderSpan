package com.folderspan.security

import com.folderspan.utils.secureRandomBytes

fun secureRandomToken(byteCount: Int = 32): String {
    require(byteCount >= 16) { "Security tokens require at least 128 bits" }
    return secureRandomBytes(byteCount).joinToString("") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }
}
