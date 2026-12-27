package com.folderspan.service.webui

import kotlinx.coroutines.CancellationException

// A rejected browser promise can carry a native Error rather than a Kotlin Exception.
internal inline fun <T> loginStorageOperation(block: () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Throwable) {
    throw IllegalStateException("Web UI login storage unavailable", failure)
}
