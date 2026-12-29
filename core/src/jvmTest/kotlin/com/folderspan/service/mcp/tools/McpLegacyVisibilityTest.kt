package com.folderspan.service.mcp.tools

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.bookmark.ScopedBookmarkRepository
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpCatalogFacade
import com.folderspan.service.mcp.automation.McpOpaqueCursor
import com.folderspan.service.mcp.automation.McpTaskFacade
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.service.mcp.http.createMcpHttpTestDatabase
import com.folderspan.service.mcp.operations.McpApprovalQueue
import com.folderspan.service.mcp.operations.McpOperationStore
import com.folderspan.ui.state.file.MCP_DELEGATED_DOWNLOAD_KEY
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.TestTaskFailureResultStore
import com.folderspan.ui.state.main.TestTaskRuntimePersistenceStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpLegacyVisibilityTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database = createMcpHttpTestDatabase(driver)
    private val catalog = McpCatalogFacade(ScopedBookmarkRepository(database), database, FileEndpointResolver())
    private val tokens = McpTokenRepository(database, driver)
    private val scopes = setOf(McpTokenScope.RecentsRead, McpTokenScope.RecentsWrite, McpTokenScope.FavoritesRead,
        McpTokenScope.FavoritesWrite, McpTokenScope.BookmarksRead, McpTokenScope.BookmarksWrite)
    private val rules = listOf("recents.list", "recents.clear", "recents.delete", "favorites.list", "favorites.pin",
        "bookmarks.list", "bookmarks.delete").map {
        McpAccessRule(it, "nas", McpAccessDecision.Allow, "Network", "/public")
    }

    @AfterTest
    fun close() = driver.close()

    private fun recent(path: String, time: Long) {
        database.fileRecentQueries.upsert(path.substringAfterLast('/'), false, path, "text/plain", 10L, 1L,
            1L, FileProtocol.Network, "nas", time)
    }

    @Test
    fun scopedRecentClearHidesPrivateItemsAndFreezesTheApprovedSet() = runTest {
        recent("/private/first", 4)
        recent("/public/review/second", 3)
        recent("/public/third", 2)
        val caller = assertNotNull(tokens.authenticate(tokens.create("app", scopes, McpAccessPolicy(rules)).token))
        assertEquals(2, caller.visibleRecentClear(catalog).size)
        val hidden = catalog.recentLocators().values.first { it.path.startsWith("/private/") }
        assertFailsWith<McpAutomationException> { caller.requireAccess("recents.delete", hidden) }
        val pending = McpAccessRule("recents.clear", "nas", McpAccessDecision.Ask, "Network", "/public/review")
        val ask = assertNotNull(tokens.authenticate(tokens.create("ask", scopes, McpAccessPolicy(rules + pending)).token))
        assertEquals("approval_required", assertFailsWith<McpAutomationException> { ask.visibleRecentClear(catalog) }.code)
        val queue = McpApprovalQueue(McpOperationStore(database, driver), tokens, backgroundScope)
        val approval = queue.submitRecentClear(ask, "folderspan_recents_clear", buildJsonObject {}, catalog)
        assertFalse(queue.pending.value.single().summary.contains("/private"))
        assertEquals(3, catalog.recentLocators().size)
        recent("/public/later", 5)
        assertTrue(queue.respond(approval.operationId, true))
        assertEquals(setOf("/private/first", "/public/later"), catalog.recentLocators().values.map { it.path }.toSet())
        assertEquals(1, catalog.deleteRecents(caller.visibleRecentClear(catalog)))
        assertEquals(hidden, catalog.recentLocators().values.single())
    }

    @Test
    fun idLookupAndCursorCannotRevealHiddenBookmarksOrFavorites() = runTest {
        val caller = assertNotNull(tokens.authenticate(tokens.create("app", scopes, McpAccessPolicy(rules)).token))
        for (folder in listOf("private", "public")) {
            val path = "/$folder/file.txt"
            database.fileFavoriteQueries.insert(folder, false, false, path, "text/plain", 10, 1, 2, FileProtocol.Network, "nas")
            catalog.createBookmark(FileProtocol.Network, "nas", folder, "custom", path, null, null)
        }
        val args = buildJsonObject { put("limit", 1) }
        val favorites = caller.visiblePage("favorites.list", args, catalog::listFavorites) {
            caller.access("favorites.list", it.locator) == McpAccessDecision.Allow
        }
        assertEquals("public", favorites.items.single().name)
        assertNull(favorites.nextCursor)
        val all = catalog.listFavorites(null, 10)
        val hidden = all.items.single { it.name == "private" }
        assertFailsWith<McpAutomationException> {
            caller.requireAccess("favorites.pin", assertNotNull(catalog.favoriteLocator(hidden.id)))
        }
        val bookmarks = caller.visiblePage("bookmarks.list", args, { cursor, limit ->
            catalog.listBookmarks(FileProtocol.Network, "nas", cursor, limit)
        }) {
            caller.access("bookmarks.list", assertNotNull(catalog.bookmarkLocator(it.protocol, it.sourceId, it.id))) ==
                McpAccessDecision.Allow
        }
        assertEquals("public", bookmarks.items.single().name)
        assertNull(bookmarks.nextCursor)
        val id = catalog.listBookmarks(FileProtocol.Network, "nas", null, 10).items.single { it.name == "private" }.id
        assertFailsWith<McpAutomationException> {
            caller.requireAccess("bookmarks.delete", assertNotNull(catalog.bookmarkLocator(FileProtocol.Network, "nas", id)))
        }
        val unbound = buildJsonObject { put("cursor", assertNotNull(McpOpaqueCursor.next(0, 1, 2))) }
        assertFailsWith<McpAutomationException> { McpPageWindow(caller, "favorites.list", unbound) }
    }

    @Test
    fun legacyTaskControlsPreserveOrdinaryJobsAndCannotReachDelegatedTransfers() = runTest {
        val state = TaskState(TestTaskFailureResultStore(), TestTaskRuntimePersistenceStore())
        try {
            val facade = McpTaskFacade(state)
            val legacy = McpTokenPrincipal("legacy", "old", setOf(McpTokenScope.TasksRead, McpTokenScope.TasksControl))
            state.addOrUpdate(Task(TaskType.Copy, 1, StatusEnum.LOADING))
            state.addOrUpdate(Task(TaskType.Download, 2, StatusEnum.LOADING))
            state.addOrUpdate(Task(TaskType.Download, 3, StatusEnum.LOADING, values = mapOf(MCP_DELEGATED_DOWNLOAD_KEY to "true")))
            state.addOrUpdate(Task(TaskType.Copy, 4, StatusEnum.FAILURE, values = mapOf(
                "mcpCaller" to "specific", "mcpGeneration" to "4", "mcpTransferReport" to "private-details",
            )))
            assertEquals(listOf(2L, 1L), legacy.visibleTasks(facade, buildJsonObject {}).items.map { it.id })
            assertEquals(2L, legacy.checkedTaskId(state, 2L))
            for (id in listOf(3L, 4L)) {
                assertEquals("not_found", assertFailsWith<McpAutomationException> { legacy.checkedTaskId(state, id) }.code)
            }
            val scoped = legacy.copy(lookupId = "specific", generation = 4, policy = McpAccessPolicy(listOf(
                McpAccessRule("tasks.list", "own", McpAccessDecision.Allow),
            )))
            val authorized = scoped.visibleTasks(facade, buildJsonObject {}).items.single()
            assertEquals(4L, authorized.id)
            assertTrue(authorized.values.isEmpty())
            assertNull(authorized.failurePath)
            assertNull(authorized.failureMessage)
            assertTrue(authorized.availableActions.isEmpty())
        } finally {
            state.stop()
        }
    }
}
