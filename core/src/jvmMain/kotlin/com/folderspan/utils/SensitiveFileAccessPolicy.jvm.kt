package com.folderspan.utils

import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory

internal actual fun platformSensitivePathRules(): List<SensitivePathRule> = listOf(
    SensitivePathRule(
        path = resolveDesktopApplicationDataDirectory().toString(),
        sensitivity = FileSensitivity.Critical,
        category = "application_private_data",
    )
)
