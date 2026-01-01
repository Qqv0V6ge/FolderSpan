package app.filemanager.service.http.templates

import app.filemanager.service.http.templates.route.IndexTemplate
import app.filemanager.service.http.templates.route.PasswordTemplate
import app.filemanager.service.http.templates.route.RequestRejectedTemplate
import app.filemanager.service.http.templates.route.WaitingTemplate
import app.filemanager.service.http.templates.websocket.WebSocketTemplate

/**
 * 模板工厂类，用于统一管理所有模板
 */
object TemplateFactory {
    // 将属性改为公开，这样外部可以直接访问
    val indexTemplate by lazy { IndexTemplate() }
    val passwordTemplate by lazy { PasswordTemplate() }
    val waitingTemplate by lazy { WaitingTemplate() }
    val requestRejectedTemplate by lazy { RequestRejectedTemplate() }
    val webSocketTemplate by lazy { WebSocketTemplate() }
}
