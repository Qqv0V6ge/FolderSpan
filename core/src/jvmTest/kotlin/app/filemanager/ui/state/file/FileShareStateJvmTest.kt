package app.filemanager.ui.state.file

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.device.DeviceType
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.ui.state.main.NotificationState
import kotlinx.coroutines.runBlocking
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileShareStateJvmTest {
    @Test
    fun approvingUploadRequestPreservesBrowseAuthorization() = runBlocking {
        withTestKoin { notificationState ->
            val state = FileShareState()
            val device = device()
            state.authorizeLinkShareDevice(
                device = device,
                allowHidden = false,
                allowUpload = false,
                files = listOf(file())
            )

            assertEquals(LinkShareUploadPermissionRequestResult.Accepted, state.requestLinkShareUploadPermission(device))
            assertTrue(state.pendingLinkShareUploadDevices.any { item -> item.id == device.id })
            val notification = notificationState.notifications.single { item ->
                item.metadata[RequestNotificationFactory.META_REQUEST_ID] ==
                    RequestNotificationFactory.requestId(RequestNotificationKind.LinkShareUpload, device.id)
            }
            assertEquals(
                RequestNotificationKind.LinkShareUpload.name,
                notification.metadata[RequestNotificationFactory.META_REQUEST_KIND]
            )

            assertTrue(state.approveLinkShareUploadDevice(device.id))

            val access = assertNotNull(state.getAuthorizedLinkShareDevice(device.id))
            assertTrue(access.allowUpload)
            assertTrue(state.pendingLinkShareUploadDevices.none { item -> item.id == device.id })
            assertTrue(state.rejectedLinkShareUploadDevices.none { item -> item.id == device.id })
        }
    }

    @Test
    fun rejectingUploadRequestDoesNotRemoveBrowseAuthorization() = runBlocking {
        withTestKoin {
            val state = FileShareState()
            val device = device()
            state.authorizeLinkShareDevice(
                device = device,
                allowHidden = false,
                allowUpload = false,
                files = listOf(file())
            )

            assertEquals(LinkShareUploadPermissionRequestResult.Accepted, state.requestLinkShareUploadPermission(device))
            assertTrue(state.rejectLinkShareUploadDevice(device.id))

            val access = assertNotNull(state.getAuthorizedLinkShareDevice(device.id))
            assertFalse(access.allowUpload)
            assertTrue(state.pendingLinkShareUploadDevices.none { item -> item.id == device.id })
            assertTrue(state.rejectedLinkShareUploadDevices.any { item -> item.id == device.id })

            state.removeRejectedLinkShareUploadDevice(device.id)

            assertNotNull(state.getAuthorizedLinkShareDevice(device.id))
            assertTrue(state.rejectedLinkShareUploadDevices.none { item -> item.id == device.id })
        }
    }

    private suspend fun withTestKoin(block: suspend (NotificationState) -> Unit) {
        stopKoin()
        val notificationState = NotificationState()
        startKoin {
            modules(
                module {
                    single { notificationState }
                }
            )
        }
        try {
            block(notificationState)
        } finally {
            stopKoin()
        }
    }

    private fun device(): Device {
        return Device("client-state-test", "Browser", "/", mutableMapOf(), DeviceType.JS, "")
    }

    private fun file(): FileSimpleInfo {
        return FileSimpleInfo(
            name = "shared.txt",
            isDirectory = false,
            isHidden = false,
            path = "/shared.txt",
            mineType = "text/plain",
            size = 1L,
            createdDate = 0L,
            updatedDate = 0L,
        )
    }
}
