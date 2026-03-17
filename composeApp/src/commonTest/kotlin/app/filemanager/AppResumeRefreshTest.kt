package app.filemanager

import app.filemanager.ui.screen.file.FavoriteScreen
import app.filemanager.ui.screen.main.HomeScreen
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppResumeRefreshTest {
    @Test
    fun onlyRefreshesOnHomeScreenAfterResume() {
        assertTrue(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = false,
                currentScreen = HomeScreen,
                isFileLoading = false
            )
        )
        assertFalse(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = false,
                currentScreen = FavoriteScreen(),
                isFileLoading = false
            )
        )
    }

    @Test
    fun skipsRefreshOnFirstResumeOrWhileLoading() {
        assertFalse(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = true,
                currentScreen = HomeScreen,
                isFileLoading = false
            )
        )
        assertFalse(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = false,
                currentScreen = HomeScreen,
                isFileLoading = true
            )
        )
    }

    @Test
    fun systemShareRetryOnlyContinuesWhileVisibleEntriesUnchanged() {
        assertTrue(
            shouldRetrySystemShareResumeRefresh(
                previousPaths = setOf("content://bundle/1"),
                currentPaths = setOf("content://bundle/1")
            )
        )
        assertFalse(
            shouldRetrySystemShareResumeRefresh(
                previousPaths = setOf("content://bundle/1"),
                currentPaths = setOf("content://bundle/2")
            )
        )
    }
}
