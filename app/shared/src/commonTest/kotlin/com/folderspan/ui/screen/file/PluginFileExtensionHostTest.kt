package com.folderspan.ui.screen.file

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.extensions.fileOperationKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PluginFileExtensionHostTest {
    @Test
    fun extensionValuesAreBoundedBeforeTheyReachFileCards() {
        assertNull(formatPluginFileExtensionValue(JsonNull))
        assertEquals("rated", formatPluginFileExtensionValue(JsonPrimitive("rated")))
        assertEquals("{\"value\":5}", formatPluginFileExtensionValue(buildJsonObject { put("value", 5) }))
        assertNull(formatPluginFileExtensionValue(JsonPrimitive("x".repeat(257))))
        assertNull(formatPluginFileExtensionValue(JsonPrimitive("bad\u0000value")))
    }

    @Test
    fun filtersAndSortersKeepMissingValuesStable() {
        val files = listOf(
            FileSimpleInfo.pathFileSimpleInfo("/a.jpg"),
            FileSimpleInfo.pathFileSimpleInfo("/b.jpg"),
            FileSimpleInfo.pathFileSimpleInfo("/c.jpg"),
        )
        val labels = mapOf(
            files[0].fileOperationKey() to listOf(PluginFileExtensionLabel("p", "f", "file.sorters", "2", JsonPrimitive(2))),
            files[1].fileOperationKey() to listOf(PluginFileExtensionLabel("p", "f", "file.filters", "hidden", JsonPrimitive(false))),
            files[2].fileOperationKey() to listOf(PluginFileExtensionLabel("p", "f", "file.sorters", "1", JsonPrimitive(1))),
        )
        assertEquals(listOf("/c.jpg", "/a.jpg"), applyPluginFileListExtensions(files, labels).map { it.path })
    }
}
