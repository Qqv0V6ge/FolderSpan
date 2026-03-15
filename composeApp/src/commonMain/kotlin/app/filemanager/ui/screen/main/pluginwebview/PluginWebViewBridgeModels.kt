package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.data.file.FileInfo
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.PathInfo
import app.filemanager.service.data.SerializableColorScheme
import kotlinx.serialization.SerialName
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PluginBridgeRequest(
    @ProtoNumber(1) val action: String = "",
    @ProtoNumber(2) val path: String? = null,
    @ProtoNumber(3) val fileName: String? = null,
    @ProtoNumber(4) val file: String? = null,
    @ProtoNumber(5) val oldName: String? = null,
    @ProtoNumber(6) val newName: String? = null,
    @ProtoNumber(7) val start: Long? = null,
    @ProtoNumber(8) val end: Long? = null,
    @ProtoNumber(9) val chunkSize: Long? = null,
    @ProtoNumber(10) val fileSize: Long? = null,
    @ProtoNumber(11) val data: ByteArray? = null,
    @ProtoNumber(12) val offset: Long? = null,
    @ProtoNumber(13) val content: String? = null,
    @ProtoNumber(14) val key: String? = null,
    @ProtoNumber(15) val prefix: String? = null,
    @ProtoNumber(16) val limit: Long? = null,
    @ProtoNumber(17) val cursor: String? = null,
    @ProtoNumber(18) val boolValue: Boolean? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PluginBridgeResponse(
    @ProtoNumber(1) val success: Boolean,
    @ProtoNumber(2) val error: String? = null,
    @ProtoNumber(3) val stringValue: String? = null,
    @ProtoNumber(4) val boolValue: Boolean? = null,
    @ProtoNumber(5) val longValue: Long? = null,
    @ProtoNumber(6) val bytesValue: ByteArray? = null,
    @ProtoNumber(7) val fileSimpleInfo: FileSimpleInfo? = null,
    @ProtoNumber(8) val fileSimpleInfoList: List<FileSimpleInfo> = emptyList(),
    @ProtoNumber(9) val fileInfo: FileInfo? = null,
    @ProtoNumber(10) val pathInfoList: List<PathInfo> = emptyList(),
    @ProtoNumber(11) val stringList: List<String> = emptyList(),
    @ProtoNumber(12) val flowItems: List<PluginBridgeFlowItem> = emptyList(),
    @ProtoNumber(13) val colorScheme: SerializableColorScheme? = null,
    @ProtoNumber(14) val socketDevice: PluginBridgeSocketDevice? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PluginBridgeFlowItem(
    @ProtoNumber(1) val success: Boolean,
    @ProtoNumber(2) val error: String? = null,
    @ProtoNumber(3) val fileSimpleInfoList: List<FileSimpleInfo> = emptyList(),
    @ProtoNumber(4) val chunkIndex: Long? = null,
    @ProtoNumber(5) val chunkBytes: ByteArray? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class PluginBridgeSocketDevice(
    @ProtoNumber(1) val id: String,
    @ProtoNumber(2) val name: String,
    @ProtoNumber(3) val pathSeparator: String,
    @ProtoNumber(4) val host: String,
    @ProtoNumber(5) val port: Int,
    @ProtoNumber(6) val type: String,
    @ProtoNumber(7) @SerialName("connect_type") val connectType: String,
)
