package app.filemanager.service.http.server.templates

import io.ktor.server.html.*
import kotlinx.html.*

/**
 * 基础HTML模板，定义共用的HTML结构和样式
 */
abstract class BaseTemplate {
    /**
     * 应用通用的头部元素
     */
    protected fun HEAD.applyCommonHead(title: String, assets: app.filemanager.service.http.server.templates.PageAssets = _root_ide_package_.app.filemanager.service.http.server.templates.PageAssets()) {
        meta { charset = "UTF-8" }
        meta { name = "viewport"; content = "width=device-width, initial-scale=1.0" }
        title { +title }
        val inlineStyles = assets.inlineStyles?.takeIf { item ->  item.isNotBlank() }
        if (inlineStyles != null) {
            style {
                unsafe {
                    +inlineStyles
                }
            }
        } else {
            link {
                rel = "stylesheet"
                href = "/static/styles/shared-styles.css"
            }
        }

        assets.themeConfigCss
            ?.takeIf { item ->  item.isNotBlank() }
            ?.let { themeCss ->
                style {
                    unsafe { +themeCss }
                }
            }
            ?: link {
                rel = "stylesheet"
                href = "/static/theme-config.css"
            }
    }

    /**
     * 应用通用的body类
     */
    protected fun BODY.applyBodyClasses() {
        classes = setOf("app-body")
    }

    /**
     * 渲染跳转到主要内容的无障碍链接
     */
    protected fun BODY.renderSkipLink(targetId: String = "mainContent") {
        a {
            href = "#$targetId"
            classes = setOf("skip-link")
            +"跳转到主要内容"
        }
    }
}
