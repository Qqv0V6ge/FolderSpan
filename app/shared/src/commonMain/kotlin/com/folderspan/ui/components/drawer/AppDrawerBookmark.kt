package com.folderspan.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.share.Share
import com.folderspan.ui.navigation.matchesScreen
import com.folderspan.ui.navigation.popUntilRoot
import com.folderspan.ui.screen.bookmark.BookmarkManageScreen
import com.folderspan.ui.screen.file.FavoriteScreen
import com.folderspan.ui.screen.file.RecentScreen
import com.folderspan.ui.state.file.FileBookmarkState
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.main.DrawerState
import com.folderspan.ui.state.main.MainState
import com.folderspan.utils.WindowSizeClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun AppDrawerBookmark() {
    val scope = rememberCoroutineScope()

    val mainState = koinInject<MainState>()
    val currentRoute = mainState.currentRoute
    val isFavorite = currentRoute.matchesScreen(FavoriteScreen())
    val isRecent = currentRoute.matchesScreen(RecentScreen())

    val fileState = koinInject<FileState>()
    val path by fileState.path.collectAsState()
    val deskType by fileState.deskType.collectAsState()

    val drawerState = koinInject<DrawerState>()
    val isExpandBookmark by drawerState.isExpandBookmark.collectAsState()

    val fileBookmarkState = koinInject<FileBookmarkState>()

    LaunchedEffect(Unit) {
        fileBookmarkState.load()
    }

    AppDrawerItem(
        if (deskType is Device) "${deskType.name.split("-").firstOrNull() ?: ""} - 书签" else "书签",
        actions = {
            Row {
                Icon(
                    Icons.Default.History,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(RecentScreen()) },
                    tint = if (isRecent) MaterialTheme.colorScheme.primary else LocalContentColor.current
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Favorite,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { mainState.pushScreen(FavoriteScreen()) },
                    tint = if (isFavorite) MaterialTheme.colorScheme.primary else LocalContentColor.current
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.BookmarkAdd,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable {
                            mainState.pushScreen(BookmarkManageScreen())
                        }
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    if (isExpandBookmark) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    null,
                    Modifier.clip(RoundedCornerShape(25.dp))
                        .clickable { drawerState.updateExpandBookmark(!isExpandBookmark) }
                )
            }
        }
    ) {
        if (!isExpandBookmark) return@AppDrawerItem
        for (bookmark in fileBookmarkState.bookmarks) {
            NavigationDrawerItem(
                icon = { Icon(bookmark.icon(), null) },
                label = { Text(bookmark.name) },
                selected = !isFavorite && !isRecent && path == bookmark.path,
                onClick = {
                    scope.launch(Dispatchers.Default) {
                        if (deskType is Share) {
                            fileState.updateDesk(
                                protocol = FileProtocol.Local,
                                type = Local(),
                                pathOverride = bookmark.path
                            )
                        } else {
                            fileState.updatePath(bookmark.path)
                        }
                    }
                    if (mainState.navigator?.canPop == true) {
                        mainState.navigator?.popUntilRoot()
                    }
                    if (mainState.windowSize == WindowSizeClass.Compact) {
                        mainState.updateExpandDrawer(false)
                    }
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
            )
        }
    }
}
