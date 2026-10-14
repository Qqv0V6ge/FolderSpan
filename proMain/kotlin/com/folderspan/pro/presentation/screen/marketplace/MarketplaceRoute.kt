package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.compose.collectAsLazyPagingItems
import com.folderspan.pro.domain.repository.MarketplaceRepository

@Composable
fun MarketplaceRoute(
    viewModelKey: String? = null,
    repository: MarketplaceRepository,
    onNavigateToLogin: () -> Unit,
    onNavigateToUserProfile: () -> Unit,
) {
    val viewModel = viewModel(key = viewModelKey) { MarketplaceViewModel(repository) }
    androidx.lifecycle.compose.LifecycleStartEffect(viewModel) {
        viewModel.foreground(true)
        onStopOrDispose { viewModel.foreground(false) }
    }
    val state by viewModel.state.collectAsState()
    val pagingItems = viewModel.plugins.collectAsLazyPagingItems()

    androidx.compose.runtime.LaunchedEffect(strings.AppStrings.marketplace_category) {
        viewModel.onEvent(MarketplaceEvent.ReloadFacets)
        pagingItems.refresh()
    }
    MarketplacePage(
        state = state,
        onNavigateToLogin = onNavigateToLogin,
        pagingItems = pagingItems,
        onEvent = viewModel::onEvent,
        onNavigateToUserProfile = onNavigateToUserProfile,
    )
}
