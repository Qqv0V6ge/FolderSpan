package app.filemanager.pro.core.ui.components

import androidx.compose.material3.SnackbarDuration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProSnackbarTest {
    @Test
    fun blankMessageDoesNotCreatePrompt() {
        assertNull(proSnackbarPrompt("   "))
    }

    @Test
    fun promptTrimsMessageAndKeepsTone() {
        val prompt = proSnackbarPrompt(
            message = "  保存成功  ",
            tone = AuthStatusTone.Success,
        )

        assertEquals("保存成功", prompt?.message)
        assertEquals(AuthStatusTone.Success, prompt?.tone)
        assertEquals(SnackbarDuration.Short, prompt?.duration)
    }

    @Test
    fun errorAndActionPromptUseLongDurationByDefault() {
        assertEquals(
            SnackbarDuration.Long,
            proSnackbarPrompt(
                message = "保存失败",
                tone = AuthStatusTone.Error,
            )?.duration,
        )
        assertEquals(
            SnackbarDuration.Long,
            proSnackbarPrompt(
                message = "确认覆盖？",
                actionLabel = "确认",
            )?.duration,
        )
    }
}
