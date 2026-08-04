package com.folderspan.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpDatabaseMigrationTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)

    @AfterTest
    fun closeDriver() {
        driver.close()
    }

    @Test
    fun versionOneBookmarksArePreservedAndScopedToLocal() {
        createVersionOneSchema()
        driver.execute(
            null,
            "INSERT INTO FileBookmark (id, name, type, path, icon, sort) " +
                "VALUES (42, 'Documents', 'System', '/Documents', NULL, 7)",
            0,
        )

        FolderSpanDatabase.Schema.migrate(driver, 1, FolderSpanDatabase.Schema.version)

        val row = querySingle(
            "SELECT id, sort, protocol, sourceId, createdAt, updatedAt FROM FileBookmark WHERE id = 42",
        ) { cursor ->
            listOf(
                cursor.getLong(0),
                cursor.getLong(1),
                cursor.getString(2),
                cursor.getString(3),
                cursor.getLong(4),
                cursor.getLong(5),
            )
        }
        assertEquals(listOf(42L, 7L, "Local", "", 0L, 0L), row)
        assertNotNull(querySingle("SELECT name FROM sqlite_master WHERE type='table' AND name='McpToken'") {
            cursor -> cursor.getString(0)
        })
    }

    @Test
    fun migrationIsSafeToResumeAtCurrentVersionAndKeepsLegacyProjectionReadable() {
        createVersionOneSchema()
        driver.execute(
            null,
            "INSERT INTO FileBookmark (id, name, type, path, icon, sort) " +
                "VALUES (3, 'Root', 'System', '/', 'home', 1)",
            0,
        )
        val current = FolderSpanDatabase.Schema.version

        FolderSpanDatabase.Schema.migrate(driver, 1, current)
        FolderSpanDatabase.Schema.migrate(driver, current, current)

        val legacyProjection = querySingle(
            "SELECT id, name, type, path, icon, sort FROM FileBookmark WHERE id = 3",
        ) { cursor ->
            listOf(
                cursor.getLong(0),
                cursor.getString(1),
                cursor.getString(2),
                cursor.getString(3),
                cursor.getString(4),
                cursor.getLong(5),
            )
        }
        assertEquals(listOf(3L, "Root", "System", "/", "home", 1L), legacyProjection)
        assertTrue(current >= 2L)
    }

    private fun createVersionOneSchema() {
        driver.execute(
            null,
            """
                CREATE TABLE FileBookmark (
                    id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT UNIQUE,
                    name TEXT NOT NULL,
                    type TEXT NOT NULL,
                    path TEXT NOT NULL,
                    icon TEXT,
                    sort INTEGER NOT NULL
                )
            """.trimIndent(),
            0,
        )
    }

    private fun <T> querySingle(sql: String, mapper: (app.cash.sqldelight.db.SqlCursor) -> T): T? {
        return driver.executeQuery(
            null,
            sql,
            { cursor ->
                if (cursor.next().value) {
                    app.cash.sqldelight.db.QueryResult.Value(mapper(cursor))
                } else {
                    app.cash.sqldelight.db.QueryResult.Value(null)
                }
            },
            0,
        ).value
    }
}
