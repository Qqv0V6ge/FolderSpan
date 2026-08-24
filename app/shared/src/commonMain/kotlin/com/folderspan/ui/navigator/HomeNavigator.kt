package com.folderspan.ui.navigator

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.folderspan.ui.navigation.AppNavigator
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.AppRoutePayloadStore
import com.folderspan.ui.navigation.BackStackAppNavigator
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.screen.main.HomeScreen
import com.folderspan.ui.state.main.MainState
import org.koin.compose.koinInject

internal fun resolveHomeInitialRoute(): AppRoute = AppRoute.Home

@Composable
fun HomeNavigator() {
    val mainState = koinInject<MainState>()
    val backStack = remember { NavBackStack(resolveHomeInitialRoute()) }
    val appNavigator = remember(backStack) { BackStackAppNavigator(backStack) }

    HomeNavigatorBindingEffect(mainState, appNavigator)
    HomeNavigatorPageIdentityEffect(mainState, appNavigator)

    CompositionLocalProvider(LocalAppNavigator provides appNavigator) {
        NavDisplay(
            backStack = backStack,
            onBack = { appNavigator.pop() },
            entryProvider = ::homeNavEntry
        )
    }
}

@Composable
internal fun HomeNavigatorBindingEffect(
    mainState: MainState,
    appNavigator: AppNavigator
) {
    DisposableEffect(mainState, appNavigator) {
        mainState.updateNavigator(appNavigator)
        onDispose {
            mainState.clearNavigator(appNavigator)
            AppRoutePayloadStore.release(appNavigator.routes)
        }
    }
}

@Composable
internal fun HomeNavigatorPageIdentityEffect(
    mainState: MainState,
    appNavigator: AppNavigator,
) {
    LaunchedEffect(mainState, appNavigator) {
        snapshotFlow { appNavigator.currentRoute }
            .collect { route ->
                mainState.updatePageIdentity(route?.routeKey ?: AppRoute.Home.routeKey)
            }
    }
}

internal fun homeNavEntry(route: AppRoute): NavEntry<AppRoute> =
    when (route) {
        AppRoute.Home -> NavEntry(
            key = route,
            contentKey = "home"
        ) {
            HomeScreen.Content()
        }

        is AppRoute.Payload -> {
            // NavDisplay keeps popped entries composed until their exit transition finishes.
            val screen = AppRoutePayloadStore.resolve(route)
            NavEntry(
                key = route,
                contentKey = route.payloadId
            ) {
                if (screen != null) {
                    screen.Content()
                } else {
                    MissingPayloadRouteContent(route)
                }
            }
        }

        else -> error("Unknown app route: $route")
    }

@Composable
private fun MissingPayloadRouteContent(route: AppRoute.Payload) {
    val navigator = LocalAppNavigator.currentOrThrow

    LaunchedEffect(route.payloadId) {
        navigator.replaceRoot(AppRoute.Home)
    }
}
