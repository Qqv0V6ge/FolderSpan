package app.filemanager.service.http.server.templates.websocket

import kotlinx.html.*

/**
 * 汉堡菜单按钮组件 - 用于移动端切换侧边栏
 */
class MenuToggleComponent {
    fun BODY.render() {
        button(type = ButtonType.button) {
            id = "menuToggle"
            classes = setOf("menu-toggle", "ripple")
            attributes["aria-label"] = "打开设备列表"
            attributes["aria-expanded"] = "false"
            span {
                classes = setOf("menu-toggle__icon")
            }
        }
    }
}
