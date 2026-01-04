package app.filemanager.service.http.server.templates.websocket

import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

/**
 * 文件列表组件 - 显示文件和文件夹网格
 */
class FileListComponent {
    data class FileItem(
        val name: String,
        val isDirectory: Boolean = true,
        val meta: String? = null
    )

    fun MAIN.render(files: List<FileItem>) {
        div {
            classes = setOf("file-grid-wrap")

            div {
                id = "fileGrid"
                classes = setOf("file-grid")
                attributes["role"] = "region"
                attributes["aria-label"] = "共享文件和文件夹列表"
                attributes["aria-live"] = "polite"
                if (files.isEmpty()) {
                    hidden = true
                }

                files.forEach { file ->
                    div {
                        classes = setOf(
                            "file-card",
                            if (file.isDirectory) "file-card--directory" else "file-card--file",
                            "ripple"
                        )

                        div {
                            classes = setOf("file-card__content")

                            div {
                                classes = setOf("file-card__icon")
                                if (file.isDirectory) {
                                    svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.Folder)
                                } else {
                                    svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.File)
                                }
                            }

                            div {
                                classes = setOf("file-card__text")
                                span {
                                    classes = setOf("file-card__title")
                                    +file.name
                                }
                                span {
                                    classes = setOf("file-card__meta")
                                    +(file.meta ?: "")
                                }
                            }
                        }

                        if (file.isDirectory) {
                            div {
                                classes = setOf("file-card__actions")
                                
                                div {
                                    classes = setOf("menu-container")
                                    button(type = ButtonType.button) {
                                        classes = setOf("file-card__action", "ripple")
                                        attributes["aria-label"] = "更多操作"
                                        svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.MoreVert)
                                    }
                                    div {
                                        classes = setOf("menu-dropdown")
                                        attributes["role"] = "menu"
                                    }
                                }
                            }
                        } else {
                            div {
                                classes = setOf("file-card__actions")
                                
                                div {
                                    classes = setOf("menu-container")
                                    button(type = ButtonType.button) {
                                        classes = setOf("file-card__action", "ripple")
                                        attributes["aria-label"] = "更多操作"
                                        svgIcon(_root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.MoreVert)
                                    }
                                    div {
                                        classes = setOf("menu-dropdown")
                                        attributes["role"] = "menu"
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
