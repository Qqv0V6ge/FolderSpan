package app.filemanager.ui.navigator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.ui.screen.main.OnboardingGuideScreen
import app.filemanager.utils.SettingsUtils
import cafe.adriel.voyager.navigator.Navigator

@Composable
fun HomeNavigator() {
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
    )
}
