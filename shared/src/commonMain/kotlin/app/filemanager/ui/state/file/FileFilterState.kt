package app.filemanager.ui.state.file

import androidx.compose.runtime.mutableStateListOf
import app.filemanager.data.file.FileFilterSort
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.db.FileFilter
import app.filemanager.db.FileManagerDatabase
import app.filemanager.utils.SettingsUtils
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.extensions.filter
import app.filemanager.utils.executeAsListAwait
import app.filemanager.utils.executeAsOneAwait
import com.russhwolf.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class FileFilterState(private val settings: Settings) : KoinComponent {
    private val database by inject<FileManagerDatabase>()
    private val scope = MainScope()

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

    private val _sortType: MutableStateFlow<FileFilterSort> = MutableStateFlow(loadSortType())
    val sortType: StateFlow<FileFilterSort> = _sortType
    fun updateSortType(value: FileFilterSort, persist: Boolean = true) {
        _sortType.value = value
        if (persist) {
            settings.putString(SettingsUtils.KEY_FILE_FILTER_SORT, value.name)
        }
        _updateKey.value++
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
            settings.putBoolean(SettingsUtils.KEY_FILE_FILTER_SHOW_HIDDEN, value)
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

    private fun loadSortType(): FileFilterSort {
        val raw = settings.getString(SettingsUtils.KEY_FILE_FILTER_SORT, FileFilterSort.NameAsc.name)
        return runCatching { FileFilterSort.valueOf(raw) }.getOrDefault(FileFilterSort.NameAsc)
    }
}
