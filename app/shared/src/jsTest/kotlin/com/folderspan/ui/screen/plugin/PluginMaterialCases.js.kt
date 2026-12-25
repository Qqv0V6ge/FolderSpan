package com.folderspan.ui.screen.plugin

import kotlin.js.Promise
import kotlin.js.unsafeCast
import kotlinx.coroutines.test.TestResult

internal actual fun <T> runMaterialCases(cases: List<T>, test: (T) -> TestResult): TestResult {
    var pending: dynamic = Promise.resolve(Unit)
    cases.forEach { value -> pending = pending.then { _: dynamic -> test(value) } }
    return pending.unsafeCast<TestResult>()
}
