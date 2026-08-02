package com.folderspan.extensions

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.security.joinValidatedTransferPath
import com.folderspan.security.relativePathWithinEndpointRoot
import com.folderspan.ui.state.main.TaskRuntimeEndpointRef

fun FileSimpleInfo.fileOperationKey(): String {
    return "${protocol.name}:$protocolId:$path"
}

internal fun FileSimpleInfo.toCopyDestination(
    sourceRoot: FileSimpleInfo,
    targetRoot: FileSimpleInfo,
    sourceSeparator: String,
    targetSeparator: String,
): FileSimpleInfo {
    val relativePath = relativePathWithinEndpointRoot(
        authorizedRoot = sourceRoot.path,
        targetPath = path,
        separator = sourceSeparator,
    )
    return withCopy(
        path = joinValidatedTransferPath(
            rootPath = targetRoot.path,
            relativePath = relativePath,
            separator = targetSeparator,
        ),
        protocol = targetRoot.protocol,
        protocolId = targetRoot.protocolId,
    )
}

internal fun FileSimpleInfo.toEndpointRef(): TaskRuntimeEndpointRef {
    return TaskRuntimeEndpointRef(
        protocol = protocol,
        protocolId = protocolId,
        path = path,
    )
}

internal fun FileSimpleInfo.withSharedProtocol(root: FileSimpleInfo): FileSimpleInfo {
    return withCopy(
        protocol = root.protocol,
        protocolId = root.protocolId,
    )
}

internal fun FileSimpleInfo.normalizeWebRtcRemoteProtocolId(remoteId: String): FileSimpleInfo {
    if (protocol != FileProtocol.Device || remoteId.isBlank() || protocolId == remoteId) {
        return this
    }
    return withCopy(protocolId = remoteId)
}
