package com.folderspan.ui.screen.file

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toAwtImage
import javax.imageio.ImageIO
import java.io.File
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import com.folderspan.data.file.FileProtocol
import com.folderspan.db.*
import com.folderspan.service.*
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.navigation.*
import com.folderspan.ui.state.file.*
import com.folderspan.ui.state.main.*
import com.folderspan.utils.PlatformDirectoryItem
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import kotlin.test.*
import strings.AppStrings

@OptIn(ExperimentalTestApi::class)
class CopyDestinationNavigationTest : ChineseLocalizationTest() {
    @Test fun directoryDialogKeepsTheRouteAndAddsFoldersBeforeReturningToSource() {
        fixture { fileState, tasks, root ->
            val request = fileState.createCopyDestinationRequest(listOf(runBlocking { FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("input.txt").toString()).getOrThrow() }))
            val endpoint = request.discovery.loads.value.single { it.endpoint.endpoint.protocol == FileProtocol.Local }.endpoint
            val destination = runBlocking { request.resolveDirectory(endpoint, FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("one").toString()).getOrThrow()) }
            request.state.select(destination)
            val originalControls = request.state.controls.value
            val stack = mutableStateListOf<AppRoute>(object : AppScreenRoute { @Composable override fun Content() { Text("Source page") } }.toAppRoute())
            val navigator = BackStackAppNavigator(stack)
            navigator.push(CopyDestinationScreen(request))
            runSkikoComposeUiTest(size = Size(1000f, 800f)) {
                setContent { MaterialTheme { CompositionLocalProvider(LocalAppNavigator provides navigator) {
                    (stack.last() as? AppRoute.Payload)?.let(AppRoutePayloadStore::resolve)?.Content()
                } } }
                onNodeWithTag("copy-add-directory:local").performClick()
                onNodeWithText(AppStrings.ui_select_path).assertIsDisplayed()
                runOnIdle { assertEquals(2, stack.size) }
                onNodeWithText(AppStrings.ui_cancel).performClick()
                runOnIdle {
                    assertEquals(originalControls, request.state.controls.value)
                    assertEquals(1, request.state.selected.value.size)
                    assertTrue(tasks.tasks.isEmpty())
                }
                onNodeWithTag("copy-add-directory:local").performClick()
                // 路径面包屑会缩略较长的临时目录名。
                val parentBreadcrumb = hasText(root.fileName.toString().take(10), substring = true) and
                    hasAnyAncestor(hasTestTag("full-size-file-selector-dialog-content"))
                waitUntilAtLeastOneExists(parentBreadcrumb, timeoutMillis = 10_000)
                onNode(parentBreadcrumb).performScrollTo().performClick()
                val extraEntry = "file-selector-entry:${root.resolve("two")}"
                waitUntilAtLeastOneExists(hasTestTag(extraEntry), timeoutMillis = 10_000)
                onNodeWithText("input.txt").assertDoesNotExist()
                onNode(hasContentDescription(AppStrings.ui_select_file) and hasAnyAncestor(hasTestTag(extraEntry))).performClick()
                val image = File("build/reports/copy-destination/add-folder.png")
                image.parentFile.mkdirs()
                ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", image)
                onNodeWithText(AppStrings.ui_ok).performClick()
                waitUntil(timeoutMillis = 10_000) { request.state.selected.value.size == 2 }
                runOnIdle { assertEquals(2, stack.size); assertTrue(tasks.tasks.isEmpty()) }
                onNodeWithTag("copy-target:local:${root.resolve("two")}").performClick()
                onNode(hasText(destination.name) and isToggleable()).performScrollTo().performClick()
                runOnIdle { assertTrue(request.state.selected.value.isEmpty()) }
                onNode(hasText(destination.name) and isToggleable()).assertIsDisplayed().performClick()
                onNodeWithTag("copy-submit").performClick()
                waitUntil(timeoutMillis = 20_000) { stack.size == 1 && Files.exists(root.resolve("one/input.txt")) }
                onNodeWithText("Source page").assertIsDisplayed()
                assertEquals("source content", Files.readString(root.resolve("one/input.txt")))
            }
            AppRoutePayloadStore.release(navigator.routes)
        }
    }

    @Test fun returningWithoutSubmittingClosesOnlyTheCurrentDraft() {
        fixture { fileState, tasks, root ->
            val sources = listOf(runBlocking { FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("input.txt").toString()).getOrThrow() })
            val request = fileState.createCopyDestinationRequest(sources)
            val other = fileState.createCopyDestinationRequest(sources)
            val stack = mutableStateListOf<AppRoute>(object : AppScreenRoute { @Composable override fun Content() { Text("Source page") } }.toAppRoute())
            val navigator = BackStackAppNavigator(stack)
            navigator.push(CopyDestinationScreen(request))
            runSkikoComposeUiTest(size = Size(1000f, 800f)) {
                setContent { MaterialTheme { CompositionLocalProvider(LocalAppNavigator provides navigator) {
                    (stack.last() as? AppRoute.Payload)?.let(AppRoutePayloadStore::resolve)?.Content()
                } } }
                onNodeWithContentDescription(AppStrings.copy_destination_back).performClick()
                onNodeWithText("Source page").assertIsDisplayed()
                runOnIdle { assertTrue(tasks.tasks.isEmpty()) }
            }
            assertFailsWith<IllegalStateException> { runBlocking { request.submit() } }
            assertTrue(other.state.selected.value.isEmpty())
            other.close()
            AppRoutePayloadStore.release(navigator.routes)
        }
    }

    @Test fun moreLocationsUsesRealGrantsAndCancellationDenialAndAliasesKeepSelectionsSafe() {
        fixture { state, tasks, root ->
            val request = state.createCopyDestinationRequest(listOf(runBlocking { FileUtils.getFile(FileAccessPermission.Allowed, root.resolve("input.txt").toString()).getOrThrow() }))
            val alias = Files.createSymbolicLink(root.resolve("alias"), root.resolve("one"))
            val stack = mutableStateListOf<AppRoute>(object : AppScreenRoute { @Composable override fun Content() { Text("Source page") } }.toAppRoute())
            val navigator = BackStackAppNavigator(stack)
            navigator.push(CopyDestinationScreen(request))
            var showMore by mutableStateOf(true)
            val directories = {
                listOf(PlatformDirectoryItem("Cancel", "Cancel grant", "grant:cancel") { Result.success(null) },
                    PlatformDirectoryItem("Deny", "Deny grant", "grant:deny") { Result.failure(IllegalStateException("Permission denied")) },
                    PlatformDirectoryItem("Missing", "Missing directory", "grant:missing") { Result.success(root.resolve("missing").toString()) },
                    PlatformDirectoryItem("Grant", "Authorize directory", "grant:real") { Result.success(root.resolve("one").toString()) },
                    PlatformDirectoryItem("Alias", "Authorize alias", "grant:alias") { Result.success(alias.toString()) })
            }
            runSkikoComposeUiTest(size = Size(1000f, 900f)) {
                setContent { MaterialTheme { CompositionLocalProvider(LocalAppNavigator provides navigator) {
                    (stack.last() as AppRoute.Payload).let(AppRoutePayloadStore::resolve)?.Content()
                    if (showMore) CopyLocalLocationsDialog(request, { request.state.select(it) }, onDismiss = { showMore = false }, directoryProvider = directories)
                } } }
                onAllNodesWithText(AppStrings.copy_destination_directory)[0].performClick()
                runOnIdle { assertTrue(request.state.selected.value.isEmpty()); assertEquals(2, stack.size) }
                onAllNodesWithText(AppStrings.copy_destination_directory)[1].performClick()
                onNodeWithText("Permission denied").assertIsDisplayed()
                onAllNodesWithText(AppStrings.copy_destination_directory)[2].performClick()
                runOnIdle { assertTrue(request.state.selected.value.isEmpty()) }
                onAllNodesWithText(AppStrings.copy_destination_directory)[3].performClick()
                waitUntil(timeoutMillis = 10_000) { !showMore && stack.size == 2 }
                runOnIdle { assertEquals(root.resolve("one").toString(), request.state.selected.value.single().directory.file.path); showMore = true }
                onAllNodesWithText(AppStrings.copy_destination_directory)[4].performClick()
                waitUntil(timeoutMillis = 10_000) { !showMore && stack.size == 2 }
                runOnIdle { assertEquals(1, request.state.selected.value.size); assertTrue(tasks.tasks.isEmpty()) }
            }
            AppRoutePayloadStore.release(navigator.routes)
        }
    }

    private fun fixture(block: (FileState, TaskState, java.nio.file.Path) -> Unit) {
        val root = Files.createTempDirectory("copy-navigation")
        Files.writeString(root.resolve("input.txt"), "source content")
        Files.createDirectory(root.resolve("one"))
        Files.createDirectory(root.resolve("two"))
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        FolderSpanDatabase.Schema.create(driver)
        DatabaseReady.markReady()
        val database = FolderSpanDatabase(driver,
            DeviceAdapter = Device.Adapter(typeAdapter = driverAdapter),
            DeviceConnectAdapter = DeviceConnect.Adapter(connectionTypeAdapter = driverConnectTypeAdapter, categoryAdapter = driverCategoryAdapter),
            FileBookmarkAdapter = FileBookmark.Adapter(typeAdapter = fileBookmarkAdapter, protocolAdapter = fileProtocolAdapter),
            FileFavoriteAdapter = FileFavorite.Adapter(protocolAdapter = fileProtocolAdapter),
            FileRecentAdapter = FileRecent.Adapter(protocolAdapter = fileProtocolAdapter),
            FileFilterAdapter = FileFilter.Adapter(typeAdapter = fileFilterType, extensionsAdapter = listOfStringsAdapter),
            FilePathPreferenceAdapter = FilePathPreference.Adapter(protocolAdapter = fileProtocolAdapter, sortAdapter = fileFilterSortAdapter, ignoreFilesAdapter = listOfStringsAdapter),
            DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(connectionTypeAdapter = driverConnectTypeAdapter))
        val tasks = TaskState(runtimeStore = object : TaskRuntimePersistenceStore by TempTaskRuntimePersistenceStore() {
            override fun loadTaskSnapshots(): List<Task> = emptyList()
        }, cleanupStore = TempTaskCleanupStore(root.resolve("cleanup").toString()))
        stopKoin()
        val application = startKoin { modules(module {
            single { database }; single { tasks }; single { NetworkState(database) }; single { DeviceState() }; single { MainState() }; single { FileRecentState() }; single { NotificationState() }
            single { FileState().also { it.mainScope.cancel() } }
        }) }
        try { block(application.koin.get(), tasks, root) }
        finally { runBlocking { tasks.stop() }; stopKoin(); driver.close(); root.toFile().deleteRecursively() }
    }
}
