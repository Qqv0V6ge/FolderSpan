package com.folderspan.service.http.client

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.share.SYSTEM_SHARE_DESK_ID
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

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

    @Test
    fun remoteDevicePointingToLocalIpv4IsRejected() {
        val error = assertFailsWith<IllegalStateException> {
            validateRemoteShareEndpoint(
                connectDeviceId = "remote-device",
                localDeviceId = "local-device",
                endpointHost = "10.0.2.15",
                localHosts = setOf("10.0.2.15", "10.0.2.17"),
            )
        }

        assertTrue(error.message.orEmpty().contains(SHARE_ENDPOINT_POINTS_TO_LOCAL_ERROR))
    }

    @Test
    fun sameDeviceIdMayUseLocalEndpoint() {
        validateRemoteShareEndpoint(
            connectDeviceId = "local-device",
            localDeviceId = "local-device",
            endpointHost = "10.0.2.15",
            localHosts = setOf("10.0.2.15"),
        )
    }

    @Test
    fun genuinelyRemoteEndpointIsAllowed() {
        validateRemoteShareEndpoint(
            connectDeviceId = "remote-device",
            localDeviceId = "local-device",
            endpointHost = "192.168.50.12",
            localHosts = setOf("10.0.2.15", "10.0.2.17"),
        )
    }

    @Test
    fun bracketedLocalIpv6EndpointIsRejected() {
        assertFailsWith<IllegalStateException> {
            validateRemoteShareEndpoint(
                connectDeviceId = "remote-device",
                localDeviceId = "local-device",
                endpointHost = "[2001:db8::15]",
                localHosts = setOf("2001:db8::15"),
            )
        }
    }

    @Test
    fun bracketedIpv6LoopbackAndUnspecifiedEndpointsAreRejected() {
        listOf("[::1]", "[::]").forEach { host ->
            assertFailsWith<IllegalStateException>(message = host) {
                validateRemoteShareEndpoint(
                    connectDeviceId = "remote-device",
                    localDeviceId = "local-device",
                    endpointHost = host,
                    localHosts = emptySet(),
                )
            }
        }
    }

    @Test
    fun legacyShareSessionRejectsEveryWriteBeforeNetworkRequest() = runTest {
        val manager = HttpShareRouteClientManager()

        listOf(
            manager.createFolders(listOf("/root/new-folder")),
            manager.createFiles(listOf("/root/new.txt")),
            manager.renames(emptyList()),
            manager.deletes(listOf("/root/old.txt")),
            manager.writeBytes(
                fileSize = 1L,
                blockIndex = 0L,
                blockLength = 1L,
                path = "/root/file.txt",
                byteArray = byteArrayOf(1),
                startOffset = 0L,
            ),
        ).forEach { result ->
            assertIs<ShareCapabilityUnsupportedException>(result.exceptionOrNull())
        }
    }
}
