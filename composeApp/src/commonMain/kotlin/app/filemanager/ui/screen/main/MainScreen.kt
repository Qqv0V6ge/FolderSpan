package app.filemanager.ui.screen.main

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.filemanager.ui.components.drawer.AppDrawer
import app.filemanager.ui.navigator.HomeNavigator
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.WindowSizeClass
import org.koin.compose.koinInject

@Composable
fun MainScreen(screenType: WindowSizeClass) {
    val mainState = koinInject<MainState>()
    val expandDrawer by mainState.isExpandDrawer.collectAsState()
    val onboardingDrawer by mainState.isOnboardingGuideDrawer.collectAsState()
    val shouldOpenDrawer = expandDrawer && !onboardingDrawer
    val homeNavigator = remember { movableContentOf { HomeNavigator() } }
    val compactDrawerState = rememberDrawerState(
        initialValue = if (shouldOpenDrawer) DrawerValue.Open else DrawerValue.Closed,
        confirmStateChange = { item ->
            mainState.updateExpandDrawer(item == DrawerValue.Open)
            true
        },
    )

    LaunchedEffect(screenType, shouldOpenDrawer) {
        if (screenType != WindowSizeClass.Compact) {
            return@LaunchedEffect
        }

        val targetValue = if (shouldOpenDrawer) DrawerValue.Open else DrawerValue.Closed
        if (compactDrawerState.currentValue == targetValue) {
            return@LaunchedEffect
        }

        if (targetValue == DrawerValue.Open) {
            compactDrawerState.open()
        } else {
            compactDrawerState.close()
        }
    }

    // 小屏
    if (screenType == WindowSizeClass.Compact) {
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
                visible = shouldOpenDrawer,
                enter = expandHorizontally() + fadeIn(),
                exit = shrinkHorizontally() + fadeOut(),
            ) {
                AppDrawer()
            }
            homeNavigator()
        }
    }
}
