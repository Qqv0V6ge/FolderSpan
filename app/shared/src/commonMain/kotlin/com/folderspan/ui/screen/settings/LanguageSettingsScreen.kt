package com.folderspan.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.folderspan.localization.AppLanguageMode
import com.folderspan.localization.AppText
import strings.AppStrings

@Composable
internal fun LanguageOptions(
    selectedMode: AppLanguageMode,
    onModeSelected: (AppLanguageMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            AppStrings.settings_language_screen_description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(16.dp),
        )
        listOf(AppLanguageMode.System, AppLanguageMode.SimplifiedChinese, AppLanguageMode.English).forEach { mode ->
            val selected = mode == selectedMode
            ListItem(
                headlineContent = { Text(AppText.languageTitle(mode), style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text(AppText.languageDescription(mode)) },
                trailingContent = { RadioButton(selected, onClick = null) },
                colors = ListItemDefaults.colors(
                    containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLowest,
                ),
                modifier = Modifier.fillMaxWidth()
                    .testTag("language-option-${mode.name}")
                    .selectable(selected, role = Role.RadioButton) { onModeSelected(mode) },
            )
        }
    }
}
