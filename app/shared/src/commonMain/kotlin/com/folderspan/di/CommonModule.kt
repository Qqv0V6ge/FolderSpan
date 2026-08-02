package com.folderspan.di

import com.folderspan.createSettings
import com.folderspan.cleanup.ApplicationDataCleanupState
import com.folderspan.data.file.ShareHistoryStore
import com.folderspan.data.file.TempShareHistoryStore
import com.folderspan.service.DriverFactory
import com.folderspan.service.createDatabase
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DevicePermissionState
import com.folderspan.ui.state.device.DeviceRoleState
import com.folderspan.ui.state.device.DeviceSettingsState
import com.folderspan.ui.state.file.*
import com.folderspan.ui.state.main.*
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.SettingsUtils
import org.koin.dsl.module

val commonModule = module {
    single {
        val settings = createSettings()
        SettingsUtils.init(settings)
        settings
    }
}

val commonScreenModule = module {
    single { MainState() }
    single<TaskFailureResultStore> { TempTaskFailureResultStore() }
    single<TaskRuntimePersistenceStore> { TempTaskRuntimePersistenceStore() }
    single<SyncTaskStore> { TempSyncTaskStore() }
    single<ShareHistoryStore> { TempShareHistoryStore() }
    single { TaskState(get(), get()) }
    single { NotificationState() }
    single { DrawerState(get()) }
    single { CrashState(get()) }
    single { DeviceState() }
    single { NetworkState(get()) }
    single { WebRtcRoomState(get()) }
    single { SyncState(get()) }
    single { FileState() }
    single { HomeState() }
    single { FileFilterState(get()) }
    single { FileOperationState() }
    single { FileBookmarkState() }
    single { FileFavoriteState() }
    single { FileRecentState() }
    single { FileShareState() }
    single { SettingsState(get()) }
    single { ApplicationDataCleanupState() }
    single { DeviceRoleState(get()) }
    single { DevicePermissionState(get()) }
    single { DeviceSettingsState(get()) }
    single { DeviceCertificateState(get()) }
}

val commonDatabaseModule = module {
    single {
        val driverFactory = DriverFactory()
        createDatabase(driverFactory)
    }
}
