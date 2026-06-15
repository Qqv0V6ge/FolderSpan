package app.filemanager.ui.state.file

import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.PathInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkAccess
import app.filemanager.data.main.share.Share
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.MainState
import app.filemanager.ui.theme.toColorScheme
import app.filemanager.utils.LogKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class FileStateDeskSwitcher(
    private val mainScope: CoroutineScope,
    private val fileBookmarkState: FileBookmarkState,
    private val deviceState: DeviceState,
    private val mainState: MainState,
    private val currentDesk: () -> DiskBase,
    private val currentPath: () -> String,
    private val setDesk: (DiskBase) -> Unit,
    private val setPathDirectly: (String) -> Unit,
    private val setRootPath: (PathInfo) -> Unit,
    private val rememberPathForDesk: (DiskBase, String) -> Unit,
    private val rememberedPathForDesk: (DiskBase) -> String?,
    private val cancelListRequestsForDesk: suspend (DiskBase) -> Unit,
    private val getRootPaths: suspend () -> List<PathInfo>,
    private val updatePath: suspend (String) -> Unit,
    private val updateFileAndFolder: suspend () -> Unit,
) {
    fun updateDesk(
        protocol: FileProtocol,
        type: DiskBase,
        isRefresh: Boolean = true,
        pathOverride: String? = null,
    ) {
        keepProtocolForCallSiteCompatibility(protocol)
        val previousDesk = currentDesk()
        if (previousDesk == type) {
            val overridePath = resolveSameDeskPathOverride(currentPath(), pathOverride) ?: return
            if (!isRefresh) {
                setPathDirectly(overridePath)
                rememberPathForDesk(type, overridePath)
                return
            }
            mainScope.launch {
                updatePath(overridePath)
            }
            return
        }
        rememberPathForDesk(previousDesk, currentPath())
        setDesk(type)
        if (!isRefresh) return
        mainScope.launch {
            withContext(Dispatchers.Default) {
                cancelListRequestsForDesk(previousDesk)
                fileBookmarkState.load()
                val rememberedPath = resolveRememberedPath(
                    pathOverride,
                    rememberedPathForDesk(type),
                )
                val rootPaths = getRootPaths()
                if (rootPaths.isNotEmpty()) {
                    val rootPath = if (rememberedPath != null) {
                        rootPaths.firstOrNull { item -> rememberedPath.startsWith(item.path) } ?: rootPaths.first()
                    } else {
                        rootPaths.first()
                    }
                    setRootPath(rootPath)
                }

                if (type is Device) {
                    applyRemoteDeviceTheme(type)

                    val homeBookmark =
                        fileBookmarkState.bookmarks.firstOrNull { item -> item.type == DrawerBookmarkType.Home }
                    if (homeBookmark != null) {
                        updatePath(homeBookmark.path)
                    } else {
                        if (rootPaths.isNotEmpty()) {
                            updatePath(rootPaths.first().path)
                        }
                    }
                } else {
                    mainState.setRemoteColorScheme(null)
                }

                if (rememberedPath != null) {
                    updatePath(rememberedPath)
                    return@withContext
                }

                if (type is Share) {
                    updatePath("/")
                    return@withContext
                }

                if (type is NetworkAccess) {
                    val fallbackRoot = if (type is Network) type.pathSeparator else "/"
                    val rootPath = rootPaths.firstOrNull()?.path ?: fallbackRoot
                    updatePath(rootPath)
                    return@withContext
                }

                updateFileAndFolder()
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun keepProtocolForCallSiteCompatibility(protocol: FileProtocol) = Unit

    private suspend fun applyRemoteDeviceTheme(type: Device) {
        try {
            val isDark = mainState.currentDarkTheme.value
            val themeResult = when {
                type.host.isNotEmpty() -> {
                    type.host.values.firstOrNull()?.deviceRouteClient?.getDeviceTheme(isDark)
                }

                type.pathClient != null || type.bookmarkClient != null || type.fileClient != null -> {
                    deviceState.getWebRtcDeviceTheme(type.id, isDark)
                }

                else -> null
            }

            if (themeResult == null) {
                LogKit.w("远程设备 ${type.id} 当前无可用主题通道")
                mainState.setRemoteColorScheme(null)
            } else {
                themeResult.onSuccess { response ->
                    val colorScheme = response.colorScheme.toColorScheme()
                    LogKit.i("获取到远程设备ColorScheme (isDark=$isDark) 并应用")
                    mainState.setRemoteColorScheme(colorScheme)
                }.onFailure { e ->
                    LogKit.w("获取远程设备主题失败: ${e.message}", e)
                    mainState.setRemoteColorScheme(null)
                }
            }
        } catch (e: Exception) {
            LogKit.e("获取远程设备主题异常: ${e.message}", e)
            mainState.setRemoteColorScheme(null)
        }
    }
}
