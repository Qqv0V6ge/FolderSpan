package app.filemanager.ui.screen.main

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.filemanager.ui.components.drawer.AppDrawer
import app.filemanager.ui.navigator.HomeNavigator
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.WindowSizeClass
import kotlinx.coroutines.flow.distinctUntilChanged
import org.koin.compose.koinInject

@Composable
fun MainScreen(screenType: WindowSizeClass) {
    val mainState = koinInject<MainState>()
    val expandDrawer by mainState.isExpandDrawer.collectAsState()
    val homeNavigator = remember { movableContentOf { HomeNavigator() } }
    val compactDrawerState = rememberDrawerState(
        initialValue = if (expandDrawer) DrawerValue.Open else DrawerValue.Closed,
        confirmStateChange = { true },
    )

    BoxWithConstraints {
        val useModalNavigationDrawer = screenType == WindowSizeClass.Compact ||
            shouldUseModalNavigationDrawer(
                screenWidth = maxWidth,
                drawerWidth = DrawerDefaults.MaximumDrawerWidth,
            )

        LaunchedEffect(useModalNavigationDrawer, compactDrawerState) {
            if (!useModalNavigationDrawer) {
                return@LaunchedEffect
            }

            snapshotFlow { compactDrawerState.currentValue }
                .distinctUntilChanged()
                .collect { currentValue ->
                    val isOpen = currentValue == DrawerValue.Open
                    val currentExpandDrawer = mainState.isExpandDrawer.value

                    if (currentExpandDrawer != isOpen) {
                        mainState.updateExpandDrawer(isOpen)
                    }
                }
        }

        LaunchedEffect(useModalNavigationDrawer, expandDrawer) {
            if (!useModalNavigationDrawer) {
                return@LaunchedEffect
            }

            val targetValue = if (expandDrawer) DrawerValue.Open else DrawerValue.Closed
            if (compactDrawerState.targetValue == targetValue) {
                return@LaunchedEffect
            }

            if (targetValue == DrawerValue.Open) {
                compactDrawerState.open()
            } else {
                compactDrawerState.close()
            }
        }

        if (useModalNavigationDrawer) {
            ModalNavigationDrawer(
                drawerState = compactDrawerState,
                drawerContent = {
                    AppDrawer()
                },
            ) {
                homeNavigator()
            }
        } else {
            Row(Modifier.background(colorScheme.background)) {
                AnimatedVisibility(
                    visible = expandDrawer,
                    enter = expandHorizontally() + fadeIn(),
                    exit = shrinkHorizontally() + fadeOut(),
                ) {
                    AppDrawer()
                }
                homeNavigator()
            }
        }
    }
}

internal fun shouldUseModalNavigationDrawer(screenWidth: Dp, drawerWidth: Dp): Boolean =
    screenWidth < drawerWidth * 2f
