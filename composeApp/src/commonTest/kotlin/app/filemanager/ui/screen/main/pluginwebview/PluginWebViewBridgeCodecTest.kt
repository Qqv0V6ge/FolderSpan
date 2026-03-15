package app.filemanager.ui.screen.main.pluginwebview

import app.filemanager.service.data.SerializableColorScheme
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PluginWebViewBridgeCodecTest {

    @Test
    fun requestEnvelope_roundTripsProtoBufPayload() {
        val request = PluginBridgeRequest(
            action = "writeBytes",
            path = "/tmp/demo.bin",
            fileName = "demo.bin",
            oldName = "old.bin",
            newName = "new.bin",
            start = 1L,
            end = 9L,
            chunkSize = 1024L,
            fileSize = 4096L,
            data = byteArrayOf(1, 2, 3, 4),
            offset = 128L,
            content = "hello",
            key = "prefs.theme",
            prefix = "prefs.",
            limit = 25L,
            cursor = "prefs.cursor",
            boolValue = true,
        )

        val decoded = decodePluginBridgeRequest(encodePluginBridgeRequest(request))

        assertEquals(request.action, decoded.action)
        assertEquals(request.path, decoded.path)
        assertEquals(request.fileName, decoded.fileName)
        assertEquals(request.oldName, decoded.oldName)
        assertEquals(request.newName, decoded.newName)
        assertEquals(request.start, decoded.start)
        assertEquals(request.end, decoded.end)
        assertEquals(request.chunkSize, decoded.chunkSize)
        assertEquals(request.fileSize, decoded.fileSize)
        assertEquals(request.offset, decoded.offset)
        assertEquals(request.content, decoded.content)
        assertEquals(request.key, decoded.key)
        assertEquals(request.prefix, decoded.prefix)
        assertEquals(request.limit, decoded.limit)
        assertEquals(request.cursor, decoded.cursor)
        assertEquals(request.boolValue, decoded.boolValue)
        assertContentEquals(request.data, decoded.data)
    }

    @Test
    fun responseEnvelope_roundTripsProtoBufPayload() {
        val response = PluginBridgeResponse(
            success = true,
            stringValue = "done",
            boolValue = true,
            longValue = 42L,
            bytesValue = byteArrayOf(7, 8, 9),
            stringList = listOf("a", "b"),
            colorScheme = sampleColorScheme(),
            socketDevice = sampleSocketDevice(),
            flowItems = listOf(
                PluginBridgeFlowItem(
                    success = true,
                    chunkIndex = 3L,
                    chunkBytes = byteArrayOf(4, 5, 6),
                )
            ),
        )

        val decoded = decodePluginBridgeResponse(encodePluginBridgeResponse(response))

        assertEquals(response.success, decoded.success)
        assertEquals(response.stringValue, decoded.stringValue)
        assertEquals(response.boolValue, decoded.boolValue)
        assertEquals(response.longValue, decoded.longValue)
        assertEquals(response.stringList, decoded.stringList)
        assertEquals(response.colorScheme, decoded.colorScheme)
        assertEquals(response.socketDevice, decoded.socketDevice)
        assertContentEquals(response.bytesValue, decoded.bytesValue)
        assertEquals(response.flowItems.single().success, decoded.flowItems.single().success)
        assertEquals(response.flowItems.single().chunkIndex, decoded.flowItems.single().chunkIndex)
        assertContentEquals(response.flowItems.single().chunkBytes, decoded.flowItems.single().chunkBytes)
    }

    @Test
    fun executePluginBridgeCall_returnsReadableErrorForUnsupportedHandler() = runBlocking {
        val rawResponse = PluginWebViewBridge.executePluginBridgeCall(
            sessionContext = null,
            handlerName = "unknown",
            rawParams = encodePluginBridgeRequest(PluginBridgeRequest(action = "noop")),
        )

        val response = decodePluginBridgeResponse(rawResponse)

        assertFalse(response.success)
        assertEquals("不支持的处理器: unknown", response.error)
    }

    @Test
    fun executePluginBridgeCall_returnsReadableErrorForInvalidEnvelope() = runBlocking {
        val rawResponse = PluginWebViewBridge.executePluginBridgeCall(
            sessionContext = null,
            handlerName = PluginWebViewBridge.PLUGIN_PATH_UTILS_HANDLER,
            rawParams = "invalid",
        )

        val response = decodePluginBridgeResponse(rawResponse)

        assertFalse(response.success)
        assertEquals("桥接消息不是有效的 ProtoBuf 包络", response.error)
    }

    @Test
    fun requestEnvelope_roundTripsWithoutAdditionalPathParams() {
        val request = PluginBridgeRequest(action = "getPluginDataPath")

        val decoded = decodePluginBridgeRequest(encodePluginBridgeRequest(request))

        assertEquals("getPluginDataPath", decoded.action)
        assertEquals(null, decoded.path)
    }

    @Test
    fun keyPageResponse_carriesCursorAndKeys() {
        val response = keyPageResponse(
            keys = listOf("prefs.a", "prefs.b"),
            nextCursor = "prefs.b",
        )

        assertEquals(listOf("prefs.a", "prefs.b"), response.stringList)
        assertEquals("prefs.b", response.stringValue)
    }

    private fun sampleColorScheme(): SerializableColorScheme {
        return SerializableColorScheme(
            primary = 0xFF000001,
            onPrimary = 0xFF000002,
            primaryContainer = 0xFF000003,
            onPrimaryContainer = 0xFF000004,
            secondary = 0xFF000005,
            onSecondary = 0xFF000006,
            secondaryContainer = 0xFF000007,
            onSecondaryContainer = 0xFF000008,
            tertiary = 0xFF000009,
            onTertiary = 0xFF00000A,
            tertiaryContainer = 0xFF00000B,
            onTertiaryContainer = 0xFF00000C,
            error = 0xFF00000D,
            onError = 0xFF00000E,
            errorContainer = 0xFF00000F,
            onErrorContainer = 0xFF000010,
            background = 0xFF000011,
            onBackground = 0xFF000012,
            surface = 0xFF000013,
            onSurface = 0xFF000014,
            surfaceVariant = 0xFF000015,
            onSurfaceVariant = 0xFF000016,
            outline = 0xFF000017,
            outlineVariant = 0xFF000018,
            scrim = 0xFF000019,
            inverseSurface = 0xFF00001A,
            inverseOnSurface = 0xFF00001B,
            inversePrimary = 0xFF00001C,
            surfaceDim = 0xFF00001D,
            surfaceBright = 0xFF00001E,
            surfaceContainerLowest = 0xFF00001F,
            surfaceContainerLow = 0xFF000020,
            surfaceContainer = 0xFF000021,
            surfaceContainerHigh = 0xFF000022,
            surfaceContainerHighest = 0xFF000023,
        )
    }

    private fun sampleSocketDevice(): PluginBridgeSocketDevice {
        return PluginBridgeSocketDevice(
            id = "device-1",
            name = "Desktop",
            pathSeparator = "/",
            host = "127.0.0.1",
            port = 12040,
            type = "JVM",
            connectType = "Connect",
        )
    }
}
