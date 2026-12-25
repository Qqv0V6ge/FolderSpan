package com.folderspan

import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineScope

internal const val webPluginsAvailable = false
internal fun configureWebPluginDevelopment(scope: CoroutineScope, target: PluginWindowTarget?) = Unit
internal fun closeWebPluginDevelopment() = Unit

@Composable
internal fun WebPluginStorageEffect() = Unit
