package com.folderspan.service.http.server.templates.route

import com.folderspan.data.file.FileSimpleInfo
import kotlinx.html.div
import kotlinx.html.stream.createHTML
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IndexTemplateTest {
    @Test
    fun fileCardRendersSeparateBrowserPreviewAndDownloadLinks() {
        val file = file(
            name = "报告 1.pdf",
            path = "/shared/%E6%8A%A5%E5%91%8A%201.pdf",
        )
        val html = createHTML(prettyPrint = false).div {
            val content = this
            with(IndexTemplate()) {
                content.renderFileGrid(listOf(file))
            }
        }

        assertContains(html, "href=\"/shared/%E6%8A%A5%E5%91%8A%201.pdf?preview=1\"")
        assertContains(html, "target=\"_blank\"")
        assertContains(html, "rel=\"noopener\"")
        assertContains(html, "type=\"application/pdf\"")
        assertContains(html, "data-preview-mime=\"application/pdf\"")
        assertContains(html, "aria-label=\"在浏览器中打开 报告 1.pdf\"")
        assertContains(html, "href=\"/shared/%E6%8A%A5%E5%91%8A%201.pdf\"")
        assertContains(html, "download=\"报告 1.pdf\"")
        assertContains(html, "aria-label=\"下载 报告 1.pdf\"")

        val contentStart = html.indexOf("class=\"file-card__content\"")
        val contentTagStart = html.lastIndexOf("<a", startIndex = contentStart)
        val contentEnd = html.indexOf("</a>", startIndex = contentStart)
        val actionsStart = html.indexOf("class=\"file-card__actions\"")
        val previewStart = html.indexOf("class=\"file-card__open\"")
        val previewEnd = html.indexOf("</a>", startIndex = previewStart)
        val downloadStart = html.indexOf("class=\"file-card__download\"")
        assertTrue(contentTagStart >= 0)
        assertTrue(contentStart >= 0)
        assertTrue(contentEnd > contentStart)
        assertTrue(actionsStart > contentEnd, "文件主体下载链接必须与操作图标并列，不能嵌套")
        val contentLink = html.substring(contentTagStart, contentEnd)
        assertContains(contentLink, "href=\"/shared/%E6%8A%A5%E5%91%8A%201.pdf\"")
        assertContains(contentLink, "download=\"报告 1.pdf\"")
        assertTrue("preview=1" !in contentLink, "点击文件主体必须下载，不能触发预览")
        assertTrue(previewStart >= 0)
        assertTrue(previewEnd > previewStart)
        assertTrue(downloadStart > previewEnd, "下载链接必须与预览链接并列，不能嵌套")
        assertTrue("file-card__open ripple" !in html)
        assertTrue("file-card__download ripple" !in html)
    }

    @Test
    fun unsupportedFileOnlyRendersDownloadAction() {
        val file = file(
            name = "gradle.properties",
            path = "/shared/gradle.properties",
            mineType = ".properties",
        )
        val html = createHTML(prettyPrint = false).div {
            val content = this
            with(IndexTemplate()) {
                content.renderFileGrid(listOf(file))
            }
        }

        assertTrue("preview=1" !in html)
        assertTrue("file-card__open" !in html)
        assertContains(html, "href=\"/shared/gradle.properties\"")
        assertContains(html, "download=\"gradle.properties\"")
        assertContains(html, "aria-label=\"下载 gradle.properties\"")
    }

    @Test
    fun directoryCardKeepsNavigationBehavior() {
        val directory = file(
            name = "资料",
            path = "/shared/%E8%B5%84%E6%96%99",
            isDirectory = true,
        )
        val html = createHTML(prettyPrint = false).div {
            val content = this
            with(IndexTemplate()) {
                content.renderFileGrid(listOf(directory))
            }
        }

        assertContains(html, "href=\"/shared/%E8%B5%84%E6%96%99\"")
        assertTrue("preview=1" !in html)
        assertTrue("download=" !in html)
    }

    @Test
    fun previewUrlPreservesExistingQueryAndFragment() {
        assertEquals(
            "/shared/file.txt?token=abc&preview=1#page",
            linkSharePreviewUrl("/shared/file.txt?token=abc#page"),
        )
    }

    private fun file(
        name: String,
        path: String,
        isDirectory: Boolean = false,
        mineType: String = if (isDirectory) "" else "application/pdf",
    ): FileSimpleInfo {
        return FileSimpleInfo(
            name = name,
            isDirectory = isDirectory,
            isHidden = false,
            path = path,
            mineType = mineType,
            size = if (isDirectory) 2L else 128L,
            createdDate = 0L,
            updatedDate = 0L,
        )
    }
}
