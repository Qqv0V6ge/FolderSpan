package app.filemanager.pro.presentation.screen.marketplace

import app.filemanager.pro.data.remote.PluginPagingSource
import app.filemanager.pro.domain.repository.PluginRepository
import app.filemanager.pro.domain.model.MarketplaceQuery
import app.filemanager.pro.domain.model.PluginCardUi
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceEvent
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceUiState

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update

class MarketplaceViewModel(
    private val repository: PluginRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(MarketplaceUiState())
    val state: StateFlow<MarketplaceUiState> = _state.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val plugins: Flow<PagingData<PluginCardUi>> = state
        .debounce(250)
        .distinctUntilChanged()
        .flatMapLatest { state ->
            Pager(
                config = PagingConfig(
                    pageSize = 20,
                    initialLoadSize = 20,
                    prefetchDistance = 5,
                    enablePlaceholders = false,
                ),
                pagingSourceFactory = {
                    PluginPagingSource(
                        repository = repository,
                        query = MarketplaceQuery(
                            pageSize = 20,
                            keyword = state.query.takeIf { it.isNotBlank() },
                        ),
                    )
                },
            ).flow
        }
        .cachedIn(viewModelScope)

    fun onEvent(event: MarketplaceEvent) {
        when (event) {
            is MarketplaceEvent.QueryChanged -> {
                _state.update { it.copy(query = event.value) }
            }
        }
    }
}
