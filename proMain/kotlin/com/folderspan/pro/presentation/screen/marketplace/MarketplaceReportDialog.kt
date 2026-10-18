package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.pro.domain.model.reportLength
import strings.AppStrings

@Composable
internal fun MarketplaceReportDialog(
    state: MarketplaceReportState,
    name: String,
    version: String,
    onEvent: (MarketplaceEvent) -> Unit,
) {
    var category by remember { mutableStateOf<String?>(null) }
    var reason by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    val selectedCategory = category?.takeIf { key -> state.categories.any { it.key == key } }
    val valid = reason.isNotBlank() && reason.trim().reportLength() <= 200 &&
        description.trim().reportLength() <= 4000 && contact.trim().reportLength() <= 128
    AlertDialog(
        onDismissRequest = { if (!state.submitting) onEvent(MarketplaceEvent.CloseReport) },
        modifier = Modifier.testTag("marketplace-report-dialog"),
        title = { Text(AppStrings.marketplace_report) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("$name · $version", style = MaterialTheme.typography.titleSmall)
                Text(AppStrings.marketplace_report_hint)
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.categoriesLoaded) Box {
                    OutlinedButton(
                        onClick = { expanded = true }, enabled = !state.submitting,
                        modifier = Modifier.fillMaxWidth().testTag("marketplace-report-category"),
                    ) {
                        Text(state.categories.firstOrNull { it.key == selectedCategory }?.label ?: AppStrings.marketplace_report_category)
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        DropdownMenuItem(text = { Text(AppStrings.marketplace_report_category_optional) }, onClick = { category = null; expanded = false })
                        state.categories.forEach { item ->
                            DropdownMenuItem(text = { Text(item.label) }, onClick = { category = item.key; expanded = false })
                        }
                    }
                }
                OutlinedTextField(
                    reason, { if (it.reportLength() <= 200) reason = it },
                    label = { Text(AppStrings.marketplace_report_reason) }, enabled = !state.submitting,
                    modifier = Modifier.fillMaxWidth().testTag("marketplace-report-reason"),
                )
                OutlinedTextField(
                    description, { if (it.reportLength() <= 4000) description = it }, minLines = 3,
                    label = { Text(AppStrings.marketplace_report_description) }, enabled = !state.submitting,
                    modifier = Modifier.fillMaxWidth().testTag("marketplace-report-description"),
                )
                OutlinedTextField(
                    contact, { if (it.reportLength() <= 128) contact = it }, singleLine = true,
                    label = { Text(AppStrings.marketplace_report_contact) }, enabled = !state.submitting,
                    modifier = Modifier.fillMaxWidth().testTag("marketplace-report-contact"),
                )
                state.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (!state.categoriesLoaded) TextButton(onClick = { onEvent(MarketplaceEvent.ReloadReportCategories) }, enabled = !state.loading) {
                        Text(AppStrings.marketplace_report_retry)
                    }
                }
                if (state.submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onEvent(MarketplaceEvent.SubmitReport(reason, selectedCategory, description, contact)) },
                enabled = valid && state.categoriesLoaded && !state.loading && !state.submitting,
                modifier = Modifier.testTag("marketplace-report-submit"),
            ) { Text(if (state.submitting) AppStrings.marketplace_report_submitting else AppStrings.marketplace_report_submit) }
        },
        dismissButton = {
            TextButton(onClick = { onEvent(MarketplaceEvent.CloseReport) }, enabled = !state.submitting) { Text(AppStrings.ui_cancel) }
        },
    )
}
