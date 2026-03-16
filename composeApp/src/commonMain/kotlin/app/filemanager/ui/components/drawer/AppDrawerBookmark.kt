package app.filemanager.ui.components.drawer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.share.Share
import app.filemanager.ui.screen.bookmark.BookmarkManageScreen
import app.filemanager.ui.screen.file.FavoriteScreen
import app.filemanager.ui.screen.file.RecentScreen
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.ui.state.file.FileBookmarkState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DrawerState
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.WindowSizeClass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
@Composable
fun AppDrawerBookmark() {
    val scope = rememberCoroutineScope()

    val mainState = koinInject<MainState>()
    val isFavorite = mainState.navigator?.lastItem is FavoriteScreen
    val isRecent = mainState.navigator?.lastItem is RecentScreen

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
        if (deskType is Device) "${deskType.name} - 书签" else "书签",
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
                    if (mainState.navigator?.lastItem !is HomeScreen) {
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
