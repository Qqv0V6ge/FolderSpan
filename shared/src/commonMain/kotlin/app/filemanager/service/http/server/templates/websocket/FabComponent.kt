package app.filemanager.service.http.server.templates.websocket

import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

/**
 * 浮动操作按钮组件 - FAB
 */
class FabComponent {
    data class FabButton(
        val label: String,
        val ariaLabel: String,
        val id: String? = null,
        val icon: app.filemanager.service.http.server.templates.SvgIcon? = null
    )

    fun MAIN.render(buttons: List<FabButton>) {
        div {
            classes = setOf("fab-container")
            buttons.forEach { btn ->
                button(type = ButtonType.button) {
                    btn.id?.let { item ->  id = item }
                    classes = setOf("fab", "ripple")
                    attributes["aria-label"] = btn.ariaLabel
                    btn.icon?.let { item ->  svgIcon(item) }
                    span { +btn.label }
                }
            }
        }
    }
}
