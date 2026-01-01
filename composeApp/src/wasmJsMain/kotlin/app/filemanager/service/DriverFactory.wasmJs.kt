package app.filemanager.service

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.filemanager.utils.DatabaseReady

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        DatabaseReady.markReady()
        return NoopSqlDriver()
    }
}

private class NoopSqlDriver : SqlDriver {
    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?
    ): QueryResult<R> {
        binders?.invoke(NoopSqlPreparedStatement)
        return mapper(NoopSqlCursor())
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?
    ): QueryResult<Long> {
        binders?.invoke(NoopSqlPreparedStatement)
        return QueryResult.Value(0L)
    }

    override fun newTransaction(): QueryResult<Transacter.Transaction> =
        QueryResult.Value(NoopTransaction())

    override fun currentTransaction(): Transacter.Transaction? = null

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) = Unit

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = Unit

    override fun notifyListeners(vararg queryKeys: String) = Unit

    override fun close() = Unit
}

private object NoopSqlPreparedStatement : SqlPreparedStatement {
    override fun bindBytes(index: Int, bytes: ByteArray?) = Unit

    override fun bindLong(index: Int, long: Long?) = Unit

    override fun bindDouble(index: Int, double: Double?) = Unit

    override fun bindString(index: Int, string: String?) = Unit

    override fun bindBoolean(index: Int, boolean: Boolean?) = Unit
}

private class NoopSqlCursor : SqlCursor {
    override fun next(): QueryResult<Boolean> = QueryResult.Value(false)

    override fun getString(index: Int): String? = null

    override fun getLong(index: Int): Long? = null

    override fun getBytes(index: Int): ByteArray? = null

    override fun getDouble(index: Int): Double? = null

    override fun getBoolean(index: Int): Boolean? = null
}

private class NoopTransaction : Transacter.Transaction() {
    override val enclosingTransaction: Transacter.Transaction? = null

    override fun endTransaction(successful: Boolean): QueryResult<Unit> = QueryResult.Unit
}
