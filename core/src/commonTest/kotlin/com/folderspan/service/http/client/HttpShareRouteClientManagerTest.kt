package com.folderspan.service.http.client

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.share.SYSTEM_SHARE_DESK_ID
import kotlin.test.Test
import kotlin.test.assertEquals

class HttpShareRouteClientManagerTest {

    @Test
    fun remoteShareListEntriesUseConnectedShareId() {
        val entries = tagRemoteShareEntries(
            parentPath = "/",
            shareId = "remote-share-id",
            entries = listOf(
                FileSimpleInfo(
                    name = "background gif.zip",
                    isDirectory = false,
                    isHidden = false,
                    path = "background gif.zip",
                    mineType = "application/zip",
                    size = 8_586_565L,
                    createdDate = 0L,
                    updatedDate = 0L,
                    protocol = FileProtocol.Share,
                    protocolId = SYSTEM_SHARE_DESK_ID,
                )
            ),
        )

        val entry = entries.single()
        assertEquals(FileProtocol.Share, entry.protocol)
        assertEquals("remote-share-id", entry.protocolId)
        assertEquals("/background gif.zip", entry.path)
    }
}
