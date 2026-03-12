package app.filemanager.ui.state.main

import app.filemanager.ui.screen.main.pluginwebview.resolvePluginCachePath
import app.filemanager.ui.screen.main.pluginwebview.resolvePluginDataPath
import kotlin.test.Test
import kotlin.test.assertEquals

class ToolboxPluginStateTest {

    @Test
    fun resolvesPluginManagedDirectoriesUnderPluginRoot() {
        val root = "/plugins/demo"

        assertEquals("/plugins/demo/data", resolvePluginDataPath(root))
        assertEquals("/plugins/demo/cache", resolvePluginCachePath(root))
    }

    @Test
    fun excludesManagedAndSnapshotPathsFromTrackedFileTree() {
        val root = "/plugins/demo"

        assertEquals("/index.html", toPluginTrackedRelativePath(root, "/plugins/demo/index.html"))
        assertEquals(null, toPluginTrackedRelativePath(root, "/plugins/demo/file-tree.json"))
        assertEquals(null, toPluginTrackedRelativePath(root, "/plugins/demo/data/settings.json"))
        assertEquals(null, toPluginTrackedRelativePath(root, "/plugins/demo/cache/runtime.bin"))
    }

    @Test
    fun rewritesRootRelativeHtmlResourceUrlsForRootEntry() {
        val html = """
            <script type="module" src="/assets/index.js"></script>
            <link rel="stylesheet" href="/assets/index.css">
        """.trimIndent()

        val rewritten = rewriteRootRelativeHtmlResourceUrls(html, "./")

        assertEquals(
            """
            <script type="module" src="./assets/index.js"></script>
            <link rel="stylesheet" href="./assets/index.css">
            """.trimIndent(),
            rewritten,
        )
    }

    @Test
    fun rewritesRootRelativeHtmlResourceUrlsForNestedEntry() {
        val html = """<script src="/assets/app.js"></script>"""

        val rewritten = rewriteRootRelativeHtmlResourceUrls(html, "../")

        assertEquals("""<script src="../assets/app.js"></script>""", rewritten)
    }

    @Test
    fun stripsCrossoriginAttributesForLocalHtml() {
        val html = """
            <script type="module" crossorigin src="./assets/index.js"></script>
            <link rel="stylesheet" crossorigin href="./assets/index.css">
        """.trimIndent()

        val rewritten = stripPluginHtmlCrossorigin(html)

        assertEquals(
            """
            <script type="module" src="./assets/index.js"></script>
            <link rel="stylesheet" href="./assets/index.css">
            """.trimIndent(),
            rewritten,
        )
    }

    @Test
    fun injectsBaseHrefWhenMissing() {
        val html = """
            <html>
              <head>
                <meta charset="utf-8">
              </head>
              <body></body>
            </html>
        """.trimIndent()

        val rewritten = ensurePluginHtmlBaseHref(html, "./")

        assertEquals(true, rewritten.contains("""<base href="./">"""))
    }
}
