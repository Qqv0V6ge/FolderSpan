package app.filemanager.ui.navigator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.ui.state.main.MainState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.CurrentScreen
import cafe.adriel.voyager.navigator.Navigator
import org.koin.compose.koinInject

internal fun resolveHomeInitialScreen(): Screen = HomeScreen

@Composable
fun HomeNavigator() {
    val mainState = koinInject<MainState>()

    Navigator(
        screen = resolveHomeInitialScreen(),
        onBackPressed = { true }
    ) { navigator ->
        LaunchedEffect(navigator) {
            mainState.updateNavigator(navigator)
        }
        CurrentScreen()
    }
}
