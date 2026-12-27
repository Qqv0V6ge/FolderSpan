@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.ui.screen.plugin

import kotlinx.coroutines.test.runTest
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginSystemShareTest {
    @Test
    fun webUsesSingleFileDataAndDistinguishesCancellationFromHandoff() = runTest {
        val original = mockShare()
        try {
            assertTrue(PluginSystemShare.textSupported)
            assertTrue(PluginSystemShare.fileSupported)
            assertEquals("handedOff", PluginSystemShare.shareText("plain"))
            assertEquals("cancelled", PluginSystemShare.shareText("cancel"))
            assertEquals("failed", PluginSystemShare.shareText("fail"))
            assertEquals("unsupported", PluginSystemShare.shareText("unsupported"))
            assertEquals("handedOff", PluginSystemShare.shareFile("图.png", byteArrayOf(0, -1, 127)))
            assertEquals("unsupported", PluginSystemShare.shareFile("other.txt", byteArrayOf()))
            assertEquals("failed", PluginSystemShare.shareFile("../图.png", byteArrayOf()))
            assertEquals("failed", PluginSystemShare.shareFile("图.png", ByteArray(1024 * 1024 + 1)))
            assertEquals(4, shareCount(original))
        } finally {
            restoreShare(original)
        }
    }
}

private fun mockShare(): JsAny = js("""(function() {
    var original = {
        share: Object.getOwnPropertyDescriptor(navigator, "share"),
        canShare: Object.getOwnPropertyDescriptor(navigator, "canShare"),
        calls: 0
    };
    Object.defineProperty(navigator, "canShare", {configurable: true, value: function(data) {
        return data.files ? data.files[0].type === "image/png" : data.text !== "unsupported";
    }});
    Object.defineProperty(navigator, "share", {configurable: true, value: function(data) {
        original.calls++;
        if (Object.keys(data).length !== 1) throw new Error();
        if (data.text === "cancel") return Promise.reject(new DOMException("cancel", "AbortError"));
        if (data.text === "fail") throw new Error();
        if (data.text === "plain") return Promise.resolve();
        if (data.files.length !== 1 || !(data.files[0] instanceof File) || data.files[0].name !== "图.png") throw new Error();
        return data.files[0].arrayBuffer().then(function(buffer) {
            if (new Uint8Array(buffer).join() !== "0,255,127") throw new Error();
        });
    }});
    return original;
})()""")

private fun shareCount(original: JsAny): Int = js("original.calls")

private fun restoreShare(original: JsAny): Unit = js("""(function() {
    ["canShare", "share"].forEach(function(key) {
        if (original[key]) Object.defineProperty(navigator, key, original[key]);
        else delete navigator[key];
    });
})()""")
