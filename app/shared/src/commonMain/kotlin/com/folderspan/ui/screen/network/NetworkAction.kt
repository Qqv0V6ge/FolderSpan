package com.folderspan.ui.screen.network

import androidx.compose.material3.SnackbarHostState
import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.ui.components.showLatestSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import strings.AppStrings

internal fun CoroutineScope.launchNetworkAction(
    snackbar: SnackbarHostState,
    action: suspend () -> Unit,
) = launch {
    // 异常传到 CoroutineExceptionHandler 时，页面的父协程已经被取消。
    try {
        action()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        // WebWorkerException 直接继承 Throwable。保留取消和 Error 的传播。
        if (failure is Error || (failure !is Exception && PlatformType != DeviceType.JS)) throw failure
        snackbar.showLatestSnackbar(failure.message?.takeIf { it.isNotBlank() } ?: AppStrings.ui_operation_failed)
    }
}
