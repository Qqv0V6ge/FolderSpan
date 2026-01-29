package app.filemanager.data.main

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.network.NetworkShare
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkShareTest {
    @Test
    fun tagEntriesSetsNetworkProtocolAndId() {
        val shareNetwork = NetworkShare(
            name = "LinkShare",
            baseUrl = "http://localhost:8080",
            password = ""
        )
        val entry = FileSimpleInfo.nullFileSimpleInfo().copy(
            name = "file.txt",
            isDirectory = false,
            path = "/file.txt",
            mineType = "text/plain"
        )
        val tagged = shareNetwork.tagEntries(listOf(entry)).first()
        assertEquals(FileProtocol.Network, tagged.protocol)
        assertEquals(shareNetwork.protocolId, tagged.protocolId)
    }
}
