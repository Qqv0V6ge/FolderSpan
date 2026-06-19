package app.filemanager

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.di.initKoin
import app.filemanager.notification.LocalNotifier
import app.filemanager.permission.PlatformPermissionProvider
import app.filemanager.root.RootManager
import app.filemanager.service.BackgroundService
import app.filemanager.share.ShareIntentHandler
import app.filemanager.shizuku.ShizukuManager
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.PathUtils
import app.filemanager.utils.SettingsUtils
import app.filemanager.widget.DeviceWidgetCommandExecutor
import app.filemanager.widget.device.DeviceWidgetSupport
import app.filemanager.widget.parseDeviceWidgetCommand
import io.github.aakira.napier.DebugAntilog
import io.github.aakira.napier.Napier
import kotlinx.coroutines.*
import org.koin.java.KoinJavaComponent.inject


class AndroidApp : Application() {
    @OptIn(DelicateCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        AndroidContextHolder.initialize(this)
        initKoin()
        SettingsUtils.init(createSettings())
        ShizukuManager.initialize(this)
        RootManager.initialize(this)
        if (SettingsUtils.isRootRequestOnStartupEnabled() && !RootManager.hasPermission()) {
            GlobalScope.launch(Dispatchers.IO) {
                RootManager.requestPermission()
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_OPEN_FILE_SHARE = "app.filemanager.action.OPEN_FILE_SHARE"
        const val EXTRA_OPEN_FILE_SHARE = "app.filemanager.extra.OPEN_FILE_SHARE"
        const val SHORTCUT_ID_OPEN_FILE_SHARE = "open_file_share"
        const val EXTRA_WIDGET_URL = "app.filemanager.extra.WIDGET_URL"
    }

    private val mainState: MainState by inject(MainState::class.java)
    private val fileState: FileState by inject(FileState::class.java)
    private val deviceState: DeviceState by inject(DeviceState::class.java)
    private lateinit var shareIntentHandler: ShareIntentHandler
    private val widgetActionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val navigator = mainState.navigator
            // 若还未建立导航，或已经在首页，则将应用移至后台；否则交由通用导航返回上一页
            when {
                navigator == null -> moveTaskToBack(true)
                navigator.lastItem != HomeScreen -> navigator.pop()
                else -> {
                    val currentPath = fileState.path.value
                    val deskType = fileState.deskType.value
                    val root = when (deskType) {
                        is Share -> "/"
                        else -> fileState.rootPath.value.path
                    }
                    if (currentPath == root) {
                        // 在首页且已是根目录，退至后台
                        moveTaskToBack(true)
                    } else {
                        if (deskType is Share && deskType.protocol == ShareProtocol.System) {
                            fileState.mainScope.launch {
                                fileState.updatePath("/")
                            }
                            return
                        }
                        // 在首页但非根目录，返回到上一级目录
                        val sep = PathUtils.getPathSeparator()
                        val trimmed = if (currentPath.endsWith(sep)) currentPath.removeSuffix(sep) else currentPath
                        val lastIndex = trimmed.lastIndexOf(sep)
                        val parent = if (lastIndex <= 0) root else trimmed.take(lastIndex)
                        fileState.mainScope.launch {
                            fileState.updatePath(if (parent.length < root.length) root else parent)
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Napier.base(DebugAntilog())

        super.onCreate(savedInstanceState)
        LocalNotifier.handleIntent(intent)
        PlatformPermissionProvider.bind(this)
        shareIntentHandler = ShareIntentHandler(this, fileState)
        prepareInitialScreen(intent)
        startBackgroundService()

        onBackPressedDispatcher.addCallback(this, backPressedCallback)
        enableEdgeToEdge()
        setContent {
            App {
                DeviceWidgetSupport()
            }
        }
        setupDragAndDrop()

        handleEntryIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        LocalNotifier.handleIntent(intent)
        handleEntryIntent(intent)
    }

    override fun onDestroy() {
        if (::shareIntentHandler.isInitialized) {
            shareIntentHandler.releaseDropPermissions()
        }
        widgetActionScope.cancel()
        super.onDestroy()
    }

    private fun setupDragAndDrop() {
        findViewById<View?>(android.R.id.content)?.setOnDragListener { _, event ->
            shareIntentHandler.handleDragEvent(event)
        }
    }

    private fun prepareInitialScreen(intent: Intent?) {
        if (shareIntentHandler.hasShareData(intent)) {
            shareIntentHandler.prepare(intent)
            mainState.requestOpenScreen(HomeScreen)
        }
    }

    private fun handleEntryIntent(intent: Intent?) {
        if (shareIntentHandler.handle(intent)) {
            mainState.requestOpenScreen(HomeScreen)
            return
        }
        handleShortcutIntent(intent)
        handleWidgetIntent(intent)
    }

    private fun handleShortcutIntent(intent: Intent?) {
        val actionMatches = intent?.action == ACTION_OPEN_FILE_SHARE
        val extraMatches = intent?.getBooleanExtra(EXTRA_OPEN_FILE_SHARE, false) == true
        val shortcutIdMatches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intent?.getStringExtra(Intent.EXTRA_SHORTCUT_ID) == SHORTCUT_ID_OPEN_FILE_SHARE
        } else {
            false
        }
        if (actionMatches || extraMatches || shortcutIdMatches) {
            mainState.requestOpenScreen(FileShareScreen)
        }
    }

    private fun handleWidgetIntent(intent: Intent?) {
        val url = intent?.getStringExtra(EXTRA_WIDGET_URL) ?: intent?.dataString
        val command = url?.let(::parseDeviceWidgetCommand) ?: return
        widgetActionScope.launch {
            DeviceWidgetCommandExecutor.execute(command, deviceState, fileState)
        }
    }

    private fun startBackgroundService() {
        BackgroundService.start(this)
    }
}

actual fun openUrl(url: String?) {
    val uri = url?.toUri() ?: return
    val intent = Intent().apply {
        action = Intent.ACTION_VIEW
        data = uri
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    androidContext().startActivity(intent)
}


@Preview
@Composable
fun AppAndroidPreview() {
    App()
}
