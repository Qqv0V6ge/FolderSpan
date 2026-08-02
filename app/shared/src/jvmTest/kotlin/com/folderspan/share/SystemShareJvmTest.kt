package com.folderspan.share

import kotlin.test.Test
import kotlin.test.assertFalse

class SystemShareJvmTest {
    @Test
    fun desktopShareDoesNotOpenOrExecuteSelectedFile() {
        assertFalse(
            shareSystemItems(
                listOf(
                    SystemShareItem(
                        path = "/tmp/untrusted-active-content",
                        displayName = "untrusted-active-content",
                        mimeType = "application/octet-stream",
                        isDirectory = false,
                    )
                )
            )
        )
    }
}
