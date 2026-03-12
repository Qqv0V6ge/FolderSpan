package app.filemanager.ui.state.main

import kotlin.test.Test
import kotlin.test.assertEquals

class ToolboxPluginStateTest {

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
