package com.folderspan.ui.screen.plugin

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.folderspan.di.appModule
import com.folderspan.localization.AppLanguageMode
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointResolver
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.components.pagestate.PageStateTestTags
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.MutableAppNavigator
import com.folderspan.utils.SettingsUtils.KEY_APPEARANCE_LANGUAGE
import com.russhwolf.settings.Settings
import io.github.skeptick.libres.LibresSettings
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.koin.compose.KoinContext
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PluginPageStartupTest {
    @Test
    fun coldPageStaysLoadingUntilItsFirstFrameAndReceivesTheMeasuredContext() = runDesktopComposeUiTest(width = 640, height = 480) {
        val previousLanguage = LibresSettings.languageCode
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val startup = CompletableDeferred<Unit>()
        val contextReceived = CompletableDeferred<JsonObject>()
        val firstFrame = CompletableDeferred<Unit>()
        val store = PluginTestBlobStore()
        val repository = PluginRepository(store, { true }, {})
        val id = "org.example.startup"
        val runtime = PluginRuntimeManager(repository, scope, { _, _, _ -> JsonNull }, {}, engineFactory = {
            object : PluginEngine {
                var generation = 0L
                var opened = false
                override suspend fun start(pack: PluginPackage): PluginSliceResult {
                    startup.await()
                    return PluginSliceResult(emptyList())
                }
                override suspend fun runSlice(inbound: List<JsonObject>, budgetMillis: Int): PluginSliceResult {
                    val output = mutableListOf<JsonObject>()
                    for (event in inbound) when (event["type"]?.jsonPrimitive?.content) {
                        "runtimeConfigure" -> generation = event.getValue("generation").jsonPrimitive.long
                        "pageOpen" -> opened = true
                        "pageContext" -> {
                            check(opened)
                            val context = event.getValue("context").jsonObject
                            if (context.getValue("width").jsonPrimitive.float > 0 && !contextReceived.isCompleted) {
                                contextReceived.complete(context)
                                firstFrame.await()
                                output += buildJsonObject {
                                    put("type", "render"); put("pageId", "main"); put("generation", generation); put("renderSequence", 1)
                                    putJsonObject("tree") { put("type", "Text"); put("text", "First frame") }
                                }
                            }
                        }
                    }
                    return PluginSliceResult(output)
                }
                override suspend fun close() = Unit
            }
        })
        val application = koinApplication {
            modules(appModule() + module {
                single<Settings> { createInMemorySettings(KEY_APPEARANCE_LANGUAGE to AppLanguageMode.English.name) }
                single<PluginBlobStore> { store }
                single { repository }
                single { runtime }
                single { PluginFileApi(FileEndpointResolver()) { _, _, _, _, _ -> JsonNull } }
                single { PluginEndpointApi() }
                single(named("pluginScope")) { scope }
            })
        }
        val development = application.koin.get<PluginDevelopmentManager>()
        try {
            val manifest = PluginManifest(1, id, "Startup", "1.0.0", 1, "main.js",
                contributes = PluginContributions(toolboxPages = listOf(PluginPage("main", "Main"))), licensing = PluginLicensing("standalone"), buildSdkVersion = "0.1.0")
            val archive = ByteArrayOutputStream()
            ZipOutputStream(archive).use { zip ->
                signedUiTestFiles(mapOf("manifest.json" to Json.encodeToString(manifest).encodeToByteArray(),
                    "main.js" to "export {};".encodeToByteArray())).forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
                }
            }
            runBlocking { assertTrue(repository.install(archive.toByteArray())) }
            val navigator = MutableAppNavigator(AppRoute.Home)
            setContent {
                KoinContext(application.koin) {
                    CompositionLocalProvider(LocalAppNavigator provides navigator) {
                        MaterialTheme { PluginPageScreen(id, "main").Content() }
                    }
                }
            }
            waitUntil(timeoutMillis = 5000) { runtime.states.value[id]?.phase == "starting" }
            onNodeWithTag(PageStateTestTags.Loading).assertIsDisplayed()
            startup.complete(Unit)
            waitUntil(timeoutMillis = 5000) { contextReceived.isCompleted }
            assertEquals("running", runtime.states.value[id]?.phase)
            assertTrue(runBlocking { contextReceived.await() }.getValue("height").jsonPrimitive.float > 0)
            onNodeWithTag(PageStateTestTags.Loading).assertIsDisplayed()
            onNodeWithText(AppStrings.plugin_no_content).assertDoesNotExist()
            firstFrame.complete(Unit)
            waitUntil(timeoutMillis = 5000) { runtime.trees.value[id]?.get("main") != null }
            waitUntil(timeoutMillis = 5000) { onAllNodesWithText("First frame").fetchSemanticsNodes().size == 1 }
            onNodeWithText("First frame").assertIsDisplayed()
            onNodeWithTag(PageStateTestTags.Loading).assertDoesNotExist()
            onNodeWithText(AppStrings.plugin_no_content).assertDoesNotExist()
        } finally {
            startup.complete(Unit); firstFrame.complete(Unit)
            runBlocking { development.close(); runtime.close() }
            scope.cancel()
            application.close()
            LibresSettings.languageCode = previousLanguage
        }
    }
}
