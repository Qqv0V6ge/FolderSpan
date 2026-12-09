package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.Composable
import com.folderspan.plugin.PendingPluginFilePicker
import com.folderspan.plugin.PluginFilePickerController

internal actual val pluginBrowserFilePicker: PluginFilePicker? = null

@Composable
internal actual fun PluginBrowserVideoPickerButton(controller: PluginFilePickerController, request: PendingPluginFilePicker) = Unit
