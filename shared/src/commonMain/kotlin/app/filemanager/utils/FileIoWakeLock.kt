package app.filemanager.utils

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow

interface FileIoWakeLockHandle {
    fun release()
}

expect object FileIoWakeLock {
    fun acquire(reason: String): FileIoWakeLockHandle
}

@PublishedApi
internal inline fun <T> withWakeLock(
    acquire: () -> FileIoWakeLockHandle,
    block: () -> T,
): T {
    val handle = acquire()
    return try {
        block()
    } finally {
        handle.release()
    }
}

inline fun <T> withFileIoWakeLock(
    reason: String,
    block: () -> T,
): T = withWakeLock(
    acquire = { FileIoWakeLock.acquire(reason) },
    block = block,
)

suspend inline fun <T> withFileIoWakeLockSuspend(
    reason: String,
    block: suspend () -> T,
): T {
    val handle = FileIoWakeLock.acquire(reason)
    return try {
        block()
    } finally {
        handle.release()
    }
}

@PublishedApi
internal fun <T> Flow<T>.withWakeLock(
    acquire: () -> FileIoWakeLockHandle,
): Flow<T> = flow {
    val handle = acquire()
    try {
        collect { item -> emit(item) }
    } finally {
        handle.release()
    }
}

fun <T> Flow<T>.withFileIoWakeLock(reason: String): Flow<T> = withWakeLock {
    FileIoWakeLock.acquire(reason)
}
