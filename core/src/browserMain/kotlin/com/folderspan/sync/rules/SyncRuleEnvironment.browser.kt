package com.folderspan.sync.rules

import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiHandle
import com.folderspan.service.webui.WebUiPathRequest
import com.folderspan.service.webui.WebUiPlatformClient
import com.folderspan.service.webui.encodeWebUiQuery
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.PathUtils
import com.folderspan.utils.isPathInsideRootLexically
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

actual suspend fun syncRuleEnvironment(): SyncRuleEnvironment =
    WebUiAttachment.authenticatedHost.toSyncRuleEnvironment()

actual suspend fun checkRuleDirectory(path: String, write: Boolean): Boolean {
    val host = WebUiAttachment.authenticatedHost ?: return false
    if (host.os.isBlank()) return false
    val generation = WebUiAttachment.sessionGeneration
    fun sameSession() = generation == WebUiAttachment.sessionGeneration && WebUiAttachment.authenticatedHost === host

    return try {
        val withinRoot = host.roots.any { root ->
            isPathInsideRootLexically(root.path, path, host.separator) &&
                PathUtils.isPathWithinRoot(FileAccessPermission.Allowed, root.path, path, allowNonExistentLeaf = false)
        }
        if (!withinRoot || !sameSession()) return false
        val handle = WebUiPlatformClient.post<WebUiPathRequest, WebUiHandle>(
            "/files/directories?includeDirectoryEntryCount=false",
            WebUiPathRequest(path),
        ).id
        if (sameSession()) withContext(NonCancellable) { WebUiPlatformClient.release(handle) }
        if (!sameSession()) return false
        val writable = !write || WebUiPlatformClient.get<Boolean>("/files/directory-writable?path=${encodeWebUiQuery(path)}&probe=false")
        writable && sameSession()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }
}
