package com.folderspan.ui.screen.plugin

import kotlinx.coroutines.test.TestResult

/** Each browser case must settle before the next Compose test starts. */
internal expect fun <T> runMaterialCases(cases: List<T>, test: (T) -> TestResult): TestResult
