package com.folderspan.notification

import strings.AppStrings

import com.folderspan.utils.LogKit

fun handleNotificationClick(payload: Map<String, String>) {
    LogKit.d(AppStrings.ui_ios_notification_click_arg0.format(arg0 = (payload.keys).toString()))
    LocalNotifier.dispatchClick(payload)
}
