package app.filemanager.service.http.server.templates

import app.filemanager.service.http.server.templates.route.IndexTemplate
import app.filemanager.service.http.server.templates.route.PasswordTemplate
import app.filemanager.service.http.server.templates.route.RequestRejectedTemplate
import app.filemanager.service.http.server.templates.route.WaitingTemplate
import app.filemanager.service.http.server.templates.websocket.WebSocketTemplate

/**
 * 模板工厂类，用于统一管理所有模板
 */
object TemplateFactory {
    // 将属性改为公开，这样外部可以直接访问
    val indexTemplate by lazy { _root_ide_package_.app.filemanager.service.http.server.templates.route.IndexTemplate() }
    val passwordTemplate by lazy { _root_ide_package_.app.filemanager.service.http.server.templates.route.PasswordTemplate() }
    val waitingTemplate by lazy { _root_ide_package_.app.filemanager.service.http.server.templates.route.WaitingTemplate() }
    val requestRejectedTemplate by lazy { _root_ide_package_.app.filemanager.service.http.server.templates.route.RequestRejectedTemplate() }
    val webSocketTemplate by lazy { _root_ide_package_.app.filemanager.service.http.server.templates.websocket.WebSocketTemplate() }
}
