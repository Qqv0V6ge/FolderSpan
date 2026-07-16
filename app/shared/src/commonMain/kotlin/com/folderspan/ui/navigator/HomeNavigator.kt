package com.folderspan.ui.navigator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.BackStackAppNavigator
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.screen.main.HomeScreen
import com.folderspan.ui.state.main.MainState
import org.koin.compose.koinInject

internal fun resolveHomeInitialRoute(): AppRoute = AppRoute.Home

@Composable
fun HomeNavigator() {
    val mainState = koinInject<MainState>()
    val backStack = remember { NavBackStack(resolveHomeInitialRoute()) }
    val appNavigator = remember(backStack) { BackStackAppNavigator(backStack) }

    DisposableEffect(appNavigator) {
        mainState.updateNavigator(appNavigator)
        onDispose {
            mainState.clearNavigator(appNavigator)
        }
    }

    CompositionLocalProvider(LocalAppNavigator provides appNavigator) {
        NavDisplay(
            backStack = backStack,
            onBack = { appNavigator.pop() },
            entryProvider = ::homeNavEntry
        )
    }
}

private fun homeNavEntry(route: AppRoute): NavEntry<AppRoute> =
    NavEntry(
        key = route,
        contentKey = when (route) {
            AppRoute.Home -> "home"
            is AppRoute.Payload -> route.payloadId
            else -> route.toString()
        }
    ) { key ->
        when (key) {
            AppRoute.Home -> HomeScreen.Content()
            is AppRoute.Payload -> {
                val screen = AppRoutePayloadStore.resolve(key)
                    ?: error("Missing payload for route: ${key.routeKey}")
                screen.Content()
            }
            else -> error("Unknown app route: $key")
        }
    }
