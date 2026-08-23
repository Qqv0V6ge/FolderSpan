package com.folderspan.service.network

import com.folderspan.utils.NoFollowFileChannels
import com.folderspan.utils.SensitiveFileAccessPolicy
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.Paths

internal fun openLocalSourceNoFollow(path: String): FileChannel {
    SensitiveFileAccessPolicy.deniedException(path)?.let { error -> throw error }
    val channel = NoFollowFileChannels.openRead(path)
    try {
        val realPath = Paths.get(path).toRealPath(LinkOption.NOFOLLOW_LINKS).toString()
        SensitiveFileAccessPolicy.deniedException(realPath)?.let { error -> throw error }
        return channel
    } catch (error: Throwable) {
        runCatching { channel.close() }
        throw error
    }
}
