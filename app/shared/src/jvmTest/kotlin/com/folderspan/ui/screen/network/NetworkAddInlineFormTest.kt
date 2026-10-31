package com.folderspan.ui.screen.network

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.BackStackAppNavigator
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.toAppRoute
import com.folderspan.ui.state.main.NetworkState
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import strings.AppStrings
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

@OptIn(ExperimentalTestApi::class)
class NetworkAddInlineFormTest {
    @Test
    fun newProtocolsStayInTheAddPageAndUseItsSaveAction() {
        val database = Proxy.newProxyInstance(
            FolderSpanDatabase::class.java.classLoader,
            arrayOf(FolderSpanDatabase::class.java),
        ) { _, _, _ -> error("A session connection must not access the database") } as FolderSpanDatabase
        val networks = NetworkState(database)
        val screen = NetworkAddEntryScreen()
        val route = screen.toAppRoute()
        val navigator = BackStackAppNavigator(mutableListOf(AppRoute.Home, route))
        startKoin { modules(module { single { networks } }) }
        try {
            runComposeUiTest {
                setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalAppNavigator provides navigator) {
                            screen.Content()
                        }
                    }
                }
                fun select(label: String) {
                    onNodeWithText(AppStrings.ui_agreement).performScrollTo().performClick()
                    onNodeWithText(label).performScrollTo().performClick()
                }
                select("NFS")
                onNodeWithText(AppStrings.storage_nfs_export).assertExists()
                onNodeWithText(AppStrings.ui_add_network).assertExists()
                runOnIdle {
                    assertSame(route, navigator.currentRoute)
                    assertEquals(2, navigator.routes.size)
                }

                select("FTP")
                onNodeWithText(AppStrings.ui_passive_mode).assertExists()
                select(AppStrings.storage_http_directory)
                onNodeWithText(AppStrings.storage_http_read_only).assertExists()
                onNodeWithText(AppStrings.ui_add_network).assertExists()
                runOnIdle { assertSame(route, navigator.currentRoute) }

                select("NFS")
                onNodeWithText(AppStrings.ui_link_address).performTextReplacement("nfs.example.test:2049")
                onNode(isToggleable()).performScrollTo().performClick()
                onNodeWithContentDescription(AppStrings.ui_save).performClick()
                waitUntil(timeoutMillis = 5000) { networks.entries.size == 1 }
                runOnIdle {
                    assertEquals("NFS", networks.entries.single().network.protocol)
                    assertEquals("/", networks.entries.single().network.extras.nfs.exportPath)
                    assertFalse(networks.entries.single().isPersisted)
                    assertEquals(listOf(AppRoute.Home), navigator.routes)
                }
            }
        } finally {
            stopKoin()
        }
    }
}
