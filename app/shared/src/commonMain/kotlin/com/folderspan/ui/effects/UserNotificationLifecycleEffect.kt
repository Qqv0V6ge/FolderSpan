package com.folderspan.ui.effects

import androidx.compose.runtime.Composable
import com.folderspan.pro.di.UserNotificationRuntime

@Composable
expect fun UserNotificationLifecycleEffect(runtime: UserNotificationRuntime)
