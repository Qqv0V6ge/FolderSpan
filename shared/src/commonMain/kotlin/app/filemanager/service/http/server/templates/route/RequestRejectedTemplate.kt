package app.filemanager.service.http.server.templates.route

import app.filemanager.service.http.server.templates.BaseTemplate
import app.filemanager.service.http.server.templates.PageAssets
import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

/**
 * 访问请求被拒绝页面模板
 */
class RequestRejectedTemplate : BaseTemplate() {
    /**
     * 生成访问被拒绝页面
     */
    fun render(message: String = "当前设备的访问请求已被拒绝。", assets: PageAssets = PageAssets()): HTML.() -> Unit = {
        lang = "zh"
        head {
            applyCommonHead("访问被拒绝", assets)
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
                            svgIcon(SvgIcon.Info, "icon--xl")
                        }
                    }

                    h1 {
                        classes = setOf("form-title")
                        +"访问被拒绝"
                    }

                    p {
                        classes = setOf("form-subtitle")
                        attributes["role"] = "alert"
                        +message
                    }
                }
            }
        }
    }
}
