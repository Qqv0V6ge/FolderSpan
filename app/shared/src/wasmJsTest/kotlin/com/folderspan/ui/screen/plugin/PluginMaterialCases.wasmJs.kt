@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.folderspan.ui.screen.plugin

import kotlin.js.Promise
import kotlinx.coroutines.test.TestResult

internal actual fun <T> runMaterialCases(cases: List<T>, test: (T) -> TestResult): TestResult {
    var pending: Promise<JsAny?> = Promise.resolve(null)
    // Older TestResult.then accepts a Unit callback and discards the returned Promise.
    // Use the standard Promise API so every Compose test finishes before the next begins.
    cases.forEach { value -> pending = pending.then { _: JsAny? -> asPromise(test(value)) } }
    return asTestResult(pending)
}

// TestResult in coroutines 1.9 declares an external Promise without the JsAny supertype.
private fun asPromise(result: TestResult): Promise<JsAny?> = js("result")

private fun asTestResult(promise: Promise<JsAny?>): TestResult = js("promise")
