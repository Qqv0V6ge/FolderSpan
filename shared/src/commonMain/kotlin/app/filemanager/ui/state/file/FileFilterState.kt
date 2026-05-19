package app.filemanager.ui.state.file

import androidx.compose.runtime.mutableStateListOf
import app.filemanager.data.file.FileFilterSort
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.db.FileFilter
import app.filemanager.db.FileManagerDatabase
import app.filemanager.extensions.filter
import app.filemanager.utils.*
import com.russhwolf.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock

private const val PATH_PREFERENCE_KEEP_LIMIT = 500L

private data class FilePathPreferenceScope(
    val protocol: FileProtocol,
    val protocolId: String,
    val path: String,
)

private data class FilePathPreferenceValues(
    val sort: FileFilterSort,
    val isHideFile: Boolean,
)

class FileFilterState(private val settings: Settings) : KoinComponent {
    private val database by inject<FileManagerDatabase>()
    private val scope = MainScope()
    private var currentPreferenceScope: FilePathPreferenceScope? = null

    val filterFileTypes = mutableStateListOf<FileFilter>()

    init {
        scope.launch {
            syncFilterFileTypes()
        }
    }

    private val _updateKey: MutableStateFlow<Int> = MutableStateFlow(0)
    val updateKey: StateFlow<Int> = _updateKey
    fun updateFilerKey() {
        _updateKey.value++
    }

    private val _isSearchText: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isSearchText: StateFlow<Boolean> = _isSearchText
    fun updateSearch(value: Boolean) {
        _isSearchText.value = value
    }

    private val _searchText: MutableStateFlow<String> = MutableStateFlow("")
    val searchText: StateFlow<String> = _searchText
    fun updateSearchText(value: String) {
        _searchText.value = value
        _updateKey.value++
    }

    private val _sortType: MutableStateFlow<FileFilterSort> = MutableStateFlow(defaultSortType())
    val sortType: StateFlow<FileFilterSort> = _sortType
    fun updateSortType(value: FileFilterSort, persist: Boolean = true) {
        _sortType.value = value
        if (persist) {
            persistPathPreference(value, _isHideFile.value)
        }
        _updateKey.value++
    }

    suspend fun bindPathPreferenceScope(desk: DiskBase, path: String) {
        val (protocol, protocolId) = resolveFavoriteContext(desk)
        val normalizedPath = path.trim().ifBlank { desk.pathSeparator.ifBlank { "/" } }
        val nextScope = FilePathPreferenceScope(
            protocol = protocol,
            protocolId = protocolId,
            path = normalizedPath
        )
        if (nextScope == currentPreferenceScope) return
        currentPreferenceScope = nextScope
        val preference = withContext(Dispatchers.Default) {
            database.filePathPreferenceQueries.queryByPath(
                protocol = nextScope.protocol,
                protocolId = nextScope.protocolId,
                path = nextScope.path
            ).executeAsOneOrNullAwait()
        }
        val resolvedPreference = FilePathPreferenceValues(
            sort = preference?.sort ?: defaultSortType(),
            isHideFile = preference?.isHideFile ?: defaultHideFile()
        )
        if (_sortType.value != resolvedPreference.sort) {
            _sortType.value = resolvedPreference.sort
            _updateKey.value++
        }
        if (_isHideFile.value != resolvedPreference.isHideFile) {
            _isHideFile.value = resolvedPreference.isHideFile
            _updateKey.value++
        }
    }

    // 过滤的文件类型
    val filterFileExtensions = mutableStateListOf<FileFilterType>()

    // 是否显示隐藏文件
    private val _isHideFile: MutableStateFlow<Boolean> =
        MutableStateFlow(settings.getBoolean(SettingsUtils.KEY_FILE_FILTER_SHOW_HIDDEN, false))
    val isHideFile: StateFlow<Boolean> = _isHideFile
    fun updateHideFile(value: Boolean, persist: Boolean = true) {
        _isHideFile.value = value
        if (persist) {
            persistPathPreference(_sortType.value, value)
        }
        _updateKey.value++
    }

    fun filter(fileInfos: List<FileSimpleInfo>, updateKey: Int): List<FileSimpleInfo> {
        return fileInfos.filter(
            isHidden = _isHideFile.value,
            filterFileExtensions = filterFileExtensions,
            searchText = searchText.value,
            sortType = _sortType.value,
            filterFileTypes = filterFileTypes
        )
    }

    private val _isCreateDialog: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isCreateDialog: StateFlow<Boolean> = _isCreateDialog
    fun updateCreateDialog(value: Boolean) {
        _isCreateDialog.value = value
    }

    suspend fun getFileFilter(filterId: Long) =
        database.fileFilterQueries.queryById(filterId).executeAsOneAwait()

    suspend fun updateFileFilter(extensions: List<String>, id: Long) {
        database.fileFilterQueries.updateExtensionsById(extensions, id).awaitDatabaseReady()
    }

    suspend fun deleteFilter(fileFilter: FileFilter) {
        database.fileFilterQueries.deleteById(fileFilter.id).awaitDatabaseReady()
        syncFilterFileTypes()
    }

    suspend fun createFilter(name: String) {
        database.fileFilterQueries.insert(
            name = name,
            type = FileFilterType.Custom,
            extensions = listOf(),
            icon = null,
            sort = 0
        ).awaitDatabaseReady()
        syncFilterFileTypes()
    }

    suspend fun syncFilterFileTypes() {
        val filters = withContext(Dispatchers.Default) {
            database.fileFilterQueries.queryAllByLimit(0, 100).executeAsListAwait()
        }
        withContext(Dispatchers.Main) {
            filterFileTypes.clear()
            filterFileTypes.addAll(filters)
        }
    }

    private fun defaultSortType(): FileFilterSort {
        return FileFilterSort.NameAsc
    }

    private fun defaultHideFile(): Boolean {
        return settings.getBoolean(SettingsUtils.KEY_FILE_FILTER_SHOW_HIDDEN, false)
    }

    private fun persistPathPreference(sort: FileFilterSort, isHideFile: Boolean) {
        val scopeSnapshot = currentPreferenceScope ?: return
        scope.launch(Dispatchers.Default) {
            val timestamp = Clock.System.now().toEpochMilliseconds()
            val createdAt = database.filePathPreferenceQueries.queryByPath(
                protocol = scopeSnapshot.protocol,
                protocolId = scopeSnapshot.protocolId,
                path = scopeSnapshot.path
            ).executeAsOneOrNullAwait()?.createdAt ?: timestamp

            database.filePathPreferenceQueries.upsert(
                protocol = scopeSnapshot.protocol,
                protocolId = scopeSnapshot.protocolId,
                path = scopeSnapshot.path,
                sort = sort,
                isHideFile = isHideFile,
                createdAt = createdAt,
                updatedAt = timestamp,
                lastAccessed = timestamp
            ).awaitDatabaseReady()

            database.filePathPreferenceQueries.deleteExtras(PATH_PREFERENCE_KEEP_LIMIT)
                .awaitDatabaseReady()
        }
    }
}
