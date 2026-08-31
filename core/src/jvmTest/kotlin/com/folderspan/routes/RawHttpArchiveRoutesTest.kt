package com.folderspan.routes

import com.folderspan.exception.ParameterErrorException
import com.folderspan.service.http.archive.FolderSpanArchiveCompressionCodec
import com.folderspan.service.http.archive.FolderSpanArchiveCodec
import com.folderspan.service.http.archive.FolderSpanArchiveDownloadRequest
import com.folderspan.service.http.archive.FolderSpanArchiveEntryRequest
import com.folderspan.utils.ProtoBufCodec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RawHttpArchiveRoutesTest {
    @Test
    fun legacyShareArchiveRequestWithoutCodecsIsRejected() {
        val legacy = LegacyArchiveDownloadRequest(
            entries = listOf(FolderSpanArchiveEntryRequest("/a", "a", 1L)),
        )

        val decoded = ProtoBufCodec.decode<FolderSpanArchiveDownloadRequest>(ProtoBufCodec.encode(legacy))

        assertFailsWith<IllegalArgumentException> {
            FolderSpanArchiveCodec.validateDownloadRequest(decoded)
        }
    }

    @Test
    fun shareArchiveRequiresCurrentCodecCapabilitiesAndPrefersZstd() {
        assertFailsWith<IllegalArgumentException> {
            selectShareArchiveStreamOptions(
                FolderSpanArchiveDownloadRequest(
                    entries = emptyList(),
                    acceptedCodecs = emptyList(),
                )
            )
        }

        val current = selectShareArchiveStreamOptions(
            FolderSpanArchiveDownloadRequest(
                entries = emptyList(),
                acceptedCodecs = listOf(
                    FolderSpanArchiveCompressionCodec.ZSTD,
                    FolderSpanArchiveCompressionCodec.NONE,
                ),
            )
        )
        val uncompressed = selectShareArchiveStreamOptions(
            FolderSpanArchiveDownloadRequest(
                entries = emptyList(),
                acceptedCodecs = listOf(FolderSpanArchiveCompressionCodec.NONE),
            )
        )

        assertEquals(FolderSpanArchiveCompressionCodec.ZSTD, current.codec)
        assertEquals(FolderSpanArchiveCompressionCodec.NONE, uncompressed.codec)
        assertFailsWith<ParameterErrorException> {
            selectShareArchiveStreamOptions(
                FolderSpanArchiveDownloadRequest(
                    entries = emptyList(),
                    acceptedCodecs = listOf(99),
                )
            )
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
private data class LegacyArchiveDownloadRequest(
    @ProtoNumber(1) val entries: List<FolderSpanArchiveEntryRequest>,
)
