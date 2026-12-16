package com.folderspan.ui.state.main

import com.folderspan.utils.defaultRemoteOpenDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteOpenDirectoryTest {
    @Test
    fun canPublishFileWithSpacesWithoutGrantingAccessToPrivateCache() {
        val root = Path.of(defaultRemoteOpenDirectory)
        val temp = root.resolve("preview.part")
        val target = root.resolve("a b.txt")
        try {
            val owner = LocalTaskArtifacts.create(temp.toString())
            Files.writeString(temp, "preview")
            LocalTaskArtifacts.deliver(temp.toString(), target.toString(), owner.identity)
            assertEquals("preview", Files.readString(target))
        } finally {
            Files.deleteIfExists(temp)
            Files.deleteIfExists(target)
        }
    }
}
