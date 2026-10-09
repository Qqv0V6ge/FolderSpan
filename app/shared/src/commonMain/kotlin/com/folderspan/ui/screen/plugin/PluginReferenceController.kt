package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PluginReferenceCatalog
import com.folderspan.plugin.PluginReferenceDetail
import com.folderspan.plugin.PluginReferenceEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class PluginReferenceUiState(
    val entries: List<PluginReferenceEntry> = emptyList(),
    val hasMore: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val detail: PluginReferenceDetail? = null,
    val detailLoading: Boolean = false,
    val detailError: String? = null,
)

internal class PluginReferenceController {
    private val mutableState = MutableStateFlow(PluginReferenceUiState())
    val state = mutableState.asStateFlow()

    suspend fun loadPage(query: String, page: Int) {
        mutableState.update { it.copy(loading = true, error = null) }
        try {
            val result = PluginReferenceCatalog.search(query, page * 24)
            currentCoroutineContext().ensureActive()
            mutableState.update { it.copy(entries = result.entries, hasMore = result.hasMore, loading = false) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { mutableState.update { it.copy(loading = false, error = failure.message) } }
    }

    suspend fun loadDetail(entry: PluginReferenceEntry?) {
        mutableState.update { it.copy(detail = null, detailLoading = entry != null, detailError = null) }
        if (entry == null) return
        try {
            val result = PluginReferenceCatalog.detail(entry)
            currentCoroutineContext().ensureActive()
            mutableState.update { it.copy(detail = result, detailLoading = false) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { mutableState.update { it.copy(detailLoading = false, detailError = failure.message) } }
    }
}
