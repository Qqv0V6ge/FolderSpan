package app.filemanager.ui.state.file

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.FileRecent
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

internal fun supportsRecentTracking(file: FileSimpleInfo): Boolean {
    return file.protocol != app.filemanager.data.file.FileProtocol.Share
}

class FileRecentState : KoinComponent {
    private val database by inject<FileManagerDatabase>()

    private val _recents = MutableStateFlow<List<FileRecent>>(emptyList())
    val recents: StateFlow<List<FileRecent>> = _recents

    suspend fun loadAll() {
        _recents.value = withContext(Dispatchers.Default) {
            database.fileRecentQueries.selectAll().executeAsListAwait()
        }
    }

    suspend fun clear() {
        withContext(Dispatchers.Default) {
            database.fileRecentQueries.deleteAll().awaitDatabaseReady()
        }
        _recents.value = emptyList()
    }

    suspend fun deleteByIds(ids: List<Long>) {
        if (ids.isEmpty()) return
        withContext(Dispatchers.Default) {
            database.fileRecentQueries.deleteByIds(ids).awaitDatabaseReady()
        }
        loadAll()
    }

    @OptIn(ExperimentalTime::class)
    suspend fun record(file: FileSimpleInfo) {
        if (!supportsRecentTracking(file)) {
            return
        }
        val recents = withContext(Dispatchers.Default) {
            val now = Clock.System.now().toEpochMilliseconds()
            database.fileRecentQueries.upsert(
                name = file.name,
                isDirectory = file.isDirectory,
                path = file.path,
                mineType = file.mineType,
                size = file.size,
                createdDate = file.createdDate,
                updatedDate = file.updatedDate,
                protocol = file.protocol,
                protocolId = file.protocolId,
                lastAccessed = now,
            ).awaitDatabaseReady()
            database.fileRecentQueries.deleteExtras().awaitDatabaseReady()
            database.fileRecentQueries.selectAll().executeAsListAwait()
        }
        _recents.value = recents
    }
}
