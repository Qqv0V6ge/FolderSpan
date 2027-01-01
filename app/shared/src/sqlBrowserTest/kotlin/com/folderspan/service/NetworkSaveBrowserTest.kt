package com.folderspan.service

import androidx.compose.material3.SnackbarHostState
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.worker.WebWorkerDriver
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkEntry
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.screen.network.launchNetworkAction
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.SettingsUtils
import com.folderspan.utils.executeAsListAwait
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.w3c.dom.Worker
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class NetworkSaveBrowserTest {
    private val namespace = "https://network-${Random.nextInt(1, Int.MAX_VALUE)}.invalid"

    private suspend fun withDatabase(block: suspend (SqlDriver, FolderSpanDatabase, NetworkState) -> Unit) {
        SettingsUtils.init(createInMemorySettings())
        val worker = Worker(window.location.origin + "/base/kotlin/sqljs.worker.js?runtime=" + namespace)
        val driver = WebWorkerDriver(worker)
        try {
            createSchemaWithAwait(driver)
            DatabaseReady.markReady()
            val database = createDatabase(driver)
            block(driver, database, NetworkState(database, driver))
        } finally {
            driver.close()
            worker.terminate()
        }
    }

    private fun network() = Network("FTP", "/", "FTP", "fixture.invalid", "", "")

    @Test
    fun rejectedWriteShowsAnErrorAndAllowsImmediateRetry() = runTest(timeout = 2.minutes) {
        withDatabase { driver, database, state ->
            driver.execute(null, "CREATE TRIGGER reject_save BEFORE INSERT ON NetworkDrive " +
                "BEGIN SELECT RAISE(ABORT, 'write rejected'); END", 0).await()
            val snackbar = SnackbarHostState()
            val attempted = CompletableDeferred<Unit>()
            val first = launchNetworkAction(snackbar) {
                try {
                    state.addNetwork(network(), true)
                } finally {
                    attempted.complete(Unit)
                }
            }
            try {
                attempted.await()
                yield()
                assertNotNull(snackbar.currentSnackbarData)
                assertTrue(state.entries.isEmpty())
                assertTrue(database.networkDriveQueries.selectAll().executeAsListAwait().isEmpty())
                driver.execute(null, "DROP TRIGGER reject_save", 0).await()
                launchNetworkAction(snackbar) { state.addNetwork(network(), true) }.join()
                assertEquals(1L, state.entries.single().id)
                assertEquals(1L, database.networkDriveQueries.selectAll().executeAsListAwait().single().id)
            } finally {
                first.cancelAndJoin()
            }
        }
    }

    @Test
    fun conflictingIdRollsBackRowAndSequenceAcrossWorkerRestart() = runTest(timeout = 2.minutes) {
        withDatabase { _, database, state ->
            val stale = NetworkEntry(id = 1L, network = network(), isPersisted = true)
            state.entries.add(stale)
            assertFailsWith<IllegalStateException> { state.addNetwork(network(), true) }
            assertEquals(listOf(stale), state.snapshotEntries())
            assertTrue(database.networkDriveQueries.selectAll().executeAsListAwait().isEmpty())
        }
        withDatabase { _, database, state ->
            assertTrue(database.networkDriveQueries.selectAll().executeAsListAwait().isEmpty())
            state.addNetwork(network(), true)
            assertEquals(1L, state.entries.single().id)
        }
    }

    @Test
    fun ignoredInsertCannotReuseAnIdMissingFromTheList() = runTest(timeout = 2.minutes) {
        withDatabase { driver, database, state ->
            state.addNetwork(network(), true)
            state.entries.clear()
            driver.execute(null, "CREATE TRIGGER ignore_save BEFORE INSERT ON NetworkDrive " +
                "BEGIN SELECT RAISE(IGNORE); END", 0).await()
            assertFailsWith<IllegalStateException> { state.addNetwork(network(), true) }
            assertTrue(state.entries.isEmpty())
            assertEquals(1L, database.networkDriveQueries.selectAll().executeAsListAwait().single().id)
        }
    }
}
