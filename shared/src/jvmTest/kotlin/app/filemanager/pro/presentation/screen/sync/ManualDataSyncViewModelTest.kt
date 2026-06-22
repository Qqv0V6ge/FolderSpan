package app.filemanager.pro.presentation.screen.sync

import app.filemanager.pro.domain.usecase.ManualSyncCategory
import kotlin.test.Test
import kotlin.test.assertEquals

class ManualDataSyncViewModelTest {
    @Test
    fun defaultItemsIncludeAllManualSyncCategoriesInDisplayOrder() {
        val items = ManualDataSyncCategoryItem.defaultItems()

        assertEquals(
            listOf(
                ManualSyncCategory.Bookmarks,
                ManualSyncCategory.Favorites,
                ManualSyncCategory.Devices,
                ManualSyncCategory.Roles,
                ManualSyncCategory.Settings,
                ManualSyncCategory.Networks,
                ManualSyncCategory.SyncTasks,
            ),
            items.map { it.category },
        )
    }
}
