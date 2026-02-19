package app.filemanager.ui.state.main

import androidx.compose.material3.ColorScheme
import app.filemanager.extensions.pushSafe
import app.filemanager.utils.WindowSizeClass
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class ColorSchemes(
    val light: ColorScheme,
    val dark: ColorScheme
)

class MainState {
    // 是否展开抽屉的状态流
    private val _isExpandDrawer: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val isExpandDrawer: StateFlow<Boolean> = _isExpandDrawer

    // 更新是否展开抽屉的方法
    fun updateExpandDrawer(value: Boolean) {
        _isExpandDrawer.value = value
    }

    // 当前是否使用引导页专用 Drawer 内容
    private val _isOnboardingGuideDrawer: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isOnboardingGuideDrawer: StateFlow<Boolean> = _isOnboardingGuideDrawer

    fun updateOnboardingGuideDrawer(value: Boolean) {
        _isOnboardingGuideDrawer.value = value
    }

    // 引导页当前选中的页面入口
    private val _onboardingGuidePageId: MutableStateFlow<String> = MutableStateFlow("local-page")
    val onboardingGuidePageId: StateFlow<String> = _onboardingGuidePageId

    fun updateOnboardingGuidePageId(value: String) {
        _onboardingGuidePageId.value = value
    }

    fun pushScreen(screen: Screen) {
        if (windowSize == WindowSizeClass.Compact) {
            updateExpandDrawer(false)
        }
        navigator?.pushSafe(screen)
    }

    // 是否为编辑路径状态的状态流
    private val _isEditPath: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isEditPath: StateFlow<Boolean> = _isEditPath

    // 更新是否为编辑路径状态的方法
    fun updateEditPath(value: Boolean) {
        _isEditPath.value = value
    }

    // 远程设备ColorScheme（临时状态，不持久化）
    private val _remoteColorScheme = MutableStateFlow<ColorScheme?>(null)
    val remoteColorScheme: StateFlow<ColorScheme?> = _remoteColorScheme

    fun setRemoteColorScheme(colorScheme: ColorScheme?) {
        _remoteColorScheme.value = colorScheme
    }

    // 当前设备的light和dark ColorScheme（用于服务端API返回）
    private val _currentColorSchemes = MutableStateFlow<ColorSchemes?>(null)
    val currentColorSchemes: StateFlow<ColorSchemes?> = _currentColorSchemes

    fun setCurrentColorSchemes(schemes: ColorSchemes) {
        _currentColorSchemes.value = schemes
    }

    // 当前暗黑模式状态
    private val _currentDarkTheme = MutableStateFlow(false)
    val currentDarkTheme: StateFlow<Boolean> = _currentDarkTheme

    fun setCurrentDarkTheme(isDark: Boolean) {
        _currentDarkTheme.value = isDark
    }

    var windowSize: WindowSizeClass = WindowSizeClass.Expanded

    var navigator: Navigator? = null

    private var pendingScreen: Screen? = null

    fun updateNavigator(navigator: Navigator?) {
        this.navigator = navigator
        val screen = pendingScreen
        if (navigator != null && screen != null) {
            pendingScreen = null
            pushScreen(screen)
        }
    }

    fun requestOpenScreen(screen: Screen) {
        if (navigator == null) {
            pendingScreen = screen
        } else {
            pushScreen(screen)
        }
    }
}
