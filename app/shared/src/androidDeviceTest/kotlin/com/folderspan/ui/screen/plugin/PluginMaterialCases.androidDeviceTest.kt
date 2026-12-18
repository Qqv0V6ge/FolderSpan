package com.folderspan.ui.screen.plugin

import kotlinx.coroutines.test.TestResult

internal actual fun <T> runMaterialCases(cases: List<T>, test: (T) -> TestResult): TestResult {
    cases.forEach { test(it) }
}
