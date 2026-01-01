package app.filemanager.ui.navigator

import androidx.compose.runtime.Composable
import app.filemanager.ui.screen.main.HomeScreen
import cafe.adriel.voyager.navigator.Navigator

@Composable
fun HomeNavigator() {
    Navigator(
        screen = HomeScreen,
        onBackPressed = { currentScreen ->
            true
        }
    )
}
