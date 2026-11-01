package com.folderspan.ui.screen.network

import com.folderspan.ui.screen.network.form.*

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import com.folderspan.ui.components.grid.GridList
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.service.network.StorageAuthorizationStart
import com.folderspan.service.network.StorageAccount
import com.folderspan.service.network.StorageAccountKind
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NetworkStorageFormTest {
    @Test
    fun authorizationActionsStayUsableOnCompactAndShortWindows() {
        for ((width,height) in listOf(360 to 720,600 to 800,900 to 700,1300 to 800,1600 to 900,900 to 360)) runComposeUiTest {
            var opens = 0
            var cancels = 0
            setContent {
                MaterialTheme {
                    Box(Modifier.size(width.dp,height.dp)) {
                        GridList {
                            NetworkStorageForm("GoogleDrive",StorageFormValues(name = "Drive"),{},"",{},"",{},emptyList(),emptyList(),
                            StorageAuthorizationStart("handle","https://broker.example.test/authorize","123456",Long.MAX_VALUE),false,null,
                            onOpen = { opens++ },onCancel = { cancels++ })
                        }
                    }
                }
            }
            onNodeWithText(AppStrings.storage_authorize).performScrollTo().assertIsNotEnabled()
            onNodeWithText(AppStrings.storage_open_authorization).performScrollTo().performClick()
            onNodeWithText(AppStrings.ui_cancel).performScrollTo().performClick()
            assertEquals(1,opens);assertEquals(1,cancels)
        }
    }

    @Test
    fun httpDirectoryShowsReadOnlyStateAndNoCloudAuthorizationAction() = runComposeUiTest {
        setContent {
            MaterialTheme {
                Box(Modifier.size(600.dp,800.dp)) {
                    GridList {
                        NetworkStorageForm("HttpDirectory",StorageFormValues(name = "Mirror",server = "https://mirror.example.test"),{},"",{},"",{},
                        emptyList(),emptyList(),null,false,null)
                    }
                }
            }
        }
        onNodeWithText(AppStrings.storage_http_read_only).assertExists()
        onNodeWithText(AppStrings.storage_authorize).assertDoesNotExist()
    }
    @Test
    fun sharingAuthorizationIsSeparateFromDefaultLoginAndRequiresAnExistingAccount() {
        for ((protocol, account) in listOf(
            "GoogleDrive" to StorageAccount("existingaccount0001", StorageAccountKind.GoogleDrive, "Drive"),
            "Dropbox" to StorageAccount("existingaccount0001", StorageAccountKind.Dropbox, "Dropbox"))) {
            runComposeUiTest {
                var ordinary = 0
                var sharing = 0
                setContent {
                    MaterialTheme {
                        Box(Modifier.size(360.dp, 720.dp)) {
                            GridList {
                                NetworkStorageForm(protocol, StorageFormValues(name = protocol, account = account.id), {},
                                    "", {}, "", {}, listOf(account), emptyList(), null, false, null,
                                    onAuthorize = { ordinary++ }, onAuthorizeSharing = { sharing++ })
                            }
                        }
                    }
                }
                onNodeWithText(AppStrings.storage_sharing_authorization_hint).performScrollTo().assertExists()
                onNodeWithText(AppStrings.storage_authorize_sharing).performScrollTo().performClick()
                assertEquals(1, sharing); assertEquals(0, ordinary)
                onNodeWithText(AppStrings.storage_reauthorize).performScrollTo().performClick()
                assertEquals(1, ordinary)
            }
        }
    }

}
