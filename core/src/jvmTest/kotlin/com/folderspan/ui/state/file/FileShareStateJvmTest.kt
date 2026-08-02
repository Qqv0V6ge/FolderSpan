package com.folderspan.ui.state.file

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.device.DeviceType
import com.folderspan.notification.RequestNotificationFactory
import com.folderspan.notification.RequestNotificationKind
import com.folderspan.ui.state.main.NotificationState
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
                item.metadata[RequestNotificationFactory.META_REQUEST_KIND] ==
                    RequestNotificationKind.LinkShareUpload.name &&
                    item.metadata[RequestNotificationFactory.META_DEVICE_ID] == device.id
            }
            assertTrue(
                notification.metadata.getValue(RequestNotificationFactory.META_REQUEST_ID)
                    .startsWith("${RequestNotificationKind.LinkShareUpload.name}:${device.id}:")
            )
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

    @Test
    fun staleLinkShareRequestCannotApproveReplacementFromSameDevice() = runBlocking {
        withTestKoin { notificationState ->
            val state = FileShareState()
            val device = device()
            state.updateLinkShareDefaults(
                allowHidden = false,
                allowUpload = false,
                files = listOf(file()),
            )

            state.addPendingLinkShareDevice(device)
            val staleRequestId = notificationState.notifications.single()
                .metadata
                .getValue(RequestNotificationFactory.META_REQUEST_ID)
            state.removePendingLinkShareDevice(device.id)
            state.addPendingLinkShareDevice(device)
            val replacementRequestId = notificationState.notifications.single()
                .metadata
                .getValue(RequestNotificationFactory.META_REQUEST_ID)

            assertTrue(staleRequestId != replacementRequestId)
            assertFalse(state.approveLinkShareDevice(device.id, expectedRequestId = staleRequestId))
            assertTrue(state.pendingLinkShareDevices.any { item -> item.id == device.id })
            assertTrue(state.getAuthorizedLinkShareDevice(device.id) == null)

            assertTrue(state.approveLinkShareDevice(device.id, expectedRequestId = replacementRequestId))
            assertTrue(state.pendingLinkShareDevices.none { item -> item.id == device.id })
            assertNotNull(state.getAuthorizedLinkShareDevice(device.id))
        }
    }

    @Test
    fun staleLinkShareUploadRequestCannotApproveReplacementFromSameDevice() = runBlocking {
        withTestKoin { notificationState ->
            val state = FileShareState()
            val device = device()
            state.authorizeLinkShareDevice(
                device = device,
                allowHidden = false,
                allowUpload = false,
                files = listOf(file()),
            )

            assertEquals(LinkShareUploadPermissionRequestResult.Accepted, state.requestLinkShareUploadPermission(device))
            val staleRequestId = notificationState.notifications.single()
                .metadata
                .getValue(RequestNotificationFactory.META_REQUEST_ID)
            assertTrue(state.rejectLinkShareUploadDevice(device.id, expectedRequestId = staleRequestId))
            state.removeRejectedLinkShareUploadDevice(device.id)
            assertEquals(LinkShareUploadPermissionRequestResult.Accepted, state.requestLinkShareUploadPermission(device))
            val replacementRequestId = notificationState.notifications.single()
                .metadata
                .getValue(RequestNotificationFactory.META_REQUEST_ID)

            assertTrue(staleRequestId != replacementRequestId)
            assertFalse(state.approveLinkShareUploadDevice(device.id, expectedRequestId = staleRequestId))
            assertTrue(state.pendingLinkShareUploadDevices.any { item -> item.id == device.id })
            assertFalse(assertNotNull(state.getAuthorizedLinkShareDevice(device.id)).allowUpload)

            assertTrue(state.approveLinkShareUploadDevice(device.id, expectedRequestId = replacementRequestId))
            assertTrue(assertNotNull(state.getAuthorizedLinkShareDevice(device.id)).allowUpload)
        }
    }

    @Test
    fun syncingAuthorizedLinkShareFilesUpdatesCurrentSessionsAndPreservesPermissions() = runBlocking {
        withTestKoin {
            val state = FileShareState()
            val device = device()
            val originalFile = file(name = "original.txt")
            val updatedFile = file(name = "updated.txt")
            val fingerprint = ShareTokenFingerprint(
                clientIp = "127.0.0.1",
                userAgent = "FolderSpan Test"
            )
            state.updateLinkShareDefaults(
                allowHidden = false,
                allowUpload = false,
                files = listOf(originalFile)
            )
            state.authorizeLinkShareDevice(
                device = device,
                allowHidden = true,
                allowUpload = true,
                files = listOf(originalFile)
            )
            val session = state.issueLinkShareSession(
                clientId = device.id,
                fingerprint = fingerprint,
                allowHidden = true,
                allowUpload = true,
                files = listOf(originalFile)
            )

            state.syncAuthorizedLinkShareFiles(listOf(updatedFile))

            val access = assertNotNull(state.getAuthorizedLinkShareDevice(device.id))
            assertTrue(access.allowHidden)
            assertTrue(access.allowUpload)
            assertEquals(listOf(updatedFile), access.files)

            val resolvedSession = assertNotNull(
                state.resolveLinkShareSession(
                    token = session.token,
                    clientId = device.id,
                    fingerprint = fingerprint
                )
            )
            assertEquals(session.token, resolvedSession.token)
            assertTrue(resolvedSession.access.allowHidden)
            assertTrue(resolvedSession.access.allowUpload)
            assertEquals(listOf(updatedFile), resolvedSession.files)

            val defaults = state.resolveLinkShareDefaults()
            assertFalse(defaults.allowHidden)
            assertFalse(defaults.allowUpload)
            assertEquals(listOf(updatedFile), defaults.files)
        }
    }

    @Test
    fun syncingShareToDeviceFilesUpdatesEveryDeviceAndCanClearAccess() {
        val state = FileShareState()
        val originalFile = file(name = "original.txt")
        val updatedFile = file(name = "updated.txt")
        state.shareToDevices["device-a"] = true to listOf(originalFile)
        state.shareToDevices["device-b"] = false to listOf(originalFile)

        state.syncShareToDeviceFiles(listOf(updatedFile))

        assertEquals(true, state.shareToDevices.getValue("device-a").first)
        assertEquals(false, state.shareToDevices.getValue("device-b").first)
        assertEquals(listOf(updatedFile), state.shareToDevices.getValue("device-a").second)
        assertEquals(listOf(updatedFile), state.shareToDevices.getValue("device-b").second)

        state.syncShareToDeviceFiles(emptyList())

        assertTrue(state.shareToDevices.getValue("device-a").second.isEmpty())
        assertTrue(state.shareToDevices.getValue("device-b").second.isEmpty())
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

    private fun file(name: String = "shared.txt"): FileSimpleInfo {
        return FileSimpleInfo(
            name = name,
            isDirectory = false,
            isHidden = false,
            path = "/$name",
            mineType = "text/plain",
            size = 1L,
            createdDate = 0L,
            updatedDate = 0L,
        )
    }
}
