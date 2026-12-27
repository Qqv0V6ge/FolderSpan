package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.PluginStandaloneWindowContent
import com.folderspan.PluginWindowTarget
import com.folderspan.di.appModule
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.*
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.file.*
import com.folderspan.ui.state.main.*
import com.folderspan.test.createInMemorySettings
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.Settings
import io.github.skeptick.libres.LibresSettings
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.koin.compose.KoinContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginWindowRequestUiTest {
    @Test
    fun signedButtonsOpenHostDialogsAndReceiveOnlyTheReviewedDecision() = runDesktopComposeUiTest(width = 960, height = 680) {
        val previousLanguage = LibresSettings.languageCode
        val previousConsent = SettingsUtils.welcomeAgreementAccepted.value
        val settings = createInMemorySettings(SettingsUtils.KEY_APPEARANCE_LANGUAGE to AppLanguageMode.English.name)
        SettingsUtils.init(settings)
        SettingsUtils.setWelcomeAgreementAccepted(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = PluginTestBlobStore()
        val repository = PluginRepository(store, { true }, {})
        val directory = Files.createTempDirectory("plugin-transfer-ui")
        val source = Files.writeString(directory.resolve("letter.txt"), "message")
        val target = Files.createDirectory(directory.resolve("target"))
        val taskState = TaskState(runtimeStore = object : TaskRuntimePersistenceStore by TempTaskRuntimePersistenceStore() {
            override fun loadTaskSnapshots() = emptyList<Task>()
            override fun loadTaskSnapshot(taskKey: Long): Task? = null
            override fun saveTaskSnapshot(task: Task) = Unit
            override fun deleteTaskSnapshot(taskKey: Long) = Unit
            override fun clearTaskRuntime(taskKey: Long) = Unit
            override fun hasPendingEntries(taskKey: Long) = false
        })
        val resolver = FileEndpointResolver(mapOf(FileProtocol.Local to { LocalFileEndpointGateway() }))
        val transfers = PluginTransferTasks(FileGatewayTaskSubmitter(taskState, FileGatewayTransferCoordinator(resolver), scope), taskState)
        val files = PluginFileApi(resolver, transfers, transfers::transfer)
        val picker = PluginFilePickerController()
        val host = PluginHostApi(repository, store, scope, files, log = { _, _ -> }, filePicker = picker)
        val runtime = PluginRuntimeManager(repository, scope, host::call, host::stop)
        val application = koinApplication {
            modules(appModule() + module {
                single<Settings> { settings }
                single<PluginBlobStore> { store }
                single { repository }
                single { runtime }
                single { picker }
                single { files }
                single { PluginEndpointApi() }
                single(named("pluginScope")) { scope }
                single { PluginProcessRuntimeCoordinator(scope, SettingsUtils.welcomeAgreementAccepted) { _, ready ->
                    ready()
                    awaitCancellation()
                } }
            })
        }
        val id = "org.example.bindings"
        val development = application.koin.get<PluginDevelopmentManager>()
        var visible by mutableStateOf(true)
        fun displayed(label: String) {
            waitUntil(timeoutMillis = 15000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText(label).assertIsDisplayed()
        }
        try {
            runBlocking {
                assertTrue(repository.install(Files.readAllBytes(Path.of(System.getProperty("folderspan.appEntriesFixture")))))
                repository.setDirectoryGrants(id, listOf(PluginDirectoryRule("local", directory.toString())))
                runtime.initialize()
            }
            setContent {
                KoinContext(application.koin) {
                    if (visible) PluginStandaloneWindowContent(PluginWindowTarget(id, "preview"), "actions",
                        onCloseContainer = { visible = false }, onOpenMainRecovery = { error("Unexpected recovery") })
                }
            }
            displayed("Ask")
            onNodeWithText("Ask").performClick()
            displayed("Review this action")
            displayed(id)
            onNodeWithText("Confirm").performClick()
            displayed("Ask=true")
            onNodeWithText("Edit").performClick()
            displayed("Edit name")
            onNode(hasSetTextAction()).performTextReplacement("Finished")
            onNodeWithText("Confirm").performClick()
            displayed("Edit=Finished")
            onNodeWithText("Pick").performClick()
            displayed("Pick a color")
            onNodeWithText("Confirm").assertIsNotEnabled()
            val blue = onNodeWithText("Blue")
            val idle = blue.captureToImage().toPixelMap()
            blue.performMouseInput { moveTo(center); press() }
            mainClock.advanceTimeBy(400)
            val pressed = blue.captureToImage().toPixelMap()
            for (x in listOf(0, idle.width - 1)) for (y in listOf(0, idle.height - 1)) {
                assertTrue(idle[x, y] == pressed[x, y], "选项按压效果超出圆角")
            }
            assertTrue(idle[idle.width / 2, 4] != pressed[idle.width / 2, 4])
            blue.performMouseInput { release() }
            blue.assertIsSelected()
            onNodeWithText("Confirm").performClick()
            displayed("Pick=1")
            onNodeWithText("Copy").performClick()
            displayed("Preview only")
            onNodeWithText("Cancel").performClick()
            displayed("Copy=cancelled")
            onNodeWithText("Send").performClick()
            displayed("Send=unsupported")
            onNodeWithText("Count").performClick()
            displayed("Count steps")
            displayed("Closing the page will pause this task after the current step. You can resume it later.")
            onNodeWithText("Confirm").performClick()
            displayed("Count=3")
            runBlocking {
                host.refreshTaskCenter()
                val entry = host.taskCenter.value.single()
                assertTrue(entry.operation == "compute" && entry.completed == 3 && entry.state == "succeeded")
                val message = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000) { runtime.toasts.first { it.pluginId == id }.message }
                }
                host.invokeTaskAction(entry, "taskInfo", runtime)
                assertTrue(message.await() == "compute-3")
            }
            displayed("Transfer")
            onNodeWithText("Transfer").performClick()
            displayed("Moving deletes each original after copying it.")
            displayed("Skip items with matching names.")
            displayed("This batch will continue in the task center after you close the plugin page. You can cancel it there.")
            displayed(source.toString())
            displayed(target.toString())
            onNodeWithText("Cancel").performClick()
            displayed("Transfer=cancelled")
            assertTrue(taskState.tasks.isEmpty() && Files.exists(source))
            onNodeWithText("Transfer").performClick()
            displayed("Moving deletes each original after copying it.")
            onNodeWithText("Confirm").performClick()
            displayed("Transfer=succeeded")
            assertTrue(!Files.exists(source) && Files.readString(target.resolve("letter.txt")) == "message")
            if (System.getProperty("os.name").startsWith("Linux", ignoreCase = true)) {
                val created = directory.resolve("created.txt")
                onNodeWithText("Prepare batch").performClick()
                displayed("Prepare batch=true")
                onNodeWithText("Apply batch").performClick()
                displayed("Review batch")
                displayed(created.toString())
                assertTrue(!Files.exists(created))
                onNodeWithText("Cancel").performClick()
                displayed("Apply batch=cancelled")
                assertTrue(!Files.exists(created))
                onNodeWithText("Prepare batch").performClick()
                displayed("Prepare batch=true")
                onNodeWithText("Apply batch").performClick()
                displayed(created.toString())
                onNodeWithText("Confirm").performClick()
                displayed("Apply batch=succeeded")
                assertTrue(Files.size(created) == 0L)
            }
            onNodeWithText("Copy").performClick()
            displayed("Preview only")
            runOnIdle { visible = false }
            waitUntil(timeoutMillis = 5000) { picker.windowRequests.requests.value.isEmpty() }
            onNodeWithText("Preview only").assertDoesNotExist()
        } finally {
            runBlocking {
                development.close()
                runtime.close()
                host.close()
                taskState.stop()
            }
            directory.toFile().deleteRecursively()
            scope.cancel()
            application.close()
            SettingsUtils.setWelcomeAgreementAccepted(previousConsent)
            LibresSettings.languageCode = previousLanguage
        }
    }
}
