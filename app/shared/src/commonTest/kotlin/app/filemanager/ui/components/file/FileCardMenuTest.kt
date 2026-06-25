package app.filemanager.ui.components.file

import kotlin.test.Test
import kotlin.test.assertEquals

class FileCardMenuTest {
    @Test
    fun fileCardMenuCompositionDoesNotRequireNavigator() {
        assertEquals(false, shouldRequireNavigatorForFileCardMenuComposition())
    }
}
