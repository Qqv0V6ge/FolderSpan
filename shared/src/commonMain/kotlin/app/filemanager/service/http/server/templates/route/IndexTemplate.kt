package app.filemanager.service.http.server.templates.route

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.formatFileSize
import app.filemanager.getSocketDevice
import app.filemanager.service.http.server.templates.BaseTemplate
import app.filemanager.service.http.server.templates.PageAssets
import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

data class BreadcrumbItem(
    val label: String,
    val href: String? = null
)

/**
 * 索引页面模板
 */
class IndexTemplate : BaseTemplate() {
    /**
     * 生成共享文件列表页面
     */
    fun render(
        search: String? = null,
        files: List<FileSimpleInfo> = emptyList(),
        scripts: Map<String, Pair<String, String>> = emptyMap(),
        breadcrumbs: List<BreadcrumbItem> = emptyList(),
        allowUpload: Boolean = false,
        assets: PageAssets = PageAssets()
    ): HTML.() -> Unit = {
        val title = "来自${getSocketDevice().name}的分享"
        lang = "zh"
        head {
            applyCommonHead(title, assets)
        }
        body {
            applyBodyClasses()
            renderSkipLink()

            main {
                id = "mainContent"
                classes = setOf("page-container", "page-container--stacked")
                attributes["tabindex"] = "-1"

                div {
                    classes = setOf("surface-card")

                    div {
                        classes = setOf("page-header")
                        h1 {
                            classes = setOf("page-header__title")
                            +title
                        }
                        p {
                            classes = setOf("page-header__subtitle")
                            +"浏览文件夹，下载文件"
                        }
                    }

                    renderBreadcrumbs(breadcrumbs)

                    if (allowUpload) {
                        renderUploadSection()
                    }

                    div {
                        classes = setOf("search-section")
                        form {
                            action = ""
                            method = FormMethod.get
                            classes = setOf("search-form")
                            attributes["role"] = "search"

                            div {
                                classes = setOf("text-field")

                                label {
                                    htmlFor = "searchInput"
                                    classes = setOf("sr-only")
                                    +"搜索文件"
                                }

                                span {
                                    classes = setOf("text-field__icon")
                                    svgIcon(SvgIcon.Search)
                                }

                                input {
                                    type = InputType.search
                                    name = "search"
                                    id = "searchInput"
                                    placeholder = "搜索文件名称"
                                    value = search ?: ""
                                    classes = setOf("search-input")
                                    attributes["aria-label"] = "搜索文件"
                                    attributes["aria-describedby"] = "searchInputHelp"
                                    attributes["enterkeyhint"] = "search"
                                    attributes["inputmode"] = "search"
                                }
                            }
                            p {
                                id = "searchInputHelp"
                                classes = setOf("sr-only")
                                +"输入关键词后按回车即可过滤文件列表"
                            }
                        }
                    }

                    renderFileGrid(files)
                }
            }

            // 浮动操作按钮
            renderFloatingButton(allowUpload)

            // 批量下载弹窗
            renderBatchDownloadModal(scripts)

            if (allowUpload) {
                renderUploadDropOverlay()
            }

            // JavaScript
            renderJavaScript(allowUpload)
        }
    }

    private fun DIV.renderUploadSection() {
        section {
            id = "uploadSection"
            classes = setOf("upload-section")
            attributes["aria-label"] = "上传文件和文件夹"

            input {
                id = "uploadFileInput"
                type = InputType.file
                classes = setOf("hidden")
                attributes["aria-hidden"] = "true"
            }

            input {
                id = "uploadDirectoryInput"
                type = InputType.file
                classes = setOf("hidden")
                attributes["webkitdirectory"] = ""
                attributes["directory"] = ""
                attributes["aria-hidden"] = "true"
            }

            div {
                id = "uploadQueue"
                classes = setOf("upload-queue", "hidden")
                attributes["aria-live"] = "polite"
            }
        }
    }

    private fun FlowContent.renderBreadcrumbs(breadcrumbs: List<BreadcrumbItem>) {
        if (breadcrumbs.isEmpty()) return

        nav {
            attributes["aria-label"] = "页面路径"
            classes = setOf("breadcrumbs")

            breadcrumbs.forEachIndexed { index, item ->
                if (index > 0) {
                    span {
                        classes = setOf("breadcrumb-separator")
                        attributes["aria-hidden"] = "true"
                        svgIcon(SvgIcon.ChevronRight)
                    }
                }

                if (item.href != null) {
                    a {
                        href = item.href
                        classes = setOf("breadcrumb-item", "breadcrumb-item--link")
                        if (index == breadcrumbs.lastIndex) {
                            attributes["aria-current"] = "page"
                        }
                        if (index == 0) {
                            svgIcon(SvgIcon.Home)
                        }
                        +item.label
                    }
                } else {
                    span {
                        classes = setOf("breadcrumb-item")
                        if (index == breadcrumbs.lastIndex) {
                            attributes["aria-current"] = "page"
                        }
                        if (index == 0) {
                            svgIcon(SvgIcon.Home)
                        }
                        +item.label
                    }
                }
            }
        }
    }

    private fun DIV.renderFileGrid(files: List<FileSimpleInfo>) {
        div {
            id = "fileGrid"
            classes = setOf("file-grid")
            attributes["role"] = "region"
            attributes["aria-label"] = "共享文件和文件夹列表"
            attributes["aria-live"] = "polite"

            if (files.isEmpty()) {
                div {
                    classes = setOf("empty-state")
                    attributes["role"] = "status"
                    attributes["aria-live"] = "polite"
                    svgIcon(SvgIcon.Info, "icon--xl")
                    p {
                        classes = setOf("text-muted")
                        +"未找到匹配的文件或文件夹"
                    }
                }
                return@div
            }

            files.forEach { file ->
                if (file.isDirectory) {
                    a {
                        href = file.path
                        classes = setOf("file-card", "file-card--directory", "ripple")

                        div {
                            classes = setOf("file-card__content")

                            div {
                                classes = setOf("file-card__icon")
                                svgIcon(SvgIcon.Folder)
                            }

                            div {
                                classes = setOf("file-card__text")
                                span {
                                    classes = setOf("file-card__title")
                                    +file.name
                                }
                                span {
                                    classes = setOf("file-card__meta")
                                    +"${file.size}项"
                                }
                            }
                        }

                        span {
                            classes = setOf("file-card__action", "ripple")
                            attributes["aria-hidden"] = "true"
                            svgIcon(SvgIcon.ChevronRight)
                        }
                    }
                } else {
                    a {
                        href = file.path
                        attributes["download"] = file.name
                        classes = setOf("file-card", "file-card--file", "ripple")

                        div {
                            classes = setOf("file-card__content")

                            div {
                                classes = setOf("file-card__icon")
                                svgIcon(SvgIcon.File)
                            }

                            div {
                                classes = setOf("file-card__text")
                                span {
                                    classes = setOf("file-card__title")
                                    +file.name
                                }
                                span {
                                    classes = setOf("file-card__meta")
                                    +file.size.formatFileSize()
                                }
                            }
                        }

                        div {
                            classes = setOf("file-card__download")
                            svgIcon(SvgIcon.Download)
                        }
                    }
                }
            }
        }
    }

    private fun BODY.renderFloatingButton(allowUpload: Boolean) {
        div {
            classes = setOf("fab-container")
            if (allowUpload) {
                button {
                    id = "selectUploadFiles"
                    type = ButtonType.button
                    classes = setOf("fab", "fab--secondary", "ripple")
                    attributes["aria-controls"] = "uploadFileInput"
                    svgIcon(SvgIcon.File)
                    span { +"选择文件" }
                }

                button {
                    id = "selectUploadDirectory"
                    type = ButtonType.button
                    classes = setOf("fab", "fab--secondary", "ripple")
                    attributes["aria-controls"] = "uploadDirectoryInput"
                    svgIcon(SvgIcon.Folder)
                    span { +"选择文件夹" }
                }
            }

            button {
                id = "floatingBatchDownloadBtn"
                type = ButtonType.button
                classes = setOf("fab", "ripple")
                attributes["aria-controls"] = "batchDownloadModal"
                attributes["aria-haspopup"] = "dialog"
                attributes["aria-expanded"] = "false"
                svgIcon(SvgIcon.Download)
                span { +"批量下载" }
            }
        }
    }

    private fun BODY.renderUploadDropOverlay() {
        div {
            id = "uploadPageDropOverlay"
            classes = setOf("upload-page-drop-overlay", "hidden")
            attributes["aria-hidden"] = "true"

            div {
                classes = setOf("upload-page-drop-overlay__panel")
                div {
                    classes = setOf("upload-page-drop-overlay__icon")
                    svgIcon(SvgIcon.Upload)
                }
                span {
                    classes = setOf("upload-page-drop-overlay__title")
                    +"松开上传到当前目录"
                }
            }
        }
    }

    private fun BODY.renderBatchDownloadModal(scripts: Map<String, Pair<String, String>>) {
        div {
            id = "batchDownloadModal"
            classes = setOf("modal-overlay", "hidden")
            attributes["aria-hidden"] = "true"

            div {
                classes = setOf("modal")
                attributes["role"] = "dialog"
                attributes["aria-modal"] = "true"
                attributes["tabindex"] = "-1"
                attributes["aria-labelledby"] = "batchDownloadModalTitle"

                h3 {
                    id = "batchDownloadModalTitle"
                    classes = setOf("modal__title")
                    +"批量下载"
                }

                if (scripts.isNotEmpty()) {
                    div {
                        classes = setOf("tabs")
                        attributes["role"] = "tablist"
                        var firstScript = true
                        scripts.forEach { (scriptType, scriptInfo) ->
                            val tabId = "${scriptType.lowercase()}-tab"
                            val panelId = "${scriptType.lowercase()}-script"
                            button {
                                type = ButtonType.button
                                classes = setOf("tab") + if (firstScript) setOf("tab--active") else emptySet()
                                attributes["id"] = tabId
                                attributes["role"] = "tab"
                                attributes["aria-controls"] = panelId
                                attributes["aria-selected"] = if (firstScript) "true" else "false"
                                attributes["tabindex"] = if (firstScript) "0" else "-1"
                                attributes["data-tab"] = scriptType.lowercase()
                                attributes["data-ext"] = scriptInfo.first
                                +scriptType
                            }
                            firstScript = false
                        }
                    }
                }

                div {
                    classes = setOf("script-content")

                    if (scripts.isEmpty()) {
                        p {
                            classes = setOf("text-muted")
                            attributes["role"] = "status"
                            +"暂无可用脚本"
                        }
                    } else {
                        var firstScript = true
                        scripts.forEach { (scriptType, scriptInfo) ->
                            val panelId = "${scriptType.lowercase()}-script"
                            val tabId = "${scriptType.lowercase()}-tab"
                            div {
                                id = panelId
                                classes = setOf("script-panel") + if (firstScript) emptySet() else setOf("hidden")
                                attributes["role"] = "tabpanel"
                                attributes["aria-labelledby"] = tabId
                                attributes["tabindex"] = "0"
                                if (!firstScript) {
                                    attributes["aria-hidden"] = "true"
                                }
                                pre {
                                    classes = setOf("font-mono")
                                    +scriptInfo.second
                                }
                            }
                            firstScript = false
                        }
                    }
                }

                div {
                    classes = setOf("modal-actions")
                    button {
                        id = "closeModal"
                        type = ButtonType.button
                        classes = setOf("btn", "btn--outlined", "ripple")
                        attributes["aria-label"] = "关闭批量下载弹窗"
                        +"取消"
                    }
                    button {
                        id = "downloadScript"
                        type = ButtonType.button
                        classes = setOf("btn", "btn--primary", "ripple")
                        +"下载脚本"
                    }
                }
            }
        }
    }

    private fun BODY.renderJavaScript(allowUpload: Boolean) {
        script {
            src = "/static/share/share-index.js"
        }
        if (allowUpload) {
            script {
                src = "/static/share/share-upload.js"
            }
        }
    }
}
