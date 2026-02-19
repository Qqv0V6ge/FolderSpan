package app.filemanager.ui.screen.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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

    // 小屏
    if (screenType == WindowSizeClass.Compact) {
        ModalNavigationDrawer(
            drawerState = DrawerState(
                if (onboardingDrawer) {
                    DrawerValue.Closed
                } else if (expandDrawer) {
                    DrawerValue.Open
                } else {
                    DrawerValue.Closed
                },
                confirmStateChange = { item ->
                    if (onboardingDrawer) {
                        false
                    } else {
                        mainState.updateExpandDrawer(item == DrawerValue.Open)
                        true
                    }
                },
            ),
            drawerContent = {
                if (!onboardingDrawer) {
                    AppDrawer()
                }
            },
        ) {
            HomeNavigator()
        }
    } else {
        Row(Modifier.background(colorScheme.background)) {
            if (screenType != WindowSizeClass.Compact && expandDrawer && !onboardingDrawer) {
                AppDrawer()
            }
            HomeNavigator()
        }
    }
}
