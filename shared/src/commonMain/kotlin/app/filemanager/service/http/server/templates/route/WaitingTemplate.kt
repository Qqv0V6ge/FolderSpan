package app.filemanager.service.http.server.templates.route

import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

/**
 * 等待页面模板
 */
class WaitingTemplate : app.filemanager.service.http.server.templates.BaseTemplate() {
    /**
     * 生成等待页面
     */
    fun render(assets: app.filemanager.service.http.server.templates.PageAssets = _root_ide_package_.app.filemanager.service.http.server.templates.PageAssets()): HTML.() -> Unit = {
        lang = "zh"
        head {
            applyCommonHead("文件准备中", assets)
            meta { httpEquiv = "refresh"; content = "5" }
        }
        body {
            applyBodyClasses()
            renderSkipLink()

            main {
                id = "mainContent"
                classes = setOf("page-container", "page-container--centered")
                attributes["tabindex"] = "-1"

                div {
                    classes = setOf("surface-card", "surface-card--narrow", "text-center")

                    div {
                        classes = setOf("waiting-illustration")
                        div {
                            classes = setOf("waiting-illustration__icon")
                            attributes["aria-hidden"] = "true"
                            svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.Clock, "icon--xl")
                        }
                    }

                    h1 {
                        classes = setOf("form-title")
                        +"文件准备中"
                    }

                    p {
                        classes = setOf("form-subtitle")
                        attributes["role"] = "status"
                        attributes["aria-live"] = "polite"
                        +"对方正在准备文件，请稍候片刻..."
                    }

                    div {
                        classes = setOf("waiting-illustration")
                        div {
                            classes = setOf("spinner")
                            attributes["role"] = "presentation"
                        }
                    }
                }
            }
        }
    }
} 
