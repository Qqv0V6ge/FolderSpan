package app.filemanager.utils

import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.db.QueryResult

suspend fun <T> QueryResult<T>.awaitDatabaseReady(): T {
    DatabaseReady.await()
    return await()
}

suspend fun <T : Any> ExecutableQuery<T>.executeAsListAwait(): List<T> {
    DatabaseReady.await()
    return execute { cursor ->
        QueryResult.AsyncValue {
            val result = mutableListOf<T>()
            while (cursor.next().await()) {
                result.add(mapper(cursor))
            }
            result
        }
    }.await()
}

suspend fun <T : Any> ExecutableQuery<T>.executeAsOneAwait(): T {
    DatabaseReady.await()
    return executeAsOneOrNullAwait()
        ?: throw NullPointerException("ResultSet returned null for $this")
}

suspend fun <T : Any> ExecutableQuery<T>.executeAsOneOrNullAwait(): T? {
    DatabaseReady.await()
    return execute { cursor ->
        QueryResult.AsyncValue {
            if (!cursor.next().await()) return@AsyncValue null
            val value = mapper(cursor)
            check(!cursor.next().await()) { "ResultSet returned more than 1 row for $this" }
            value
        }
    }.await()
}
