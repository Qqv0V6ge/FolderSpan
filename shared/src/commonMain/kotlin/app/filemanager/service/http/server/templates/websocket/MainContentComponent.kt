package app.filemanager.service.http.server.templates.websocket

import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

/**
 * 主内容区组件 - 包含标题栏、面包屑导航和文件列表容器
 */
class MainContentComponent {
    data class ContentData(
        val title: String,
        val breadcrumb: String
    )

    fun FlowContent.render(data: ContentData, fileListContent: MAIN.() -> Unit) {
        main {
            id = "mainContent"
            classes = setOf("ws-main")
            attributes["tabindex"] = "-1"

            // 顶部标题栏
            header {
                h1 {
                    id = "currentDevice"
                    +data.title
                }
            }

            // 面包屑导航
            nav {
                id = "breadcrumbPath"
                classes = setOf("breadcrumbs")
                attributes["aria-label"] = "页面路径"

                span {
                    classes = setOf("breadcrumb-item")
                    attributes["aria-current"] = "page"
                    svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.Home)
                    +data.breadcrumb
                }
            }

            // 搜索栏
            div {
                classes = setOf("search-section")
                form {
                    id = "searchForm"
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
                            svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.Search)
                        }

                        input {
                            type = InputType.search
                            name = "search"
                            id = "searchInput"
                            placeholder = "搜索文件名称"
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

            // 文件列表容器
            fileListContent()

            // 拖拽上传提示层
            div {
                id = "dropOverlay"
                classes = setOf("drop-overlay")
                attributes["aria-hidden"] = "true"
                div {
                    classes = setOf("drop-overlay__content")
                    svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.Folder, "drop-overlay__icon")
                    p {
                        classes = setOf("drop-overlay__title")
                        +"拖拽文件或文件夹到这里上传"
                    }
                    span {
                        classes = setOf("drop-overlay__hint")
                        +"松开即可上传"
                    }
                }
            }

            // WebSocket 状态提示层
            div {
                id = "wsStatusOverlay"
                classes = setOf("ws-status")
                attributes["aria-hidden"] = "true"
                attributes["role"] = "status"
                attributes["aria-live"] = "polite"
                div {
                    classes = setOf("ws-status__content")
                    div {
                        classes = setOf("spinner", "ws-status__spinner")
                        attributes["role"] = "presentation"
                    }
                    p {
                        id = "wsStatusTitle"
                        classes = setOf("ws-status__title")
                        +"连接中"
                    }
                    span {
                        id = "wsStatusHint"
                        classes = setOf("ws-status__hint")
                        +"正在建立连接"
                    }
                }
            }

            // 隐藏的上传输入，由浮动按钮触发
            input(type = InputType.file) {
                id = "inputUploadFiles"
                multiple = true
                hidden = true
            }
            input(type = InputType.file) {
                id = "inputUploadFolder"
                attributes["webkitdirectory"] = "true"
                attributes["directory"] = "true"
                hidden = true
            }
        }
    }
}
