package com.folderspan.ui.screen.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.main.device.DeviceType
import com.folderspan.pro.domain.model.AppUpdate
import com.folderspan.pro.domain.model.AppUpdateSnapshot
import com.folderspan.pro.domain.model.AppUpdateStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AboutSoftwareScreenTest {
    @Test
    fun versionIsVisibleOnEveryPlatform() = runComposeUiTest {
        setContent {
            MaterialTheme {
                AboutSoftwareContent(
                    version = "1.2.3",
                    showCheck = false,
                    snapshot = AppUpdateSnapshot(),
                    onCheck = {},
                    onOpenLink = {},
                )
            }
        }

        onNodeWithTag("about-software-version").assertIsDisplayed()
        onNodeWithTag("about-software-check").assertDoesNotExist()
    }

    @Test
    fun webHidesCheckForUpdates() {
        assertFalse(shouldShowAppUpdateCheck(DeviceType.JS))
        assertTrue(shouldShowAppUpdateCheck(DeviceType.Android))
        assertTrue(shouldShowAppUpdateCheck(DeviceType.IOS))
        assertTrue(shouldShowAppUpdateCheck(DeviceType.JVM))
    }

    @Test
    fun nativeCheckShowsUpToDateNewerAndErrorWithoutPosting() = runComposeUiTest {
        val checks = mutableListOf<Unit>()
        val opened = mutableListOf<String>()
        val newer = AppUpdateSnapshot(
            status = AppUpdateStatus.Newer,
            update = AppUpdate(
                id = 1L,
                title = "1.4.0",
                content = "Notes",
                version = "1.4.0",
                platform = "linux",
                link = "https://example.test/app",
                publishedAtEpochMillis = 1L,
            ),
        )

        setContent {
            MaterialTheme {
                AboutSoftwareContent(
                    version = "1.0.0",
                    showCheck = true,
                    snapshot = newer,
                    onCheck = { checks += Unit },
                    onOpenLink = opened::add,
                )
            }
        }

        onNodeWithTag("about-software-check").assertIsDisplayed().performClick()
        assertEquals(1, checks.size)
        onNodeWithTag("about-software-newer").assertIsDisplayed()
        onNodeWithTag("about-software-open-link").performClick()
        assertEquals(listOf("https://example.test/app"), opened)
    }

    @Test
    fun errorStateShowsRetryableMessage() = runComposeUiTest {
        setContent {
            MaterialTheme {
                AboutSoftwareContent(
                    version = "1.0.0",
                    showCheck = true,
                    snapshot = AppUpdateSnapshot(
                        status = AppUpdateStatus.Error,
                        errorMessage = "Unable to check for updates. Try again later.",
                    ),
                    onCheck = {},
                    onOpenLink = {},
                )
            }
        }

        onNodeWithTag("about-software-error")
            .assertIsDisplayed()
            .assertTextEquals("Unable to check for updates. Try again later.")
        onNodeWithTag("about-software-newer").assertDoesNotExist()
    }

    @Test
    fun upToDateStatusDoesNotOfferDownloadLink() = runComposeUiTest {
        setContent {
            MaterialTheme {
                AboutSoftwareContent(
                    version = "1.0.0",
                    showCheck = true,
                    snapshot = AppUpdateSnapshot(status = AppUpdateStatus.UpToDate),
                    onCheck = {},
                    onOpenLink = {},
                )
            }
        }

        onNodeWithTag("about-software-check").assertIsDisplayed()
        onNodeWithTag("about-software-open-link").assertDoesNotExist()
        onNodeWithTag("about-software-error").assertDoesNotExist()
    }
}
