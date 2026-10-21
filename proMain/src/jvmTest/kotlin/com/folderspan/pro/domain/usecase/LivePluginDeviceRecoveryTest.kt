package com.folderspan.pro.domain.usecase

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import kotlin.test.Test

class LivePluginDeviceRecoveryTest {
    @Test
    fun closedDeviceReceivesWebIntentAndRecoversSavedDataAfterLocalReset() = runBlocking {
        val raw = System.getenv("FOLDERSPAN_LIVE_DEVICE_RECOVERY")
        assumeTrue("Requires the isolated live acceptance account", raw != null)
        val root = Files.createTempDirectory("folderspan-live-device-recovery-").toFile()
        val previousHome = System.getProperty("user.home")
        System.setProperty("user.home", root.canonicalPath)
        try {
            verifyLivePluginDeviceRecovery(Json.parseToJsonElement(requireNotNull(raw)).jsonObject) { root.deleteRecursively(); Unit }
        } finally {
            root.deleteRecursively()
            System.setProperty("user.home", previousHome)
        }
    }
}
