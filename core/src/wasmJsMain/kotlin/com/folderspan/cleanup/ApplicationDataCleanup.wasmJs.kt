package com.folderspan.cleanup

import kotlinx.browser.window

private val WEB_AVAILABLE_CATEGORIES = setOf(
    ApplicationDataCleanupCategory.PreferencesAndAccount,
)

actual object ApplicationDataCleanup {
    actual val availableCategories: Set<ApplicationDataCleanupCategory> =
        WEB_AVAILABLE_CATEGORIES

    actual val isSupported: Boolean = true

    actual suspend fun requestCleanup(
        categories: Set<ApplicationDataCleanupCategory>
    ): Result<Unit> = runCatching {
        requireAvailableApplicationDataCleanupCategories(categories, availableCategories)

        if (ApplicationDataCleanupCategory.PreferencesAndAccount in categories) {
            clearFolderSpanWebPreferences()
        }
    }

    actual fun completePendingCleanup(): Result<Boolean> = Result.success(false)
}

private fun clearFolderSpanWebPreferences() {
    val storage = window.localStorage
    val keys = (0 until storage.length).mapNotNull(storage::key)
    keys.filter(::isFolderSpanPreferenceKey).forEach(storage::removeItem)
}
