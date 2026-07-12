package com.folderspan.notification

import com.folderspan.utils.LogKit

fun handleNotificationClick(payload: Map<String, String>) {
    LogKit.d("iOS 通知点击: ${payload.keys}")
    LocalNotifier.dispatchClick(payload)
}
