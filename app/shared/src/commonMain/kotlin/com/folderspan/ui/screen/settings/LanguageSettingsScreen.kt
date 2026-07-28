package com.folderspan.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.localization.AppLanguageMode
import com.folderspan.localization.AppText
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.settings.SettingsState
import org.koin.compose.koinInject
import strings.AppStrings

class LanguageSettingsScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()
        val selectedMode by settingsState.appLanguageMode.collectAsState()

        LanguageSettingsContent(
            selectedMode = selectedMode,
            onModeSelected = settingsState::setAppLanguageMode,
            onBack = navigator::pop,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LanguageSettingsContent(
    selectedMode: AppLanguageMode,
    onModeSelected: (AppLanguageMode) -> Unit,
    onBack: () -> Unit,
) {
    AppScaffold(
        topBar = {
            TopAppBar(
                title = { Text(AppStrings.settings_language_title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        LanguageOptions(
            selectedMode = selectedMode,
            onModeSelected = onModeSelected,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        )
    }
}

@Composable
internal fun LanguageOptions(
    selectedMode: AppLanguageMode,
    onModeSelected: (AppLanguageMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    GridList(modifier = modifier) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                text = AppStrings.settings_language_screen_description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        listOf(
            AppLanguageMode.System,
            AppLanguageMode.SimplifiedChinese,
            AppLanguageMode.English,
        ).forEach { mode ->
            item(
                key = mode.name,
                span = { GridItemSpan(maxLineSpan) },
            ) {
                val selected = mode == selectedMode
                ListItem(
                    headlineContent = { Text(AppText.languageTitle(mode)) },
                    supportingContent = { Text(AppText.languageDescription(mode)) },
                    trailingContent = {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("language-option-${mode.name}")
                        .semantics {
                            this.selected = selected
                        }
                        .clickable(
                            role = Role.RadioButton,
                            onClick = { onModeSelected(mode) },
                        ),
                )
            }
        }
    }
}
