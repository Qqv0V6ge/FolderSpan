package com.folderspan.service.webui

import java.nio.file.Files
import java.nio.file.Path

class PathWebUiDocumentRoot(
    private val root: Path,
) : WebUiDocumentRoot {
    override fun get(requestPath: String): WebUiStaticFile? {
        val relative = normalizeWebUiStaticPath(requestPath) ?: return null
        val resolved = root.resolve(relative).normalize()
        if (!resolved.startsWith(root.normalize())) return null
        val file = if (Files.isRegularFile(resolved)) {
            resolved
        } else if (Files.isDirectory(resolved)) {
            val index = resolved.resolve("index.html").normalize()
            if (Files.isRegularFile(index) && index.startsWith(root.normalize())) index else return null
        } else {
            return null
        }
        return WebUiStaticFile(
            bytes = Files.readAllBytes(file),
            contentType = guessWebUiContentType(file.fileName.toString()),
        )
    }
}

actual fun createWebUiDocumentRoot(): WebUiDocumentRoot = resolveWebUiDocumentRoot()

fun resolveWebUiDocumentRoot(): WebUiDocumentRoot {
    val configured = System.getProperty("folderspan.webUi.root")?.trim()?.takeIf(String::isNotEmpty)
    if (configured != null) {
        val path = Path.of(configured)
        if (Files.isDirectory(path)) return PathWebUiDocumentRoot(path)
    }
    val resource = WebUiDocumentRoot::class.java.getResource("/web-ui/index.html")
    if (resource != null) {
        val uri = resource.toURI()
        if (uri.scheme == "file") {
            val index = Path.of(uri)
            return PathWebUiDocumentRoot(index.parent)
        }
    }
    return PlaceholderWebUiDocumentRoot()
}
