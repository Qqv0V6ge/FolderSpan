package app.filemanager.ui.navigator

import app.filemanager.ui.screen.main.HomeScreen
import kotlin.test.Test
import kotlin.test.assertSame

class HomeNavigatorTest {
    @Test
    fun initialScreenIsAlwaysHome() {
        assertSame(HomeScreen, resolveHomeInitialScreen())
    }
}
