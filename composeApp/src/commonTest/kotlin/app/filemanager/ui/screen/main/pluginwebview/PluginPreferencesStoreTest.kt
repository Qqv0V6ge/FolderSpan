package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.utils.PathUtils
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath

class PluginPreferencesStoreTest {

    @Test
    fun storesAndReadsTypedValues() = runBlocking {
        withStore { store, _ ->
            store.putString("prefs.theme", "light")
            store.putBoolean("prefs.enabled", true)
            store.putLong("prefs.count", -9L)
            store.putDouble("prefs.scale", 1.5)

            assertEquals("light", store.getString("prefs.theme"))
            assertEquals(true, store.getBoolean("prefs.enabled"))
            assertEquals(-9L, store.getLong("prefs.count"))
            assertEquals(1.5, store.getDouble("prefs.scale"))
        }
    }

    @Test
    fun supportsPrefixListingAndRemoval() = runBlocking {
        withStore { store, _ ->
            store.putString("prefs.ui.theme", "light")
            store.putString("prefs.ui.font", "sans")
            store.putString("prefs.cache.mode", "memory")

            val page = store.keys(prefix = "prefs.ui.", cursor = null, limit = 10L)
            assertEquals(listOf("prefs.ui.font", "prefs.ui.theme"), page.keys)
            assertEquals(null, page.nextCursor)

            val removed = store.removeByPrefix("prefs.ui.")
            assertEquals(2, removed)
            assertNull(store.getString("prefs.ui.theme"))
            assertEquals("memory", store.getString("prefs.cache.mode"))
        }
    }

    @Test
    fun persistsAcrossStoreRecreation() = runBlocking {
        withStore { store, sessionContext ->
            store.putString("prefs.theme", "dark")
            val reloaded = PluginPreferencesStore(
                sessionContext = sessionContext,
                quotaGuard = { _, _ -> },
            )

            assertEquals("dark", reloaded.getString("prefs.theme"))
        }
    }

    @Test
    fun usesPbFileExtension() = runBlocking {
        withStore { store, sessionContext ->
            store.putString("prefs.theme", "dark")

            val currentFilePathString = resolvePluginPreferencesFilePath(sessionContext.pluginDataPath)
            val currentFilePath = currentFilePathString.toPath()

            assertTrue(currentFilePathString.endsWith("preferences.pb"))
            assertTrue(FileSystem.SYSTEM.exists(currentFilePath))
        }
    }

    @Test
    fun concurrentWritesKeepAllKeys() = runBlocking {
        withStore { store, _ ->
            (0 until 32).map { index ->
                async(Dispatchers.Default) {
                    store.putString("prefs.concurrent.$index", "value-$index")
                }
            }.awaitAll()

            val page = store.keys(prefix = "prefs.concurrent.", cursor = null, limit = null)
            assertEquals(32, page.keys.size)
            assertEquals("value-0", store.getString("prefs.concurrent.0"))
            assertEquals("value-31", store.getString("prefs.concurrent.31"))
        }
    }

    @Test
    fun removeAndClearReturnAffectedCount() = runBlocking {
        withStore { store, _ ->
            store.putString("prefs.a", "1")
            store.putString("prefs.b", "2")

            assertTrue(store.remove("prefs.a"))
            assertFalse(store.contains("prefs.a"))
            assertFalse(store.remove("prefs.missing"))
            assertEquals(1, store.clear())
            assertFalse(store.contains("prefs.b"))
            assertEquals(0, store.clear())
        }
    }

    private fun withStore(block: suspend (PluginPreferencesStore, PluginWebViewSessionContext) -> Unit) = runBlocking {
        val baseDir = buildPluginPath(
            PathUtils.getAppPath(),
            "build/test-plugin-preferences/${Random.nextLong().toString(16)}",
        )
        val pluginPath = buildPluginPath(baseDir, "demo-plugin")
        val sessionContext = PluginWebViewSessionContext(
            pluginId = "demo-plugin",
            pluginName = "Demo Plugin",
            pluginPath = pluginPath,
            mandatoryPermissions = emptyList(),
            hostPermissions = emptyList(),
            optionalPermissions = emptyList(),
            grantedOptionalPermissions = mutableSetOf(),
        )
        PathUtils.createDirectoryIfNotExists(sessionContext.pluginDataPath)
        val store = PluginPreferencesStore(
            sessionContext = sessionContext,
            quotaGuard = { _, _ -> },
        )

        try {
            block(store, sessionContext)
        } finally {
            FileSystem.SYSTEM.deleteRecursively(baseDir.toPath(), mustExist = false)
        }
    }
}
