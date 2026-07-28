package com.folderspan.ui.screen.file.share

import com.folderspan.service.data.ConnectType
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.state.file.FileShareStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class FileShareScreenStatusTextTest : ChineseLocalizationTest() {
    @Test
    fun unansweredShareUsesNeutralCopyInsteadOfFailure() {
        assertEquals(
            "等待对方接收",
            shareToDeviceListItemSupportingText(FileShareStatus.WAITING, null)
        )
        assertEquals(
            "对方未接收",
            shareToDeviceListItemSupportingText(FileShareStatus.REJECTED, null)
        )
        assertEquals(
            "发送未完成，请重试",
            shareToDeviceListItemSupportingText(FileShareStatus.ERROR, null)
        )
    }

    @Test
    fun activeShareStatusTakesPrecedenceOverDeviceConnectionFailure() {
        assertEquals(
            "等待接收",
            shareToDeviceListItemStatusLabel(
                sendStatus = FileShareStatus.WAITING,
                sendMessage = null,
                connectType = ConnectType.Fail,
            )
        )
        assertEquals(
            "未接收",
            shareToDeviceListItemStatusLabel(
                sendStatus = FileShareStatus.REJECTED,
                sendMessage = "对方未接收",
                connectType = ConnectType.Fail,
            )
        )
    }

    @Test
    fun explicitRejectionRemainsDistinctFromNoResponse() {
        assertEquals(
            "已拒绝",
            shareToDeviceListItemStatusLabel(
                sendStatus = FileShareStatus.REJECTED,
                sendMessage = "对方拒绝接收",
                connectType = ConnectType.Fail,
            )
        )
        assertEquals(
            "对方拒绝接收",
            shareToDeviceListItemSupportingText(
                sendStatus = FileShareStatus.REJECTED,
                sendMessage = "对方拒绝接收",
            )
        )
    }
}
