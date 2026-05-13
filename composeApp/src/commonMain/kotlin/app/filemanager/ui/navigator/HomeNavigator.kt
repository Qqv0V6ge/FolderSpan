package app.filemanager.ui.navigator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.ui.screen.main.OnboardingGuideScreen
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.SettingsUtils
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import org.koin.compose.koinInject

@Composable
fun HomeNavigator() {
    val mainState = koinInject<MainState>()
    val initialScreen = remember {
        if (SettingsUtils.isOnboardingGuideShown()) {
            HomeScreen
        } else {
            SettingsUtils.setOnboardingGuideShown(true)
            OnboardingGuideScreen(openAsEntry = true)
        }
    }

    Navigator(
        screen = initialScreen,
        onBackPressed = { true }
    ) { navigator ->
        LaunchedEffect(navigator) {
            mainState.updateNavigator(navigator)
        }
        CurrentScreen()
    }
}
