package app.filemanager.service.http.server.templates

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.service.http.server.templates.route.BreadcrumbItem
import kotlinx.html.HTML

/**
 * HTML DSL模板生成器，用于替代FreeMarker模板
 * 现在使用拆分后的模板结构
 */
object HtmlTemplates {

    /**
     * 生成共享文件列表页面
     */
    fun indexPage(
        search: String? = null,
        files: List<FileSimpleInfo> = emptyList(),
        scripts: Map<String, Pair<String, String>> = emptyMap(),
        breadcrumbs: List<BreadcrumbItem> = emptyList(),
        assets: PageAssets = PageAssets()
    ): HTML.() -> Unit = TemplateFactory.indexTemplate.render(search, files, scripts, breadcrumbs, assets)

    /**
     * 生成密码验证页面
     */
    fun passwordPage(error: String? = null, assets: PageAssets = PageAssets()): HTML.() -> Unit =
        TemplateFactory.passwordTemplate.render(error, assets)

    /**
     * 生成等待页面
     */
    fun waitingPage(assets: PageAssets = PageAssets()): HTML.() -> Unit =
        TemplateFactory.waitingTemplate.render(assets)

    /**
     * 生成访问被拒绝页面
     */
    fun requestRejectedPage(
        message: String = "当前设备的访问请求已被拒绝。",
        assets: PageAssets = PageAssets()
    ): HTML.() -> Unit = TemplateFactory.requestRejectedTemplate.render(message, assets)

    /**
     * WebSocket 连接页面
     */
    fun webSocketPage(
        assets: PageAssets = PageAssets(),
        clientDeviceId: String? = null,
        clientDeviceName: String? = null
    ): HTML.() -> Unit = TemplateFactory.webSocketTemplate.render(assets, clientDeviceId, clientDeviceName)
}
