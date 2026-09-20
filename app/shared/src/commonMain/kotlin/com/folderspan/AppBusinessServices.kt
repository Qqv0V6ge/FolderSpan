package com.folderspan

import com.folderspan.crash.installPlatformCrashHandler
import com.folderspan.notification.ErrorLogReporter
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.ui.state.main.CrashState
import com.folderspan.ui.state.main.NotificationState
import com.folderspan.utils.LogCapture
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.Settings
import org.koin.core.Koin

/** Business effects shared by native UI and the JVM runtime; never run in an attached browser. */
suspend fun runAppBusinessServices(koin: Koin) {
    check(!WebUiAttachment.isAttached) { "Attached clients cannot start host business services" }
    val settings = koin.get<Settings>()
    initializeProAuthSession(settings)
    ErrorLogReporter.attach(koin.get<NotificationState>())
    LogCapture.setEnabled(SettingsUtils.getBoolean(SettingsUtils.KEY_AUTO_CAPTURE_LOGS, false))
    val crashState = koin.get<CrashState>()
    installPlatformCrashHandler(crashState::recordCrash)
    runProRuntime(loadProRuntimeDependencies(koin), settings)
}
