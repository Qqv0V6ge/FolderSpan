package app.filemanager.di

import app.filemanager.createSettings
import app.filemanager.data.file.ShareHistoryStore
import app.filemanager.data.file.TempShareHistoryStore
import app.filemanager.service.DriverFactory
import app.filemanager.service.createDatabase
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.device.DevicePermissionState
import app.filemanager.ui.state.device.DeviceRoleState
import app.filemanager.ui.state.device.DeviceSettingsState
import app.filemanager.ui.state.file.*
import app.filemanager.ui.state.main.*
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.SettingsUtils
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
