package com.folderspan.sync.rules

import android.os.Build
import android.os.Environment
import androidx.test.platform.app.InstrumentationRegistry
import com.folderspan.AndroidContextHolder
import com.folderspan.test.runSuspendTest
import java.io.File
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            val camera = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera")
            val granted = Environment.isExternalStorageManager()
            InstrumentationRegistry.getArguments().getString("expectedGrant")?.let {
                assertEquals(it.toBooleanStrict(), granted)
                if (granted) assertEquals(camera.path, environment.directories["photos"])
            }
            if (!granted) {
                assertFalse(environment.directories.keys.any { it !in setOf("home", "temporary") })
                assertFalse(checkRuleDirectory(camera.path, write = false))
            } else if (camera.isDirectory && camera.canRead() && camera.list() != null) {
                assertEquals(camera.path, environment.directories["photos"])
            }
        }
        environment.directories.values.forEach { assertTrue(checkRuleDirectory(it, write = false)) }
    }
}
