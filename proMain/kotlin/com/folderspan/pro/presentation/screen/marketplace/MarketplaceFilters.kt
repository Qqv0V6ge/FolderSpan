package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.pro.domain.model.MarketplaceFacet
import com.folderspan.pro.domain.model.marketplacePrice
import com.folderspan.pro.domain.model.marketplacePriceMinor
import kotlinx.coroutines.launch
import strings.AppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketplaceFilters(
    state: MarketplaceUiState,
    onEvent: (MarketplaceEvent) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var minimum by rememberSaveable(state.minPriceMinor) {
        mutableStateOf(state.minPriceMinor?.let { marketplacePrice(it, "CNY").removePrefix("¥") }.orEmpty())
    }
    var maximum by rememberSaveable(state.maxPriceMinor) {
        mutableStateOf(state.maxPriceMinor?.let { marketplacePrice(it, "CNY").removePrefix("¥") }.orEmpty())
    }
    val min = marketplacePriceMinor(minimum)
    val max = marketplacePriceMinor(maximum)
    val invalidAmount = (minimum.isNotEmpty() && min == null) || (maximum.isNotEmpty() && max == null)
    val invalidRange = min != null && max != null && min > max
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        modifier = modifier.testTag("catalog-filter-sheet"),
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(Modifier.fillMaxWidth().testTag("catalog-filter-content").padding(horizontal = 24.dp)) {
            Text(AppStrings.marketplace_filters, style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() })
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MarketplaceFacetMenu(AppStrings.marketplace_category, state.category, state.facets.categories,
                    Modifier.testTag("catalog-category")) { onEvent(MarketplaceEvent.CategoryChanged(it)) }
                MarketplaceFacetMenu(AppStrings.marketplace_tag, state.tag, state.facets.tags,
                    Modifier.testTag("catalog-tag")) { onEvent(MarketplaceEvent.TagChanged(it)) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(state.onlyFree, { onEvent(MarketplaceEvent.FreeChanged(!state.onlyFree)) },
                        { Text(AppStrings.ui_free) }, modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-free"))
                    FilterChip(state.onlyPaid, { onEvent(MarketplaceEvent.PaidChanged(!state.onlyPaid)) },
                        { Text(AppStrings.marketplace_paid) }, modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-paid"))
                }
                Text(AppStrings.marketplace_price, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() })
                OutlinedTextField(
                    value = minimum, onValueChange = { minimum = it }, singleLine = true,
                    isError = (minimum.isNotEmpty() && min == null) || invalidRange,
                    label = { Text(AppStrings.marketplace_min_price) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("catalog-price-min"),
                )
                OutlinedTextField(
                    value = maximum, onValueChange = { maximum = it }, singleLine = true,
                    isError = (maximum.isNotEmpty() && max == null) || invalidRange,
                    label = { Text(AppStrings.marketplace_max_price) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("catalog-price-max"),
                )
                if (invalidAmount || invalidRange) {
                    Text(
                        if (invalidAmount) AppStrings.marketplace_price_invalid else AppStrings.marketplace_price_range_invalid,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }.testTag("catalog-price-error"),
                    )
                }
                TextButton(
                    onClick = { onEvent(MarketplaceEvent.PriceRangeChanged(min, max)) },
                    enabled = !invalidAmount && !invalidRange,
                    modifier = Modifier.testTag("catalog-price-apply"),
                ) { Text(AppStrings.marketplace_apply_price) }
                TextButton(
                    onClick = {
                        minimum = ""
                        maximum = ""
                        onEvent(MarketplaceEvent.CategoryChanged(""))
                        onEvent(MarketplaceEvent.TagChanged(""))
                        onEvent(MarketplaceEvent.FreeChanged(false))
                        onEvent(MarketplaceEvent.PriceRangeChanged(null, null))
                    },
                    modifier = Modifier.testTag("catalog-clear-filters"),
                ) { Text(AppStrings.marketplace_clear_filters) }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { scope.launch { sheetState.hide(); onDismiss() } },
                    modifier = Modifier.testTag("catalog-close-filters"),
                ) { Text(AppStrings.ui_close) }
            }
            MarketplaceSnackbar(
                error = state.facetsError?.let { AppStrings.marketplace_facets_unavailable + "\n" + it },
                onRetry = { onEvent(MarketplaceEvent.ReloadFacets) },
                modifier = Modifier.testTag("catalog-facets-snackbar"),
            )
        }
    }
}

@Composable
private fun MarketplaceFacetMenu(
    label: String,
    selected: String,
    options: List<MarketplaceFacet>,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth()) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(label + ": " + (options.firstOrNull { it.slug == selected }?.name
                ?: selected.takeIf(String::isNotEmpty) ?: AppStrings.marketplace_all),
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ExpandMore, null, Modifier.padding(start = 8.dp))
        }
        DropdownMenu(expanded, { expanded = false }) {
            (listOf(MarketplaceFacet("", AppStrings.marketplace_all)) + options).forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = { expanded = false; onSelect(option.slug) },
                    trailingIcon = { if (selected == option.slug) Icon(Icons.Default.Check, null) },
                    modifier = Modifier.semantics { this.selected = selected == option.slug },
                )
            }
        }
    }
}
