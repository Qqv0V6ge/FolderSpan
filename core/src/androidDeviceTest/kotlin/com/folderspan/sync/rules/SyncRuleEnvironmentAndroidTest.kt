package com.folderspan.sync.rules

import android.os.Build
import android.os.Environment
import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.AndroidContextHolder
import com.folderspan.test.runSuspendTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncRuleEnvironmentAndroidTest {
    @Test
    fun currentGrantAndMountedDirectoryDeterminePublicCandidates() = runSuspendTest {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AndroidContextHolder.initialize(context)
        val environment = syncRuleEnvironment()
        assertEquals("android", environment.os)
        assertEquals(context.filesDir.path, environment.directories["home"])
        assertTrue(checkRuleDirectory(context.filesDir.path, write = true))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            assertFalse(environment.directories.keys.any { it in setOf("documents", "downloads", "photos", "pictures", "videos", "music", "recordings", "screenshots") })
        }
        environment.directories.values.forEach { assertTrue(checkRuleDirectory(it, write = false)) }
    }
}
