package app.filemanager.pro.domain.usecase

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.network.DeviceIdentity
import app.filemanager.pro.domain.model.DeviceSettingEntry
import app.filemanager.pro.domain.model.CloneSettingTargetCommand
import app.filemanager.pro.domain.repository.SettingRepository
import app.filemanager.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DeviceSettingsSyncServiceTest {
    @Test
    fun uploadSettingSavesOnlyChangedSyncableSettingForCurrentDeviceTarget() = runTest {
        val settings = MapSettings()
        settings.putBoolean(SettingsUtils.KEY_FILE_SHARE_ENABLED, false)
        settings.putInt(SettingsUtils.KEY_FILE_SHARE_PORT, 13000)
        settings.putString(SettingsUtils.KEY_EASY_FILE_SHARE_SHARE_PATHS, """["/tmp/share"]""")
        val repository = RecordingSettingRepository()
        val service = DeviceSettingsSyncService(
            repository = repository,
            deviceIdentityProvider = { DeviceIdentity(type = "JVM", key = "device-1", name = "Workstation") },
        )

        service.uploadSetting(settings, SettingsUtils.KEY_FILE_SHARE_PORT, "token-value")

        assertEquals("device-1", repository.savedTargetId)
        assertEquals("token-value", repository.savedToken)
        assertEquals(SettingsUtils.KEY_FILE_SHARE_PORT, repository.savedEntry?.key)
        assertEquals(JsonPrimitive(13000), repository.savedEntry?.value)
    }

    @Test
    fun uploadSettingIgnoresNonSyncableAndMissingKeys() = runTest {
        val settings = MapSettings()
        settings.putString(SettingsUtils.KEY_CRYPTO_KEY, "secret")
        val repository = RecordingSettingRepository()
        val service = DeviceSettingsSyncService(
            repository = repository,
            deviceIdentityProvider = { DeviceIdentity(type = "JVM", key = "device-1", name = "Workstation") },
        )

        service.uploadSetting(settings, SettingsUtils.KEY_CRYPTO_KEY, "token-value")
        service.uploadSetting(settings, SettingsUtils.KEY_APPEARANCE_THEME_MODE, "token-value")

        assertNull(repository.savedTargetId)
        assertNull(repository.savedEntry)
    }

    @Test
    fun pullMissingRemoteSettingsKeepsLocalValuesAndFillsMissingKeys() = runTest {
        val settings = MapSettings()
        settings.putBoolean(SettingsUtils.KEY_FILE_SHARE_ENABLED, false)
        val repository = RecordingSettingRepository(
            remoteEntries = listOf(
                DeviceSettingEntry(SettingsUtils.KEY_FILE_SHARE_ENABLED, JsonPrimitive(true)),
                DeviceSettingEntry(SettingsUtils.KEY_FILE_SHARE_PORT, JsonPrimitive(14000), updatedAt = 8L),
                DeviceSettingEntry(SettingsUtils.KEY_CRYPTO_KEY, JsonPrimitive("secret"), updatedAt = 20L),
                DeviceSettingEntry(
                    SettingsUtils.KEY_EASY_FILE_SHARE_SHARE_PATHS,
                    JsonArray(listOf(JsonPrimitive("/remote"))),
                    updatedAt = 12L,
                ),
            ),
        )
        val service = DeviceSettingsSyncService(
            repository = repository,
            deviceIdentityProvider = { DeviceIdentity(type = "JVM", key = "device-1", name = "Workstation") },
        )

        service.pullMissingRemoteSettings(settings, "token-value")

        assertEquals(false, settings.getBoolean(SettingsUtils.KEY_FILE_SHARE_ENABLED, true))
        assertEquals(14000, settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 0))
        assertEquals("""["/remote"]""", settings.getString(SettingsUtils.KEY_EASY_FILE_SHARE_SHARE_PATHS, ""))
        assertFalse(settings.hasKey(SettingsUtils.KEY_CRYPTO_KEY))
        assertEquals(1L, repository.listTimestamp)
        assertEquals(20L, settings.getLong(SettingsUtils.KEY_SETTINGS_SYNC_LAST_TIMESTAMP, 0L))
    }

    @Test
    fun pullMissingRemoteSettingsUsesStoredTimestamp() = runTest {
        val settings = MapSettings()
        settings.putLong(SettingsUtils.KEY_SETTINGS_SYNC_LAST_TIMESTAMP, 34L)
        val repository = RecordingSettingRepository()
        val service = DeviceSettingsSyncService(
            repository = repository,
            deviceIdentityProvider = { DeviceIdentity(type = "JVM", key = "device-1", name = "Workstation") },
        )

        service.pullMissingRemoteSettings(settings, "token-value")

        assertEquals(34L, repository.listTimestamp)
    }

    @Test
    fun syncOnlyPullsMissingRemoteSettings() = runTest {
        val settings = MapSettings()
        settings.putBoolean(SettingsUtils.KEY_FILE_SHARE_ENABLED, false)
        val repository = RecordingSettingRepository(
            remoteEntries = listOf(DeviceSettingEntry(SettingsUtils.KEY_FILE_SHARE_PORT, JsonPrimitive(15000))),
        )
        val service = DeviceSettingsSyncService(
            repository = repository,
            deviceIdentityProvider = { DeviceIdentity(type = "JVM", key = "device-1", name = "Workstation") },
        )

        service.sync(settings, "token-value")

        assertEquals(listOf("list"), repository.calls)
        assertEquals(15000, settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 0))
    }

    private class RecordingSettingRepository(
        private val remoteEntries: List<DeviceSettingEntry> = emptyList(),
    ) : SettingRepository {
        val calls = mutableListOf<String>()
        var savedTargetId: String? = null
        var savedToken: String? = null
        var savedEntry: DeviceSettingEntry? = null
        var listTimestamp: Long? = null

        override suspend fun listDeviceTargets(token: String): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun cloneTargetSettings(command: CloneSettingTargetCommand, token: String): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun deleteTargetSettings(type: String, targetId: String, token: String): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun listDeviceSettings(targetId: String, timestamp: Long, token: String): ApiResult<List<DeviceSettingEntry>> {
            calls.add("list")
            listTimestamp = timestamp
            return ApiResult.Success(remoteEntries)
        }

        override suspend fun saveDeviceSetting(
            targetId: String,
            entry: DeviceSettingEntry,
            token: String,
        ): JsonResult {
            calls.add("save")
            savedTargetId = targetId
            savedToken = token
            savedEntry = entry
            return ApiResult.Success(JsonNull)
        }
    }
}

private fun List<DeviceSettingEntry>.valueOf(key: String) =
    first { it.key == key }.value
