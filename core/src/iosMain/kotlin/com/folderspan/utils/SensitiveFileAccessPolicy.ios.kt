package com.folderspan.utils

import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSTemporaryDirectory

internal actual fun platformSensitivePathRules(): List<SensitivePathRule> = listOf(
    SensitivePathRule(
        path = NSHomeDirectory().trimEnd('/') + "/Library",
        sensitivity = FileSensitivity.Critical,
        category = "application_private_data",
    ),
    SensitivePathRule(
        path = NSTemporaryDirectory(),
        sensitivity = FileSensitivity.Sensitive,
        category = "application_cache",
    ),
)
