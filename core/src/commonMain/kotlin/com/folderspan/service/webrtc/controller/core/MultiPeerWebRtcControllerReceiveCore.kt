package com.folderspan.service.webrtc.controller.core

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.bookmark.DeviceBookmarkService
import com.folderspan.service.data.*
import com.folderspan.service.file.DeviceFileCopyService
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.http.archive.ArchiveEntryExtractor
import com.folderspan.service.http.archive.ArchiveStreamDecoder
import com.folderspan.service.http.archive.ArchiveStreamEncoder
import com.folderspan.service.http.archive.FOLDER_SPAN_ARCHIVE_BUFFER_BYTES
import com.folderspan.service.http.archive.FOLDER_SPAN_ARCHIVE_MAX_ENTRIES
import com.folderspan.service.http.archive.FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES
import com.folderspan.service.http.archive.FolderSpanArchiveEntryRequest
import com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities
import com.folderspan.service.http.archive.FolderSpanArchiveStreamException
import com.folderspan.service.http.archive.FolderSpanArchiveTransferResult
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_CHUNK_BYTES
import com.folderspan.service.message.DeviceMessageBeginResult
import com.folderspan.service.message.DeviceMessageMetadata
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.WebRtcDeviceMessageBeginResponse
import com.folderspan.service.webrtc.decodeWebRtcDeviceMessageBodyFrame
import com.folderspan.service.webrtc.encodeWebRtcDeviceMessageBeginResponse
import com.folderspan.service.webrtc.encodeWebRtcDeviceMessageError
import com.folderspan.service.webrtc.models.*
import com.folderspan.service.webrtc.transfer.*
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.ProtoBufCodec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.time.Duration.Companion.milliseconds
import strings.AppStrings

@OptIn(ExperimentalSerializationApi::class)
abstract class MultiPeerWebRtcControllerReceiveCore(
    scope: CoroutineScope,
    pathService: DevicePathService? = null,
    bookmarkService: DeviceBookmarkService? = null,
    fileService: DeviceFileService? = null,
    fileCopyService: DeviceFileCopyService? = null,
    themeProvider: ((Boolean) -> DeviceThemeResponse)? = null,
    incomingFileChunkWriterFactory: IncomingFileChunkWriterFactory? = null,
) : MultiPeerWebRtcControllerSendCore(
    scope = scope,
    pathService = pathService,
    bookmarkService = bookmarkService,
    fileService = fileService,
    fileCopyService = fileCopyService,
    themeProvider = themeProvider,
    incomingFileChunkWriterFactory = incomingFileChunkWriterFactory,
) {
    override suspend fun handleIncomingData(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?
    ) {
        if (payload.isEmpty()) return
        when (payload[0]) {
            frameKeepAlive -> return
            frameMeta -> handleMetaFrame(session, payload)
            frameChunk -> handleChunkFrame(session, payload, role, label, streamInfo)
            frameDeviceRpc -> handleDeviceRpcFrame(session, payload)
            frameCopyProgress -> handleCopyProgressFrame(payload)
            frameTransport -> handleTransportFrame(session, payload, role, label)
            frameFileStreamControl -> handleFileStreamControlFrame(session, payload)
            frameDeviceMessageBody -> handleDeviceMessageBodyFrame(session, payload, role)
            frameArchive -> handleArchiveFrame(session, payload)
        }
    }

    private suspend fun handleArchiveFrame(session: PeerSession, payload: ByteArray) {
        val frame = runCatching {
            decodeWebRtcArchiveFrame(payload.copyOfRange(1, payload.size))
        }.getOrElse { return }
        val key = webRtcArchiveTransferKey(session.remoteId, frame.transferId)
        if (frame.type == WebRtcArchiveFrameType.Cancel) {
            val channel = archiveFrameChannelMutex.withLock { archiveFrameChannels.remove(key) }
            channel?.close(CancellationException(frame.errorMessage.ifBlank { "archive transfer cancelled" }))
            archiveTransferJobMutex.withLock { archiveTransferJobs.remove(key) }?.cancel()
            return
        }
        val channel = archiveFrameChannelMutex.withLock { archiveFrameChannels[key] } ?: return
        channel.send(frame)
    }

    private suspend fun handleDeviceMessageBodyFrame(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
    ) {
        if (role != ChannelRole.Control && role != ChannelRole.Legacy) return
        val (identity, coordinator) = runCatching {
            requireIncomingDeviceMessageEndpoint(session)
        }.getOrElse { return }
        if (payload.size > DEVICE_MESSAGE_MAX_CHUNK_BYTES + 513) return
        val frame = runCatching {
            decodeWebRtcDeviceMessageBodyFrame(payload.copyOfRange(1, payload.size))
        }.getOrElse { return }
        runCatching {
            coordinator.appendChunk(
                endpointIdentity = identity,
                messageId = frame.messageId,
                chunkIndex = frame.chunkIndex,
                chunk = frame.bodyChunk,
            )
        }.onFailure {
            coordinator.discardTransfer(identity, frame.messageId)
        }
    }

    private suspend fun handleCopyProgressFrame(payload: ByteArray) {
        val envelope = runCatching {
            decodeWebRtcCopyProgressEnvelope(payload.copyOfRange(1, payload.size))
        }.getOrElse { error ->
            LogKit.w("${AppStrings.ui_webrtc_copy_progress_frame_decode_failed}: ${error.message}")
            return
        }
        val channel = pendingCopyProgressMutex.withLock {
            pendingCopyProgressChannels[envelope.requestId]
        } ?: return
        channel.trySend(envelope.progress)
        if (envelope.progress.done) {
            pendingCopyProgressMutex.withLock {
                pendingCopyProgressChannels.remove(envelope.requestId)
            }
            channel.close()
        }
    }

    private suspend fun handleFileStreamControlFrame(session: PeerSession, payload: ByteArray) {
        val envelope = runCatching {
            decodeWebRtcFileStreamControlEnvelope(payload.copyOfRange(1, payload.size))
        }.getOrElse { error ->
            LogKit.w(
                "${AppStrings.ui_webrtc_file_stream_control_frame_decode_failed}: " +
                    "remote=${session.remoteId} msg=${error.message}"
            )
            return
        }
        if (
            envelope.type == WebRtcFileStreamControlType.PayloadReady ||
            envelope.type == WebRtcFileStreamControlType.TransferResult ||
            envelope.type == WebRtcFileStreamControlType.PayloadComplete ||
            envelope.type.isTransferControlCommand() ||
            envelope.type.isTransferControlResult()
        ) {
            LogKit.i(
                "${AppStrings.ui_webrtc_file_stream_control_frame_received}: " +
                    "remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} success=${envelope.success} error=${envelope.errorMessage}"
            )
        }

        when (envelope.type) {
            WebRtcFileStreamControlType.PrepareReceive -> handlePrepareReceiveFileRequest(session, envelope)
            WebRtcFileStreamControlType.PrepareReceiveResult,
            WebRtcFileStreamControlType.RequestSendResult -> {
                pendingFileStreamReadyMutex.withLock {
                    pendingFileStreamReady.remove(envelope.transferId)
                }?.complete(envelope)
            }
            WebRtcFileStreamControlType.PayloadReady -> {
                pendingFileStreamPayloadReadyMutex.withLock {
                    pendingFileStreamPayloadReady.remove(envelope.transferId)
                }?.complete(envelope)
            }
            WebRtcFileStreamControlType.RequestSend -> handleRequestSendFile(session, envelope)
            WebRtcFileStreamControlType.PayloadComplete -> handlePayloadComplete(session, envelope)
            WebRtcFileStreamControlType.TransferResult -> {
                pendingFileStreamResultMutex.withLock {
                    pendingFileStreamResults[envelope.transferId]
                }?.trySend(envelope)
            }
            WebRtcFileStreamControlType.PauseTransfer,
            WebRtcFileStreamControlType.ResumeTransfer,
            WebRtcFileStreamControlType.CancelTransfer -> handleTransferControlCommand(session, envelope)
            WebRtcFileStreamControlType.PauseTransferResult,
            WebRtcFileStreamControlType.ResumeTransferResult,
            WebRtcFileStreamControlType.CancelTransferResult -> {
                pendingFileStreamControlResultMutex.withLock {
                    pendingFileStreamControlResults.remove(
                        buildWebRtcFileStreamControlResultKey(envelope.transferId, envelope.type)
                    )
                }?.complete(envelope)
            }
        }
    }

    private suspend fun handlePrepareReceiveFileRequest(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        if (pathService?.isAuthorizedWebRtcPeerToken(envelope.authToken, session.remoteId) != true) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = AppStrings.ui_webrtc_auth_token_peer_mismatch,
                )
            )
            return
        }
        val service = fileService ?: run {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = AppStrings.ui_webrtc_file_rpc_disabled
                )
            )
            return
        }
        val validation = service.prepareStreamWrite(
            authToken = envelope.authToken,
            path = envelope.path,
            fileSize = envelope.fileSize,
        )
        if (validation.isFailure || !validation.getOrDefault(false)) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PrepareReceiveResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = validation.exceptionOrNull()?.message ?: AppStrings.webrtc_prepare_receive_failed
                )
            )
            return
        }
        val target = prepareIncomingFileTarget(
            finalPath = envelope.path,
            totalBytes = envelope.fileSize.coerceAtLeast(0L),
            transferId = envelope.transferId,
        )
        registerFileStreamTransferControl(
            transferId = envelope.transferId,
            remoteId = session.remoteId,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
        )
        session.receiveMutex.withLock {
            session.pendingIncomingFileTargets[envelope.transferId] = target
        }
        LogKit.i(
            "${AppStrings.ui_webrtc_receive_preparation_succeeded}: " +
                "remote=${session.remoteId} transferId=${envelope.transferId} " +
                "path=${envelope.path} size=${envelope.fileSize}"
        )
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.PrepareReceiveResult,
                transferId = envelope.transferId,
                success = true
            )
        )
    }

    private suspend fun handleRequestSendFile(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        if (pathService?.isAuthorizedWebRtcPeerToken(envelope.authToken, session.remoteId) != true) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = AppStrings.ui_webrtc_auth_token_peer_mismatch,
                )
            )
            return
        }
        val service = fileService ?: run {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = AppStrings.ui_webrtc_file_rpc_disabled
                )
            )
            return
        }
        val sourceResult = service.prepareStreamRead(envelope.authToken, envelope.path)
        val file = sourceResult.getOrElse { error ->
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.RequestSendResult,
                    transferId = envelope.transferId,
                    success = false,
                    errorMessage = error.message ?: AppStrings.ui_webrtc_send_prepare_failed
                )
            )
            return
        }
        val controlState = registerFileStreamTransferControl(
            transferId = envelope.transferId,
            remoteId = session.remoteId,
            direction = TransferDirection.Send,
            localSendsPayload = true,
        )
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.RequestSendResult,
                transferId = envelope.transferId,
                success = true,
                name = file.name,
                fileSize = file.size,
                mimeType = file.mineType
            )
        )
        val payloadReadyDeferred = registerPendingFileStreamPayloadReady(envelope.transferId)
        val resultChannel = registerPendingFileStreamResult(envelope.transferId)
        scope.launch(Dispatchers.Default) {
            try {
                val result = session.sendSemaphore.withPermit {
                    beginOutgoingTransfer(session)
                    try {
                        sendPreparedFile(
                            session = session,
                            file = file,
                            transferId = envelope.transferId,
                            awaitReceiverPayloadReady = payloadReadyDeferred,
                            awaitReceiverResult = resultChannel,
                            controlState = controlState,
                        )
                    } finally {
                        endOutgoingTransfer(session)
                    }
                }
                if (result.isFailure) {
                    LogKit.w(
                        "${AppStrings.ui_webrtc_remote_file_on_demand_send_failed}: " +
                            "remote=${session.remoteId} path=${envelope.path} " +
                            "transferId=${envelope.transferId} msg=${result.exceptionOrNull()?.message}"
                    )
                }
            } finally {
                pendingFileStreamPayloadReadyMutex.withLock {
                    pendingFileStreamPayloadReady.remove(envelope.transferId)
                }
                pendingFileStreamResultMutex.withLock {
                    pendingFileStreamResults.remove(envelope.transferId)
                }?.close()
                unregisterFileStreamTransferControl(envelope.transferId)
            }
        }
    }

    private suspend fun handleTransferControlCommand(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        val resultType = envelope.type.resultTypeForControl() ?: return
        val result = runCatching {
            applyTransferControlCommand(session, envelope)
        }.getOrElse { error ->
            Result.failure(error)
        }
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = resultType,
                transferId = envelope.transferId,
                success = result.isSuccess && result.getOrDefault(false),
                errorMessage = result.exceptionOrNull()?.message ?: ""
            )
        )
    }

    private suspend fun applyTransferControlCommand(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ): Result<Boolean> {
        val reason = envelope.errorMessage.ifBlank { AppStrings.message_task_cancelled }
        return when (envelope.type) {
            WebRtcFileStreamControlType.PauseTransfer -> {
                setFileStreamTransferPaused(envelope.transferId, paused = true)
                Result.success(true)
            }

            WebRtcFileStreamControlType.ResumeTransfer -> {
                setFileStreamTransferPaused(envelope.transferId, paused = false)
                Result.success(true)
            }

            WebRtcFileStreamControlType.CancelTransfer -> {
                cancelFileStreamTransferControl(envelope.transferId, reason)
                cancelIncomingFileStreamTransfer(
                    session = session,
                    transferId = envelope.transferId,
                    reason = reason,
                )
                Result.success(true)
            }

            else -> Result.failure(
                IllegalArgumentException(AppStrings.ui_webrtc_file_stream_control_type_unsupported)
            )
        }
    }

    private suspend fun handlePayloadComplete(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ) {
        val state = session.receiveMutex.withLock { session.receiveTransfers[envelope.transferId] } ?: return
        val completion = state.mutex.withLock {
            val missingRanges = state.receivedRangeTracker?.missingRanges(state.totalBytes).orEmpty()
            PayloadCompletionState(
                receivedBytes = state.receivedBytes,
                totalBytes = state.totalBytes,
                missingRanges = buildWebRtcFileStreamMissingRanges(missingRanges, state.totalBytes),
            )
        }
        if (completion.receivedBytes >= completion.totalBytes || completion.missingRanges.isEmpty()) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
            return
        }
        LogKit.w(
            "${AppStrings.ui_webrtc_file_missing_blocks_waiting_retransmission}: " +
                "remote=${session.remoteId} transferId=${state.rawTransferId} " +
                "received=${completion.receivedBytes}/${completion.totalBytes} missing=${completion.missingRanges.size}"
        )
        sendFileStreamControlEnvelope(
            session,
            WebRtcFileStreamControlEnvelope(
                type = WebRtcFileStreamControlType.TransferResult,
                transferId = state.rawTransferId,
                success = false,
                errorMessage = AppStrings.ui_webrtc_data_block_missing,
                missingRanges = completion.missingRanges,
            )
        )
    }

    private fun handleTransportFrame(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String
    ) {
        if (role != ChannelRole.Control && role != ChannelRole.Legacy) {
            LogKit.w("Ignore transport frame on non-control channel: remote=${session.remoteId} label=$label role=$role")
            return
        }
        val capabilities = runCatching {
            json.decodeFromString(
                WebRtcTransportCapabilities.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull()
        if (capabilities == null) {
            LogKit.w("Ignore invalid transport frame: remote=${session.remoteId} label=$label role=$role size=${payload.size}")
            return
        }
        val sanitized = sanitizeWebRtcTransportCapabilities(capabilities)
        session.remoteTransportCapabilities = sanitized
        LogKit.i(
            "Transport capabilities recv: remote=${session.remoteId} platform=${sanitized.platformType} " +
                "profile=${sanitized.profileLabel} streams=${sanitized.maxStreams} " +
                "chunk=${sanitized.maxChunkPayloadBytes} queue=${sanitized.maxStreamQueueCapacity} " +
                "buffered=${sanitized.maxBufferedAmountLimit}/${sanitized.maxTotalBufferedAmountLimit} " +
                "delay=${sanitized.bufferedAmountDelayMs}ms frame=${sanitized.maxFrameBytes}"
        )
    }

    private suspend fun handleDeviceRpcFrame(session: PeerSession, payload: ByteArray) {
        val envelope = runCatching {
            decodeWebRtcDeviceRpcEnvelope(
                payload.copyOfRange(1, payload.size)
            )
        }.getOrElse { error ->
            LogKit.w(
                "${AppStrings.ui_webrtc_rpc_frame_decode_failed}: " +
                    "remote=${session.remoteId} msg=${error.message}"
            )
            return
        }

        if (envelope.isResponse) {
            val pending = pendingDeviceRpcMutex.withLock {
                pendingDeviceRpcRequests.remove(envelope.requestId)
            }
            pending?.complete(envelope)
            return
        }

        if (pathService?.isAuthorizedWebRtcPeerToken(envelope.authToken, session.remoteId) != true) {
            val message = if (
                envelope.method == WebRtcDeviceRpcMethod.BeginMessage ||
                envelope.method == WebRtcDeviceRpcMethod.CommitMessage
            ) {
                encodeWebRtcDeviceMessageError(
                    DeviceMessageTransferException(DeviceMessageTransferError.Unauthorized),
                )
            } else {
                AppStrings.ui_webrtc_auth_token_peer_mismatch
            }
            sendDeviceRpcError(session, envelope, message)
            return
        }

        val response = try {
            when (envelope.method) {
                WebRtcDeviceRpcMethod.RootPaths -> {
                    val service = pathService
                    val result = service.rootPaths(envelope.authToken)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: AppStrings.ui_webrtc_root_paths_fetch_failed
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.List -> {
                    val service = pathService
                    val request = ProtoBuf.decodeFromByteArray<ListRequest>(envelope.payload)
                    val result = service.list(envelope.authToken, request).toSerializableResult()
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(result)
                    )
                }

                WebRtcDeviceRpcMethod.Exists -> {
                    val service = pathService
                    val request = ProtoBuf.decodeFromByteArray<PathExistsRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.exists(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CreateDirectory -> {
                    val service = pathService
                    val request = ProtoBuf.decodeFromByteArray<CreateDirectoryRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.createDirectory(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.DeleteDirectory -> {
                    val service = pathService
                    val request = ProtoBuf.decodeFromByteArray<DeleteDirectoryRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.deleteDirectory(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetBookmarks -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(
                        session,
                        envelope,
                        AppStrings.ui_webrtc_bookmark_rpc_disabled,
                    )
                    val result = service.getBookmarks(envelope.authToken)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: AppStrings.ui_webrtc_bookmarks_fetch_failed
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.CreateBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_bookmark_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<CreateBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.createBookmark(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.UpdateBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_bookmark_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<UpdateBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.updateBookmark(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.DeleteBookmark -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_bookmark_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<DeleteBookmarkRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.deleteBookmark(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.ReorderBookmarks -> {
                    val service = bookmarkService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_bookmark_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<ReorderBookmarksRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.reorderBookmarks(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.RenameFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<RenameRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.renames(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CreateFolders -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<CreateFolderRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.createFolders(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CreateFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<CreateFileRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.createFiles(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.DeleteFiles -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<DeleteRequest>(envelope.payload)
                    encodeBatchBooleanDeviceRpcResponse(envelope, service.deletes(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.WriteBytes -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<WriteBytesRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.writeBytes(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.ReadBytes -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<ReadBytesRequest>(envelope.payload)
                    val result = service.readBytes(envelope.authToken, request)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: AppStrings.file_read_failed
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
                        )
                    }
                }

                WebRtcDeviceRpcMethod.ArchiveCapabilities -> {
                    fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBufCodec.encode(FolderSpanArchiveStreamCapabilities.local()),
                    )
                }

                WebRtcDeviceRpcMethod.ArchiveRead -> {
                    fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val open = ProtoBufCodec.decode<WebRtcArchiveReadOpen>(envelope.payload)
                    require(open.transferId.isNotBlank()) { "archive transfer id is empty" }
                    require(FolderSpanArchiveStreamCapabilities.local().supports(open.request.options)) {
                        "requested archive options are unavailable"
                    }
                    startOutgoingArchiveRead(session, envelope.authToken, open)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                    )
                }

                WebRtcDeviceRpcMethod.ArchiveWrite -> {
                    fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val open = ProtoBufCodec.decode<WebRtcArchiveWriteOpen>(envelope.payload)
                    require(open.transferId.isNotBlank()) { "archive transfer id is empty" }
                    startIncomingArchiveWrite(session, envelope.authToken, open)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                    )
                }

                WebRtcDeviceRpcMethod.GetFileByPath -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathRequest>(envelope.payload)
                    encodeFileSimpleInfoDeviceRpcResponse(envelope, service.getFileByPath(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetFileByPathAndName -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathAndNameRequest>(envelope.payload)
                    encodeFileSimpleInfoDeviceRpcResponse(envelope, service.getFileByPathAndName(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetFileInfoByPath -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathRequest>(envelope.payload)
                    encodeFileInfoDeviceRpcResponse(envelope, service.getFileInfoByPath(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetFileInfoByPathAndName -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<GetFileByPathAndNameRequest>(envelope.payload)
                    encodeFileInfoDeviceRpcResponse(envelope, service.getFileInfoByPathAndName(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.ReadFileLines -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<ReadFileLinesRequest>(envelope.payload)
                    val result = service.readFileLines(envelope.authToken, request)
                    if (result.isFailure) {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            errorMessage = result.exceptionOrNull()?.message ?: AppStrings.ui_webrtc_file_lines_read_failed
                        )
                    } else {
                        WebRtcDeviceRpcEnvelope(
                            requestId = envelope.requestId,
                            method = envelope.method,
                            isResponse = true,
                            payload = ProtoBuf.encodeToByteArray(result.getOrDefault(emptyList()))
                        )
                    }
                }

                WebRtcDeviceRpcMethod.AppendToFile -> {
                    val service = fileService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_file_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<AppendToFileRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.appendToFile(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.CopyPath -> {
                    val service = fileCopyService
                        ?: return sendDeviceRpcError(session, envelope, DEVICE_COPY_RPC_UNAVAILABLE_MESSAGE)
                    val request = ProtoBuf.decodeFromByteArray<CopyPathRequest>(envelope.payload)
                    scope.launch {
                        service.copyPath(envelope.authToken, request) { progress ->
                            sendCopyProgressEnvelope(
                                session = session,
                                envelope = WebRtcCopyProgressEnvelope(
                                    requestId = request.requestId,
                                    progress = progress,
                                )
                            )
                        }
                    }
                    encodeBooleanDeviceRpcResponse(envelope, Result.success(true))
                }

                WebRtcDeviceRpcMethod.ControlCopy -> {
                    val service = fileCopyService ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_copy_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<CopyPathControlRequest>(envelope.payload)
                    encodeBooleanDeviceRpcResponse(envelope, service.controlCopy(envelope.authToken, request))
                }

                WebRtcDeviceRpcMethod.GetTheme -> {
                    val provider = themeProvider ?: return sendDeviceRpcError(session, envelope, AppStrings.ui_webrtc_theme_rpc_disabled)
                    val request = ProtoBuf.decodeFromByteArray<DeviceThemeRequest>(envelope.payload)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(provider(request.isDark))
                    )
                }

                WebRtcDeviceRpcMethod.BeginMessage -> {
                    val (identity, coordinator) = requireIncomingDeviceMessageEndpoint(session)
                    val metadata = ProtoBuf.decodeFromByteArray<DeviceMessageMetadata>(envelope.payload)
                    val beginResponse = when (val result = coordinator.begin(identity, metadata)) {
                        DeviceMessageBeginResult.Ready -> WebRtcDeviceMessageBeginResponse()
                        is DeviceMessageBeginResult.AlreadyPersisted -> WebRtcDeviceMessageBeginResponse(
                            alreadyPersisted = true,
                            receipt = result.receipt,
                        )
                    }
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = encodeWebRtcDeviceMessageBeginResponse(beginResponse),
                    )
                }

                WebRtcDeviceRpcMethod.CommitMessage -> {
                    val (identity, coordinator) = requireIncomingDeviceMessageEndpoint(session)
                    val messageId = envelope.payload.decodeToString(throwOnInvalidSequence = true)
                    val receipt = coordinator.commit(identity, messageId)
                    WebRtcDeviceRpcEnvelope(
                        requestId = envelope.requestId,
                        method = envelope.method,
                        isResponse = true,
                        payload = ProtoBuf.encodeToByteArray(receipt),
                    )
                }
            }
        } catch (error: Throwable) {
            WebRtcDeviceRpcEnvelope(
                requestId = envelope.requestId,
                method = envelope.method,
                isResponse = true,
                errorMessage = if (
                    envelope.method == WebRtcDeviceRpcMethod.BeginMessage ||
                    envelope.method == WebRtcDeviceRpcMethod.CommitMessage
                ) {
                    encodeWebRtcDeviceMessageError(error)
                } else {
                    error.message ?: AppStrings.ui_webrtc_device_rpc_processing_failed
                }
            )
        }

        sendDeviceRpcEnvelope(session, response)
    }

    private suspend fun startOutgoingArchiveRead(
        session: PeerSession,
        authToken: String,
        open: WebRtcArchiveReadOpen,
    ) {
        val key = webRtcArchiveTransferKey(session.remoteId, open.transferId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var sequence = 0
            var trailer = WebRtcArchiveTransferTrailer(FolderSpanArchiveTransferResult())
            try {
                ArchiveStreamEncoder.encode(
                    entries = open.request.entries,
                    options = open.request.options,
                    readFileChunks = { entry -> webRtcArchiveFileChunks(authToken, entry) },
                ).collect { chunk ->
                    check(
                        sendArchiveFrame(
                            session.remoteId,
                            WebRtcArchiveFrame(
                                transferId = open.transferId,
                                type = WebRtcArchiveFrameType.Chunk,
                                sequence = sequence++,
                                payload = chunk,
                            ),
                        )
                    ) { "archive DataChannel closed" }
                }
                trailer = WebRtcArchiveTransferTrailer(
                    FolderSpanArchiveTransferResult(
                        completedRelativePaths = open.request.entries.map { it.relativePath },
                        committedFileBytes = open.request.entries.filterNot { it.directory }.sumOf { it.size },
                    )
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                trailer = WebRtcArchiveTransferTrailer(
                    result = FolderSpanArchiveTransferResult(),
                    errorMessage = error.message.orEmpty().ifBlank { "archive read failed" },
                )
            } finally {
                runCatching {
                    sendArchiveFrame(
                        session.remoteId,
                        WebRtcArchiveFrame(
                            transferId = open.transferId,
                            type = WebRtcArchiveFrameType.Result,
                            sequence = sequence,
                            payload = ProtoBufCodec.encode(trailer),
                        ),
                    )
                }
                archiveTransferJobMutex.withLock { archiveTransferJobs.remove(key) }
            }
        }
        archiveTransferJobMutex.withLock {
            check(archiveTransferJobs.put(key, job) == null) { "archive transfer already exists" }
        }
        job.start()
    }

    private suspend fun webRtcArchiveFileChunks(
        authToken: String,
        entry: FolderSpanArchiveEntryRequest,
    ): Flow<ByteArray> {
        if (entry.directory) return emptyFlow()
        val service = checkNotNull(fileService) { "file service is unavailable" }
        val prepared = service.prepareStreamRead(authToken, entry.sourcePath).getOrThrow()
        require(!prepared.isDirectory && prepared.size == entry.size) {
            "archive source changed while planning: ${entry.relativePath}"
        }
        return flow {
            FileUtils.readFileChunks(
                permission = FileAccessPermission.Allowed,
                path = entry.sourcePath,
                chunkSize = FOLDER_SPAN_ARCHIVE_BUFFER_BYTES.toLong(),
            ).collect { item ->
                val chunk = item.getOrThrow().second
                if (chunk.isNotEmpty()) emit(chunk)
            }
        }
    }

    private suspend fun startIncomingArchiveWrite(
        session: PeerSession,
        authToken: String,
        open: WebRtcArchiveWriteOpen,
    ) {
        val request = open.request
        require(request.destinationRootPath.isNotBlank()) { "archive destination root is empty" }
        require(request.expectedEntries in 1..FOLDER_SPAN_ARCHIVE_MAX_ENTRIES) {
            "archive entry count exceeds limit"
        }
        require(request.expectedFileBytes in 0..FOLDER_SPAN_ARCHIVE_MAX_PAYLOAD_BYTES) {
            "archive file bytes exceed limit"
        }
        val frames = registerArchiveFrameChannel(session.remoteId, open.transferId)
        val key = webRtcArchiveTransferKey(session.remoteId, open.transferId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var trailer = WebRtcArchiveTransferTrailer(FolderSpanArchiveTransferResult())
            try {
                val sequence = WebRtcArchiveFrameSequence()
                val result = ArchiveStreamDecoder.decode(
                    chunks = flow {
                        while (true) {
                            val frame = frames.receive()
                            when (frame.type) {
                                WebRtcArchiveFrameType.Chunk -> {
                                    sequence.acceptChunk(frame)
                                    emit(frame.payload)
                                }
                                WebRtcArchiveFrameType.Complete -> {
                                    sequence.acceptTerminal(frame, WebRtcArchiveFrameType.Complete)
                                    break
                                }
                                else -> throw IllegalArgumentException("unexpected archive upload frame")
                            }
                        }
                    },
                    sink = ArchiveEntryExtractor(
                        scope = this,
                        destinationRootPath = request.destinationRootPath,
                        prepareDirectory = { path ->
                            val service = checkNotNull(fileService)
                            val created = service.createFolders(
                                authToken,
                                CreateFolderRequest(listOf(path)),
                            ).getOrThrow().single().getOrThrow()
                            check(created) { "archive directory creation failed: $path" }
                        },
                        prepareFile = { path, size ->
                            checkNotNull(fileService).prepareStreamWrite(authToken, path, size).getOrThrow()
                        },
                    ),
                )
                require(result.completedRelativePaths.size == request.expectedEntries) {
                    "archive committed entry count does not match request"
                }
                require(result.committedFileBytes == request.expectedFileBytes) {
                    "archive committed bytes do not match request"
                }
                trailer = WebRtcArchiveTransferTrailer(result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: FolderSpanArchiveStreamException) {
                trailer = WebRtcArchiveTransferTrailer(
                    result = error.partialResult,
                    errorMessage = error.message.orEmpty().ifBlank { "archive extraction failed" },
                )
            } catch (error: Throwable) {
                trailer = WebRtcArchiveTransferTrailer(
                    result = FolderSpanArchiveTransferResult(),
                    errorMessage = error.message.orEmpty().ifBlank { "archive extraction failed" },
                )
            } finally {
                runCatching {
                    sendArchiveFrame(
                        session.remoteId,
                        WebRtcArchiveFrame(
                            transferId = open.transferId,
                            type = WebRtcArchiveFrameType.Result,
                            payload = ProtoBufCodec.encode(trailer),
                        ),
                    )
                }
                removeArchiveFrameChannel(session.remoteId, open.transferId)
                archiveTransferJobMutex.withLock { archiveTransferJobs.remove(key) }
            }
        }
        archiveTransferJobMutex.withLock {
            check(archiveTransferJobs.put(key, job) == null) { "archive transfer already exists" }
        }
        job.start()
    }

    private fun encodeBooleanDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<Boolean>,
    ): WebRtcDeviceRpcEnvelope {
        return WebRtcDeviceRpcEnvelope(
            requestId = requestEnvelope.requestId,
            method = requestEnvelope.method,
            isResponse = true,
            payload = ProtoBuf.encodeToByteArray(result.toSerializableResult())
        )
    }

    private fun encodeBatchBooleanDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<List<Result<Boolean>>>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: AppStrings.ui_webrtc_file_operation_failed
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(
                    result.getOrDefault(emptyList()).map { item -> item.toSerializableResult() }
                )
            )
        }
    }

    private fun encodeFileSimpleInfoDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<FileSimpleInfo>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: AppStrings.ui_webrtc_file_info_fetch_failed
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
            )
        }
    }

    private fun encodeFileInfoDeviceRpcResponse(
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        result: Result<FileInfo>,
    ): WebRtcDeviceRpcEnvelope {
        return if (result.isFailure) {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = result.exceptionOrNull()?.message ?: AppStrings.ui_webrtc_file_details_fetch_failed
            )
        } else {
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                payload = ProtoBuf.encodeToByteArray(result.getOrThrow())
            )
        }
    }

    private suspend fun sendDeviceRpcEnvelope(session: PeerSession, envelope: WebRtcDeviceRpcEnvelope) {
        val channel = session.primaryChannel() ?: return
        val frame = buildDeviceRpcFrame(envelope).getOrElse { error ->
            LogKit.w(
                "${AppStrings.ui_webrtc_oversized_device_rpc_response_dropped}: " +
                    "remote=${session.remoteId} requestId=${envelope.requestId} " +
                    "method=${envelope.method} error=${error.message}"
            )
            return
        }
        if (!sendFrameWithBackpressure(channel, frame)) {
            LogKit.w(
                "${AppStrings.ui_webrtc_device_rpc_response_send_failed}: " +
                    "remote=${session.remoteId} requestId=${envelope.requestId}"
            )
        }
    }

    private suspend fun sendCopyProgressEnvelope(session: PeerSession, envelope: WebRtcCopyProgressEnvelope) {
        val channel = session.primaryChannel() ?: return
        val frame = wrapFrame(frameCopyProgress, encodeWebRtcCopyProgressEnvelope(envelope))
        if (!sendFrameWithBackpressure(channel, frame)) {
            LogKit.w(
                "${AppStrings.ui_webrtc_copy_progress_send_failed}: " +
                    "remote=${session.remoteId} requestId=${envelope.requestId}"
            )
        }
    }

    override suspend fun sendFileStreamControlEnvelope(
        session: PeerSession,
        envelope: WebRtcFileStreamControlEnvelope,
    ): Boolean {
        val channel = session.primaryChannel()
        if (channel == null) {
            LogKit.w(
                "${AppStrings.ui_webrtc_file_stream_control_message_send_failed}: " +
                    "remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} reason=no-primary-channel"
            )
            return false
        }
        val frame = wrapFrame(frameFileStreamControl, encodeWebRtcFileStreamControlEnvelope(envelope))
        if (!sendFrameWithBackpressure(channel, frame)) {
            LogKit.w(
                "${AppStrings.ui_webrtc_file_stream_control_message_send_failed}: " +
                    "remote=${session.remoteId} transferId=${envelope.transferId} type=${envelope.type}"
            )
            return false
        } else if (
            envelope.type == WebRtcFileStreamControlType.PayloadReady ||
            envelope.type == WebRtcFileStreamControlType.TransferResult ||
            envelope.type == WebRtcFileStreamControlType.PayloadComplete
        ) {
            LogKit.i(
                "${AppStrings.ui_webrtc_file_stream_control_message_send_succeeded}: " +
                    "remote=${session.remoteId} transferId=${envelope.transferId} " +
                    "type=${envelope.type} success=${envelope.success} error=${envelope.errorMessage}"
            )
        }
        return true
    }

    private suspend fun sendDeviceRpcError(
        session: PeerSession,
        requestEnvelope: WebRtcDeviceRpcEnvelope,
        message: String,
    ) {
        sendDeviceRpcEnvelope(
            session,
            WebRtcDeviceRpcEnvelope(
                requestId = requestEnvelope.requestId,
                method = requestEnvelope.method,
                isResponse = true,
                errorMessage = message
            )
        )
    }

    private suspend fun handleMetaFrame(session: PeerSession, payload: ByteArray) {
        val meta = runCatching {
            json.decodeFromString(
                FileMeta.serializer(),
                payload.decodeToString(startIndex = 1, endIndex = payload.size)
            )
        }.getOrNull() ?: return
        if (isFileStreamTransferCancelled(meta.id)) {
            LogKit.i(
                "${AppStrings.ui_webrtc_cancelled_transfer_metadata_ignored}: " +
                    "remote=${session.remoteId} transferId=${meta.id}"
            )
            return
        }

        val state = session.receiveMutex.withLock {
            if (session.receiveTransfers.containsKey(meta.id)) {
                return@withLock null
            }
            val incomingFileTarget = session.pendingIncomingFileTargets.remove(meta.id)
            val striped = meta.streams != null
            val rangeTracker = if (striped) {
                session.pendingStripedRanges.remove(meta.id)?.also { it.clampTo(meta.size) }
                    ?: ReceivedByteRangeTracker().apply { clampTo(meta.size) }
            } else {
                null
            }
            val receivedBytes = if (striped) rangeTracker?.totalBytes ?: 0L else 0L
            val tracker = SpeedTracker(::nowMs)
            tracker.start(receivedBytes)
            val newState = ReceiveTransferState(
                progressId = buildWebRtcTransferProgressId(session.remoteId, meta.id),
                rawTransferId = meta.id,
                name = meta.name,
                totalBytes = meta.size,
                tracker = tracker,
                striped = striped,
                incomingFileTarget = incomingFileTarget,
                receivedRangeTracker = rangeTracker,
                receivedBytes = receivedBytes,
                lastProgressBytes = receivedBytes,
                lastProgressAtMs = nowMs()
            )
            session.receiveTransfers[meta.id] = newState
            if (!striped) {
                session.receiveOrder.add(meta.id)
            }
            newState
        } ?: return

        registerFileStreamTransferControl(
            transferId = meta.id,
            remoteId = session.remoteId,
            direction = TransferDirection.Receive,
            localSendsPayload = false,
        )

        val (receivedBytes, snapshot) = state.mutex.withLock {
            state.receivedBytes to state.tracker.snapshot()
        }
        LogKit.i(
            "${AppStrings.ui_webrtc_file_metadata_received}: " +
                "remote=${session.remoteId} transferId=${meta.id} striped=${state.striped} " +
                "target=${state.incomingFileTarget?.finalPath ?: "<memory>"} pending=$receivedBytes/${meta.size}"
        )
        val prepareResult = state.incomingFileTarget?.prepare()
        if (prepareResult != null && (prepareResult.isFailure || !prepareResult.getOrDefault(false))) {
            val message = prepareResult.exceptionOrNull()?.message
                ?: AppStrings.webrtc_prepare_receive_failed
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = message,
                closeStreams = true,
            )
            if (state.striped) {
                sendFileStreamControlEnvelope(
                    session,
                    WebRtcFileStreamControlEnvelope(
                        type = WebRtcFileStreamControlType.PayloadReady,
                        transferId = meta.id,
                        success = false,
                        errorMessage = message,
                    )
                )
            }
            return
        }
        if (state.striped) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.PayloadReady,
                    transferId = meta.id,
                    success = true
                )
            )
        }
        logTransferMeta(TransferDirection.Receive, meta, session, pendingBytes = receivedBytes)
        updateTransfer(
            TransferProgress(
                id = state.progressId,
                name = meta.name,
                totalBytes = meta.size,
                transferredBytes = receivedBytes,
                speedBytesPerSec = snapshot.instantBytesPerSec,
                direction = TransferDirection.Receive,
                status = TransferStatus.InProgress,
                averageSpeedBytesPerSec = snapshot.averageBytesPerSec,
                elapsedMs = snapshot.elapsedMs,
                peerId = session.remoteId,
                peerName = session.peer.name
            )
        )
        if (meta.size == 0L || receivedBytes >= meta.size) {
            if (state.incomingFileTarget != null) {
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = true,
                    closeStreams = true,
                )
            } else {
                markTransferCompleted(state.progressId, receivedBytes)
                closeInboundStreams(session, meta.id)
                session.receiveMutex.withLock {
                    session.receiveTransfers.remove(meta.id)
                    session.receiveOrder.remove(meta.id)
                }
            }
        }
    }

    private suspend fun handleChunkFrame(
        session: PeerSession,
        payload: ByteArray,
        role: ChannelRole,
        label: String,
        streamInfo: StreamLabelInfo?
    ) {
        if (role == ChannelRole.Stream) {
            if (streamInfo != null) {
                val decoded = WebRtcChunkCodec.decodeViewForKnownStream(
                    buffer = payload,
                    transferId = streamInfo.transferId,
                    transferIdBytes = streamInfo.transferIdBytes,
                    streamIndex = streamInfo.streamIndex,
                    startIndex = 1
                )
                if (decoded != null) {
                    handleStripedChunk(session, decoded, payload)
                    return
                }
                LogKit.w("Striped chunk decode failed: remote=${session.remoteId} label=$label")
                return
            }
            if (isWebRtcPersistentPayloadChannelLabel(label)) {
                val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
                if (decoded != null) {
                    handleStripedChunk(session, decoded, payload)
                } else {
                    LogKit.w("Persistent payload chunk decode failed: remote=${session.remoteId} label=$label")
                }
                return
            }
        }

        val decoded = WebRtcChunkCodec.decodeView(payload, startIndex = 1)
        val knownTransfer = decoded != null && session.receiveMutex.withLock {
            session.receiveTransfers.containsKey(decoded.transferId) ||
                    session.pendingStripedRanges.containsKey(decoded.transferId)
        }
        if (decoded != null && knownTransfer) {
            handleStripedChunk(session, decoded, payload)
            return
        }
        handleLegacyChunk(session, payload)
    }

    private suspend fun handleStripedChunk(
        session: PeerSession,
        chunk: WebRtcChunkCodec.DecodedChunkView,
        frame: ByteArray,
    ) {
        val payloadSize = chunk.payloadSize.toLong()
        if (payloadSize <= 0L) return
        val state = session.receiveMutex.withLock { session.receiveTransfers[chunk.transferId] }
        if (state == null) {
            if (isFileStreamTransferCancelled(chunk.transferId)) {
                return
            }
            session.receiveMutex.withLock {
                session.pendingStripedRanges.getOrPut(chunk.transferId) { ReceivedByteRangeTracker() }
                    .add(chunk.offset, payloadSize)
            }
            return
        }
        val rangeTracker = state.receivedRangeTracker ?: return
        val incomingFileTarget = state.incomingFileTarget
        if (incomingFileTarget != null) {
            val chunkBytes = frame.copyOfRange(chunk.payloadOffset, chunk.payloadOffset + chunk.payloadSize)
            val writeResult = incomingFileTarget.writeMutex.withLock {
                incomingFileTarget.writeChunk(chunkBytes, chunk.offset)
            }
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                val message = writeResult.exceptionOrNull()?.message
                    ?: AppStrings.webrtc_write_received_file_failed
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = false,
                    errorMessage = message,
                    closeStreams = true,
                )
                return
            }
        }
        val decision = state.mutex.withLock {
            val added = rangeTracker.add(chunk.offset, payloadSize)
            if (added <= 0L) {
                return@withLock ReceiveProgressDecision(
                    receivedBytes = state.receivedBytes,
                    snapshot = state.tracker.snapshot(state.receivedBytes),
                    addedBytes = 0L,
                    shouldPublish = false
                )
            }
            state.receivedBytes = rangeTracker.totalBytes.coerceAtMost(state.totalBytes)
            val now = nowMs()
            val shouldPublish =
                state.receivedBytes >= state.totalBytes ||
                    shouldRefreshTransferProgress(
                        lastProgressBytes = state.lastProgressBytes,
                        currentBytes = state.receivedBytes,
                        lastProgressAtMs = state.lastProgressAtMs,
                        now = now
                    )
            val snapshot = if (shouldPublish) {
                state.lastProgressBytes = state.receivedBytes
                state.lastProgressAtMs = now
                state.tracker.update(state.receivedBytes)
            } else {
                state.tracker.snapshot(state.receivedBytes)
            }
            ReceiveProgressDecision(
                receivedBytes = state.receivedBytes,
                snapshot = snapshot,
                addedBytes = added,
                shouldPublish = shouldPublish
            )
        }
        if (decision.addedBytes <= 0L) return
        incomingFileTarget?.onProgress?.invoke(decision.receivedBytes, state.totalBytes)
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = state.progressId,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = true,
                closeStreams = true,
            )
        }
    }

    private suspend fun handleLegacyChunk(session: PeerSession, payload: ByteArray) {
        val bodySize = (payload.size - 1).coerceAtLeast(0)
        if (bodySize <= 0) return
        val currentId = session.receiveMutex.withLock { session.receiveOrder.firstOrNull() } ?: return
        val state = session.receiveMutex.withLock { session.receiveTransfers[currentId] } ?: return
        val incomingFileTarget = state.incomingFileTarget
        if (incomingFileTarget != null) {
            val currentOffset = state.mutex.withLock { state.receivedBytes }
            val chunkBytes = payload.copyOfRange(1, payload.size)
            val writeResult = incomingFileTarget.writeMutex.withLock {
                incomingFileTarget.writeChunk(chunkBytes, currentOffset)
            }
            if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
                val message = writeResult.exceptionOrNull()?.message
                    ?: AppStrings.webrtc_write_received_file_failed
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = false,
                    errorMessage = message,
                    closeStreams = true,
                )
                return
            }
        }
        val decision = state.mutex.withLock {
            state.receivedBytes += bodySize
            val now = nowMs()
            val shouldPublish =
                state.receivedBytes >= state.totalBytes ||
                    shouldRefreshTransferProgress(
                        lastProgressBytes = state.lastProgressBytes,
                        currentBytes = state.receivedBytes,
                        lastProgressAtMs = state.lastProgressAtMs,
                        now = now
                    )
            val snapshot = if (shouldPublish) {
                state.lastProgressBytes = state.receivedBytes
                state.lastProgressAtMs = now
                state.tracker.update(state.receivedBytes)
            } else {
                state.tracker.snapshot(state.receivedBytes)
            }
            ReceiveProgressDecision(
                receivedBytes = state.receivedBytes,
                snapshot = snapshot,
                addedBytes = bodySize.toLong(),
                shouldPublish = shouldPublish
            )
        }
        if (decision.shouldPublish) {
            updateTransfer(
                TransferProgress(
                    id = state.progressId,
                    name = state.name,
                    totalBytes = state.totalBytes,
                    transferredBytes = decision.receivedBytes,
                    speedBytesPerSec = decision.snapshot.instantBytesPerSec,
                    direction = TransferDirection.Receive,
                    status = TransferStatus.InProgress,
                    averageSpeedBytesPerSec = decision.snapshot.averageBytesPerSec,
                    elapsedMs = decision.snapshot.elapsedMs,
                    peerId = session.remoteId,
                    peerName = session.peer.name
                )
            )
        }
        if (decision.receivedBytes >= state.totalBytes) {
            if (incomingFileTarget != null) {
                finalizeIncomingFileTransfer(
                    session = session,
                    state = state,
                    success = true,
                    closeStreams = true,
                )
            } else {
                markTransferCompleted(state.progressId, decision.receivedBytes)
                session.receiveMutex.withLock {
                    session.receiveTransfers.remove(state.rawTransferId)
                    if (session.receiveOrder.isNotEmpty()) {
                        session.receiveOrder.removeFirst()
                    }
                }
            }
        }
    }

    private suspend fun finalizeIncomingFileTransfer(
        session: PeerSession,
        state: ReceiveTransferState,
        success: Boolean,
        errorMessage: String = "",
        closeStreams: Boolean = false,
        notifyTransferResult: Boolean = true,
    ) {
        val target = state.incomingFileTarget
        val finalResult = if (target != null && success) {
            commitIncomingFileTarget(target)
        } else if (target != null) {
            cleanupIncomingFileTarget(target)
            Result.failure(
                IllegalStateException(
                    errorMessage.ifBlank { AppStrings.webrtc_receive_file_failed }
                )
            )
        } else if (success) {
            Result.success(true)
        } else {
            Result.failure(
                IllegalStateException(
                    errorMessage.ifBlank { AppStrings.webrtc_receive_file_failed }
                )
            )
        }

        if (finalResult.isSuccess && finalResult.getOrDefault(false)) {
            markTransferCompleted(state.progressId, state.totalBytes)
        } else {
            markTransferFailed(
                state.progressId,
                finalResult.exceptionOrNull()?.message
                    ?: errorMessage.ifBlank { AppStrings.webrtc_receive_file_failed }
            )
        }

        if (closeStreams) {
            closeInboundStreams(session, state.rawTransferId)
        }
        session.receiveMutex.withLock {
            session.receiveTransfers.remove(state.rawTransferId)
            session.receiveOrder.remove(state.rawTransferId)
            session.pendingIncomingFileTargets.remove(state.rawTransferId)
        }
        target?.localResult?.complete(finalResult)
        LogKit.i(
            "${AppStrings.ui_webrtc_file_finalization_received}: " +
                "remote=${session.remoteId} transferId=${state.rawTransferId} " +
                "success=${finalResult.isSuccess && finalResult.getOrDefault(false)} " +
                "target=${target?.finalPath ?: "<memory>"} " +
                "control=${session.controlChannel?.state}:${session.controlChannel?.bufferedAmount ?: 0L} " +
                "legacy=${session.legacyChannel?.state}:${session.legacyChannel?.bufferedAmount ?: 0L} " +
                "payload=${session.payloadChannel?.state}:${session.payloadChannel?.bufferedAmount ?: 0L}"
        )
        if (target != null && notifyTransferResult) {
            sendFileStreamControlEnvelope(
                session,
                WebRtcFileStreamControlEnvelope(
                    type = WebRtcFileStreamControlType.TransferResult,
                    transferId = state.rawTransferId,
                    success = finalResult.isSuccess && finalResult.getOrDefault(false),
                    errorMessage = finalResult.exceptionOrNull()?.message ?: errorMessage
                )
            )
        }
    }

    internal suspend fun cancelIncomingFileStreamTransfer(
        session: PeerSession,
        transferId: String,
        reason: String,
    ): Boolean {
        val state = session.receiveMutex.withLock { session.receiveTransfers[transferId] }
        if (state != null) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = reason,
                closeStreams = true,
                notifyTransferResult = false,
            )
            return true
        }

        val target = session.receiveMutex.withLock {
            session.pendingIncomingFileTargets.remove(transferId).also {
                session.pendingStripedRanges.remove(transferId)
                session.receiveOrder.remove(transferId)
            }
        } ?: return false

        cleanupIncomingFileTarget(target)
        target.localResult?.complete(Result.failure(CancellationException(reason)))
        return true
    }

    private suspend fun commitIncomingFileTarget(target: IncomingFileTarget): Result<Boolean> =
        target.commit()

    override suspend fun handleStreamClosed(
        session: PeerSession,
        label: String,
        isPersistentPayloadChannel: Boolean
    ) {
        if (isPersistentPayloadChannel) {
            val activeTransferIds = session.receiveMutex.withLock {
                session.receiveTransfers.values
                    .filter { it.striped }
                    .map { it.rawTransferId }
            }
            activeTransferIds.forEach { transferId ->
                val state = session.receiveMutex.withLock { session.receiveTransfers[transferId] } ?: return@forEach
                repeat(3) {
                    yield()
                    delay(50.milliseconds)
                    val done = state.mutex.withLock { state.receivedBytes >= state.totalBytes }
                    if (done) return@forEach
                }
                val stillTracked = session.receiveMutex.withLock { session.receiveTransfers.containsKey(transferId) }
                if (!stillTracked) return@forEach
                val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
                if (incomplete) {
                    finalizeIncomingFileTransfer(
                        session = session,
                        state = state,
                        success = false,
                        errorMessage = AppStrings.webrtc_data_channel_closed,
                        closeStreams = false,
                    )
                }
            }
            return
        }
        val info = parseStreamLabel(label) ?: return
        val remainingStreams = session.receiveMutex.withLock {
            session.inboundStreamChannels[info.transferId]?.let { list ->
                list.removeAll { it.label == label }
                if (list.isEmpty()) {
                    session.inboundStreamChannels.remove(info.transferId)
                    0
                } else {
                    list.size
                }
            } ?: 0
        }
        if (remainingStreams > 0) return
        val state = session.receiveMutex.withLock { session.receiveTransfers[info.transferId] } ?: return
        // Grace period: onClose can race with pending onMessage data still in the flow buffer.
        // Yield and delay briefly so chunk handlers can finish processing before we declare failure.
        repeat(3) {
            yield()
            delay(50.milliseconds)
            val done = state.mutex.withLock { state.receivedBytes >= state.totalBytes }
            if (done) return
        }
        val stillTracked = session.receiveMutex.withLock { session.receiveTransfers.containsKey(info.transferId) }
        if (!stillTracked) return
        val incomplete = state.mutex.withLock { state.receivedBytes < state.totalBytes }
        if (incomplete) {
            finalizeIncomingFileTransfer(
                session = session,
                state = state,
                success = false,
                errorMessage = AppStrings.webrtc_data_channel_closed,
                closeStreams = true,
            )
        }
    }

    private suspend fun closeInboundStreams(session: PeerSession, transferId: String) {
        val channels = session.receiveMutex.withLock { session.inboundStreamChannels.remove(transferId) } ?: return
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        val deadline = nowMs() + 2000L
        while (nowMs() < deadline) {
            if (channels.all { it.state == WebRtcDataChannelState.Closed }) return
            delay(20.milliseconds)
        }
    }

    override fun startKeepAlive(session: PeerSession, channel: WebRtcDataChannel, generation: Int) {
        stopKeepAlive(session)
        session.keepAliveJob = scope.launch {
            val ping = byteArrayOf(frameKeepAlive)
            while (generation == session.generation && channel.state == WebRtcDataChannelState.Open) {
                channel.send(ping)
                delay(keepAliveIntervalMs.milliseconds)
            }
        }
    }

    override fun stopKeepAlive(session: PeerSession) {
        session.keepAliveJob?.cancel()
        session.keepAliveJob = null
    }

    override fun closeSessionResources(session: PeerSession, reason: String) {
        stopKeepAlive(session)
        session.remoteTransportCapabilities = null
        closeSessionPeerConnection(session)
        clearSessionReceiveState(session, reason)
    }

    override fun closeSessionPeerConnection(session: PeerSession) {
        deactivateDeviceMessageEndpoint(session)
        // 先推进代际，再关闭旧连接，避免旧 onClose/onConnectionStateChange 事件污染新会话状态。
        session.generation += 1
        val pc = session.peerConnection
        val channels = session.activeChannels.toList()
        session.peerConnection = null
        session.peerConnectionState = null
        session.controlChannel = null
        session.legacyChannel = null
        session.payloadChannel = null
        session.remoteTransportCapabilities = null
        session.remoteIceCandidates.clear()
        session.isRelayConnection = false
        session.activeChannels.clear()
        session.started = false
        channels.forEach { channel ->
            runCatching { channel.close() }
        }
        pc?.close()
    }

    private fun clearSessionReceiveState(session: PeerSession, reason: String) {
        session.receiveTransfers.values.forEach { state ->
            markTransferFailed(state.progressId, reason)
            state.incomingFileTarget?.let { target ->
                cleanupIncomingFileTarget(target)
                target.localResult?.complete(Result.failure(IllegalStateException(reason)))
            }
        }
        val pendingTargets = session.pendingIncomingFileTargets.values.toList()
        pendingTargets.forEach { target ->
            cleanupIncomingFileTarget(target)
            target.localResult?.complete(Result.failure(IllegalStateException(reason)))
        }
        val pendingChannels = session.inboundStreamChannels.values.flatten()
        pendingChannels.forEach { channel ->
            runCatching { channel.close() }
        }
        session.inboundStreamChannels.clear()
        session.receiveTransfers.clear()
        session.pendingIncomingFileTargets.clear()
        session.pendingStripedRanges.clear()
        session.receiveOrder.clear()
    }

    override fun prepareIncomingFileTarget(
        finalPath: String,
        totalBytes: Long,
        transferId: String,
        onProgress: (suspend (Long, Long) -> Unit)?,
        localResult: CompletableDeferred<Result<Boolean>>?,
        writer: IncomingFileChunkWriter,
    ): IncomingFileTarget {
        val resolvedWriter = if (writer === FileSystemIncomingFileChunkWriter) {
            incomingFileChunkWriterFactory?.invoke(finalPath, totalBytes, transferId, onProgress)
                ?: writer
        } else {
            writer
        }
        return IncomingFileTarget(
            transferId = transferId,
            finalPath = finalPath,
            totalBytes = totalBytes,
            onProgress = onProgress,
            localResult = localResult,
            writer = resolvedWriter,
        )
    }

    private fun cleanupPath(path: String) {
        if (!PathUtils.exists(FileAccessPermission.Allowed, path)) return
        val file = FileUtils.getFile(FileAccessPermission.Allowed, path).getOrNull() ?: return
        if (file.isDirectory) {
            PathUtils.deleteDirectory(FileAccessPermission.Allowed, path)
        } else {
            runCatching { FileUtils.deleteFile(FileAccessPermission.Allowed, path) }.getOrNull()
        }
    }

    override fun cleanupIncomingFileTarget(target: IncomingFileTarget) {
        target.cleanup()
        runCatching { cleanupPath(target.finalPath) }
    }

    override fun failActiveTransfersForPeer(peerId: String, reason: String) {
        val active = buildMap {
            latestTransfers.values.forEach { progress ->
                if (progress.peerId == peerId) {
                    put(progress.id, progress)
                }
            }
            _transfers.value.values.forEach { progress ->
                if (progress.peerId == peerId) {
                    put(progress.id, progress)
                }
            }
        }
        active.values
            .filter { it.status == TransferStatus.InProgress }
            .forEach { progress ->
                markTransferFailed(progress.id, reason)
            }
    }

}
