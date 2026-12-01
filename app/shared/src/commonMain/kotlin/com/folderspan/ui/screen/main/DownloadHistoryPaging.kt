package com.folderspan.ui.screen.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.folderspan.ui.components.pagestate.PageAppendState
import com.folderspan.ui.state.file.UrlDownloadHistoryFilter
import com.folderspan.ui.state.file.UrlDownloadHistoryPage
import com.folderspan.ui.state.file.UrlDownloadItem
import com.folderspan.ui.state.file.UrlDownloadManager
import kotlinx.coroutines.CancellationException

internal class DownloadHistoryPaging {
    var items by mutableStateOf(emptyList<UrlDownloadItem>())
        private set
    var loading by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    private var nextCursor by mutableStateOf<Long?>(null)
    internal var request by mutableStateOf(0)
        private set
    val hasNext get() = nextCursor != null
    val initialLoading get() = loading && items.isEmpty()
    val appendState get() = when {
        loading -> PageAppendState.Loading
        failed -> PageAppendState.Error()
        hasNext -> PageAppendState.Idle
        else -> PageAppendState.End
    }

    fun loadMore() {
        if (!loading && (failed || hasNext)) {
            loading = true
            request++
        }
    }

    suspend fun load(read: suspend (Long?) -> UrlDownloadHistoryPage) {
        val cursor = nextCursor
        try {
            val page = read(cursor)
            items = if (cursor == null) page.items else items + page.items
            nextCursor = page.nextCursor
            failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
}

@Composable
internal fun rememberDownloadHistory(
    manager: UrlDownloadManager?,
    filter: UrlDownloadHistoryFilter,
    focusedId: String? = null,
    refresh: Int = 0,
): DownloadHistoryPaging? {
    if (manager?.supportsHistoryPaging != true) return null
    val revision by manager.historyRevision.collectAsState(0L)
    val paging = remember(manager, filter, focusedId, refresh, revision) { DownloadHistoryPaging() }
    LaunchedEffect(paging, paging.request) {
        paging.load { cursor ->
            if (focusedId == null) manager.history(filter, cursor)
            else UrlDownloadHistoryPage(listOfNotNull(manager.task(focusedId)), null)
        }
    }
    return paging
}
