package com.folderspan.ui.components.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileFilterType
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.pro.domain.model.FeedbackDownload
import com.folderspan.pro.domain.model.FeedbackUpload
import com.folderspan.pro.domain.model.MAX_FEEDBACK_ATTACHMENT_BYTES
import com.folderspan.pro.presentation.screen.feedback.FeedbackAttachmentPicker
import com.folderspan.pro.presentation.screen.feedback.FeedbackAttachmentSaver
import com.folderspan.pro.presentation.screen.feedback.LocalFeedbackAttachmentPicker
import com.folderspan.pro.presentation.screen.feedback.LocalFeedbackAttachmentSaver
import com.folderspan.pro.presentation.screen.feedback.sanitizeFeedbackAttachmentFileName
import com.folderspan.ui.components.file.FileSelector
import com.folderspan.ui.components.model.FileFilterTypeListUiState
import com.folderspan.ui.components.model.FileSelectionUiState
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import strings.AppStrings

private const val MAX_FEEDBACK_DOWNLOAD_NAME_ATTEMPTS = 1_000

@Composable
fun FeedbackAttachmentPickerProvider(
    content: @Composable () -> Unit,
) {
    var pendingResult by remember { mutableStateOf<((Result<FeedbackUpload?>) -> Unit)?>(null) }
    var pendingSave by remember {
        mutableStateOf<Pair<FeedbackDownload, (Result<Boolean>) -> Unit>?>(null)
    }
    var fileJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val picker = remember {
        FeedbackAttachmentPicker { onResult ->
            pendingResult?.invoke(Result.success(null))
            pendingResult = onResult
        }
    }
    val saver = remember {
        FeedbackAttachmentSaver { download, onResult ->
            pendingSave?.second?.invoke(Result.success(false))
            pendingSave = download to onResult
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            fileJob?.cancel()
            pendingResult?.invoke(Result.success(null))
            pendingResult = null
            pendingSave?.second?.invoke(Result.success(false))
            pendingSave = null
        }
    }

    CompositionLocalProvider(
        LocalFeedbackAttachmentPicker provides picker,
        LocalFeedbackAttachmentSaver provides saver,
    ) {
        content()
        pendingResult?.let { onResult ->
            key(onResult) {
                FeedbackAttachmentPickerDialog(
                    onDismiss = {
                        pendingResult = null
                        onResult(Result.success(null))
                    },
                    onConfirm = { file ->
                        pendingResult = null
                        fileJob?.cancel()
                        fileJob = scope.launch {
                            onResult(
                                withContext(Dispatchers.Default) {
                                    readFeedbackAttachment(file)
                                },
                            )
                        }
                    },
                )
            }
        }
        pendingSave?.let { (download, onResult) ->
            key(onResult) {
                DeviceShareSavePathDialog(
                    onConfirm = { directory ->
                        pendingSave = null
                        fileJob?.cancel()
                        fileJob = scope.launch {
                            onResult(saveFeedbackAttachmentDownload(directory, download))
                        }
                    },
                    onCancel = {
                        pendingSave = null
                        onResult(Result.success(false))
                    },
                    onDismissRequest = {
                        pendingSave = null
                        onResult(Result.success(false))
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedbackAttachmentPickerDialog(
    onDismiss: () -> Unit,
    onConfirm: (FileSimpleInfo) -> Unit,
) {
    var selectedFile by remember { mutableStateOf<FileSimpleInfo?>(null) }

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .fillMaxWidth(0.96f)
            .fillMaxHeight(0.92f)
            .widthIn(max = 960.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                Text(
                    text = AppStrings.ui_feedback_upload_attachment,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    FileSelector(
                        openPath = PathUtils.getHomePath(),
                        initialSelectionUiState = FileSelectionUiState(
                            selectedFile?.let(::listOf).orEmpty(),
                        ),
                        onFilesSelected = { files -> selectedFile = files.lastOrNull() },
                        selectionFilterTypesUiState = FileFilterTypeListUiState(
                            listOf(FileFilterType.File),
                        ),
                        isSingleSelection = true,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(AppStrings.ui_cancel)
                    }
                    TextButton(
                        onClick = { selectedFile?.let(onConfirm) },
                        enabled = selectedFile != null,
                    ) {
                        Text(AppStrings.ui_add)
                    }
                }
            }
        }
    }
}

internal fun readFeedbackAttachment(file: FileSimpleInfo): Result<FeedbackUpload> {
    if (file.isDirectory) {
        return Result.failure(IllegalArgumentException(AppStrings.ui_feedback_attachment_type_unsupported))
    }
    if (file.size > MAX_FEEDBACK_ATTACHMENT_BYTES) {
        return Result.failure(IllegalArgumentException(AppStrings.ui_feedback_attachment_limit))
    }
    return FileUtils.readFile(FileAccessPermission.Allowed, file.path)
        .fold(
            onSuccess = { bytes ->
                if (bytes.size.toLong() > MAX_FEEDBACK_ATTACHMENT_BYTES) {
                    Result.failure(IllegalArgumentException(AppStrings.ui_feedback_attachment_limit))
                } else {
                    Result.success(
                        FeedbackUpload(
                            fileName = file.name,
                            contentType = "",
                            bytes = bytes,
                        ),
                    )
                }
            },
            onFailure = {
                Result.failure(IllegalStateException(AppStrings.file_read_failed))
            },
        )
}

internal suspend fun saveFeedbackAttachmentDownload(
    directory: String,
    download: FeedbackDownload,
): Result<Boolean> = runCatching {
    val fileName = sanitizeFeedbackAttachmentFileName(download.fileName) ?: "feedback-attachment.bin"
    val destination = availableFeedbackAttachmentPath(directory, fileName)
    check(
        FileUtils.writeBytes(
            permission = FileAccessPermission.Allowed,
            path = destination,
            fileSize = download.bytes.size.toLong(),
            data = download.bytes,
            offset = 0L,
        ).getOrThrow(),
    ) { AppStrings.ui_feedback_attachment_save_failed }
    true
}

private fun availableFeedbackAttachmentPath(directory: String, fileName: String): String {
    val separator = PathUtils.getPathSeparator()
    fun path(name: String): String = directory.trimEnd('/', '\\') + separator + name

    val original = path(fileName)
    if (!PathUtils.exists(FileAccessPermission.Allowed, original)) return original

    val extensionStart = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
    val baseName = fileName.substring(0, extensionStart)
    val extension = fileName.substring(extensionStart)
    for (index in 1 until MAX_FEEDBACK_DOWNLOAD_NAME_ATTEMPTS) {
        val candidate = path("$baseName ($index)$extension")
        if (!PathUtils.exists(FileAccessPermission.Allowed, candidate)) return candidate
    }
    throw IllegalStateException(AppStrings.ui_feedback_attachment_save_failed)
}
