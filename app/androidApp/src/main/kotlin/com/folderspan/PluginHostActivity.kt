package com.folderspan

import android.app.ActivityManager.TaskDescription
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import com.folderspan.MainActivity.Companion.EXTRA_PLUGIN_RECOVERY_ROUTE
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.utils.installAppLogging
import org.koin.java.KoinJavaComponent.inject

private const val EXTRA_PLUGIN_ID = "com.folderspan.extra.PLUGIN_ID"
private const val EXTRA_PAGE_ID = "com.folderspan.extra.PAGE_ID"
private const val EXTRA_PROJECT_ID = "com.folderspan.extra.PROJECT_ID"

class PluginHostActivity : ComponentActivity() {
    private val settingsState: SettingsState by inject(SettingsState::class.java)
    private val hosts get() = (application as AndroidApp).pluginHosts
    private var target by mutableStateOf<PluginWindowTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!updateTarget(intent)) return
        installAppLogging()
        ensurePluginProcessRuntimeStarted()
        enableEdgeToEdge()
        setContent {
            val currentTarget = target ?: return@setContent
            val lifecycleState by lifecycle.currentStateFlow.collectAsState()
            val focused = lifecycleState == Lifecycle.State.RESUMED && LocalWindowInfo.current.isWindowFocused
            PluginStandaloneWindowContent(
                target = currentTarget,
                hostId = "android:${currentTarget.containerKey}",
                isWindowFocused = focused,
                onCloseContainer = ::finishAndRemoveTask,
                onOpenMainRecovery = ::openMainRecovery,
                onMetadataChanged = { title, _, iconBytes -> updateTaskDescription(title, iconBytes) },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateTarget(intent)
    }

    override fun onResume() {
        super.onResume()
        settingsState.synchronizeAndroidAppLanguage()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        settingsState.synchronizeAndroidAppLanguage()
    }

    override fun onDestroy() {
        hosts.remove(this)
        super.onDestroy()
    }

    private fun updateTarget(intent: Intent): Boolean {
        val pluginId = intent.getStringExtra(EXTRA_PLUGIN_ID)
        val pageId = intent.getStringExtra(EXTRA_PAGE_ID)
        val projectId = intent.getStringExtra(EXTRA_PROJECT_ID)
        if (pluginId.isNullOrBlank() || pageId.isNullOrBlank() || projectId?.isBlank() == true) {
            hosts.remove(this)
            target = null
            finishAndRemoveTask()
            return false
        }
        val newTarget = PluginWindowTarget(pluginId, pageId, projectId)
        hosts[this] = newTarget
        target = newTarget
        return true
    }

    @Suppress("DEPRECATION") // The Bitmap constructor works back to minSdk and accepts a dynamic icon.
    private fun updateTaskDescription(title: String, iconBytes: ByteArray?) {
        val icon = iconBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        setTaskDescription(TaskDescription(title, icon))
    }

    private fun openMainRecovery(route: PluginMainRecoveryRoute) {
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(EXTRA_PLUGIN_RECOVERY_ROUTE, route.name)
        })
    }
}
