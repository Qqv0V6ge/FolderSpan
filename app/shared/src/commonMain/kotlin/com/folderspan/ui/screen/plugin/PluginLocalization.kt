package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import com.folderspan.ui.state.settings.SettingsState
import org.koin.compose.koinInject

@Composable
internal fun currentPluginLanguage(): String =
    koinInject<SettingsState>().resolvedAppLanguage.collectAsState().value.languageTag
