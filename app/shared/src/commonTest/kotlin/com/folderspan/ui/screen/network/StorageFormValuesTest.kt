package com.folderspan.ui.screen.network

import com.folderspan.ui.screen.network.form.*

import com.folderspan.data.main.network.NetworkProtocol
import kotlin.test.*

class StorageFormValuesTest {
    @Test
    fun newProviderSelectionHasExactlyTheSixAgreedTypes() {
        assertEquals(setOf("NFS","HttpDirectory","GoogleDrive","Dropbox","Nextcloud","Seafile"), addedStorageProtocols.map { it.name }.toSet())
    }

    @Test
    fun nfsValidatesBothVersionsAndRejectsBadIdentityBeforeSaving() {
        for (version in listOf(3,4)) {
            val form = StorageFormValues(name = "Unix", server = "files.test:2049", nfsVersion = version, uid = "1000", gid = "1000", groups = "1001,1002", export = "/export")
            val network = form.network(NetworkProtocol.NFS.name, "")
            assertEquals(version, network.extras.nfs.version)
            assertEquals(listOf(1001,1002), network.extras.nfs.groups)
            assertFailsWith<IllegalStateException> { form.copy(uid = "-1").network("NFS","") }
            assertFailsWith<IllegalArgumentException> { form.copy(export = "relative").network("NFS","") }
        }
    }

    @Test
    fun cloudConnectionsSaveOnlyAccountReferencesAndKeepIdentityOnRename() {
        val form = StorageFormValues(name = "Drive", account = "account-reference", connection = "stable-connection", root = "root-id")
        val before = form.network("GoogleDrive", "never-persist-this-token")
        val after = form.copy(name = "Work", root = "another-root").network("GoogleDrive","another-token")
        assertEquals(before.protocolId, after.protocolId)
        assertEquals("", before.password)
        assertEquals("account-reference", before.extras.cloud.accountId)
        assertFailsWith<IllegalArgumentException> { form.copy(account = "").network("GoogleDrive","") }
    }
}
