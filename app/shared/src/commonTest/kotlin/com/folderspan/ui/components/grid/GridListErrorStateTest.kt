package com.folderspan.ui.components.grid

import com.folderspan.exception.EmptyDataException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import strings.AppStrings

class GridListErrorStateTest {
    @Test
    fun emptyDataStatePreservesLocalizedMessage() {
        val state = GridListErrorState.EmptyData(AppStrings.ui_no_sync_tasks_yet)

        assertEquals(AppStrings.ui_no_sync_tasks_yet, state.message)
    }

    @Test
    fun emptyDataExceptionPreservesSpecificMessage() {
        val state = EmptyDataException("specific empty state").toGridListErrorState()

        assertIs<GridListErrorState.EmptyData>(state)
        assertEquals("specific empty state", state.message)
    }

    @Test
    fun failureStatePreservesSpecificErrorMessage() {
        val state = IllegalStateException("specific failure").toGridListErrorState()

        assertIs<GridListErrorState.Failure>(state)
        assertEquals("specific failure", state.message)
    }
}
