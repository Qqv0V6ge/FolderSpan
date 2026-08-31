package com.folderspan.service.http.archive

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

object FolderSpanArchiveVersion {
    const val V1 = 1
    const val V2 = 2

    fun requireKnown(value: Int): Int {
        require(value == V1 || value == V2) { "unsupported FSAR version: $value" }
        return value
    }
}

object FolderSpanArchiveCompressionCodec {
    const val NONE = 0
    const val ZSTD = 1

    fun requireKnown(value: Int): Int {
        require(value == NONE || value == ZSTD) { "unsupported FSAR compression codec: $value" }
        return value
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FolderSpanArchiveStreamCapabilities(
    @ProtoNumber(1) val versions: List<Int> = emptyList(),
    @ProtoNumber(2) val codecs: List<Int> = emptyList(),
    @ProtoNumber(3) val maxEntries: Int = 0,
    @ProtoNumber(4) val maxFileBytes: Long = 0L,
    @ProtoNumber(5) val maxBatchBytes: Long = 0L,
) {
    fun normalized(): FolderSpanArchiveStreamCapabilities {
        val knownVersions = versions.distinct().filter { value ->
            value == FolderSpanArchiveVersion.V1 || value == FolderSpanArchiveVersion.V2
        }
        val knownCodecs = codecs.distinct().filter { value ->
            value == FolderSpanArchiveCompressionCodec.NONE || value == FolderSpanArchiveCompressionCodec.ZSTD
        }
        require(maxEntries >= 0) { "archive maxEntries must be non-negative" }
        require(maxFileBytes >= 0L) { "archive maxFileBytes must be non-negative" }
        require(maxBatchBytes >= 0L) { "archive maxBatchBytes must be non-negative" }
        return copy(versions = knownVersions, codecs = knownCodecs)
    }

    fun supports(options: FolderSpanArchiveStreamOptions): Boolean =
        versions.contains(options.version) && codecs.contains(options.codec)

    companion object {
        fun unsupported(): FolderSpanArchiveStreamCapabilities = FolderSpanArchiveStreamCapabilities()

        fun local(): FolderSpanArchiveStreamCapabilities = FolderSpanArchiveStreamCapabilities(
            versions = listOf(FolderSpanArchiveVersion.V2),
            codecs = FolderSpanArchivePlatformCompression.supportedCodecs.toList().sorted(),
            maxEntries = FOLDER_SPAN_ARCHIVE_MAX_ENTRIES,
            maxFileBytes = FOLDER_SPAN_ARCHIVE_SMALL_FILE_THRESHOLD_BYTES,
            maxBatchBytes = FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES,
        )
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FolderSpanArchiveStreamOptions(
    @ProtoNumber(1) val version: Int = FolderSpanArchiveVersion.V2,
    @ProtoNumber(2) val codec: Int = FolderSpanArchiveCompressionCodec.NONE,
) {
    fun validated(): FolderSpanArchiveStreamOptions {
        FolderSpanArchiveVersion.requireKnown(version)
        FolderSpanArchiveCompressionCodec.requireKnown(codec)
        require(version == FolderSpanArchiveVersion.V2 || codec == FolderSpanArchiveCompressionCodec.NONE) {
            "FSAR1 only supports uncompressed streams"
        }
        return this
    }
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class FolderSpanArchiveStreamHeader(
    @ProtoNumber(1) val codec: Int = FolderSpanArchiveCompressionCodec.NONE,
    @ProtoNumber(2) val entryCount: Int,
    @ProtoNumber(3) val declaredFileBytes: Long,
    @ProtoNumber(4) val declaredFrameBytes: Long,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FolderSpanArchiveReadRequest(
    @ProtoNumber(1) val entries: List<FolderSpanArchiveEntryRequest>,
    @ProtoNumber(2) val options: FolderSpanArchiveStreamOptions,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FolderSpanArchiveWriteRequest(
    @ProtoNumber(1) val destinationRootPath: String,
    @ProtoNumber(2) val expectedEntries: Int,
    @ProtoNumber(3) val expectedFileBytes: Long,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class FolderSpanArchiveTransferResult(
    @ProtoNumber(1) val completedRelativePaths: List<String> = emptyList(),
    @ProtoNumber(2) val committedFileBytes: Long = 0L,
)

class FolderSpanArchiveUnsupportedException(
    message: String = "archive streaming is not supported by this device transport",
) : UnsupportedOperationException(message)

class FolderSpanArchiveRemoteWriteException(
    message: String,
    val partialResult: FolderSpanArchiveTransferResult,
) : Exception(message)
