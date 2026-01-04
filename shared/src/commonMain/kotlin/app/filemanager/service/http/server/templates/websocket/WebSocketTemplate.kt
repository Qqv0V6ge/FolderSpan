package app.filemanager.service.http.server.templates.websocket

import kotlinx.html.*

/**
 * WebSocket 简易连接页面
 */
class WebSocketTemplate : app.filemanager.service.http.server.templates.BaseTemplate() {
    private val menuToggle =
        MenuToggleComponent()
    private val sidebar = SidebarComponent()
    private val mainContent =
        MainContentComponent()
    private val fileList =
        FileListComponent()
    private val fab = FabComponent()

    fun render(
        assets: app.filemanager.service.http.server.templates.PageAssets = _root_ide_package_.app.filemanager.service.http.server.templates.PageAssets(),
        clientDeviceId: String? = null,
        clientDeviceName: String? = null
    ): HTML.() -> Unit = {
        val title = "根目录"
        lang = "zh"
        head {
            applyCommonHead(title, assets)
        }
        body {
            applyBodyClasses()
            if (!clientDeviceId.isNullOrBlank()) {
                attributes["data-client-device-id"] = clientDeviceId
            }
            if (!clientDeviceName.isNullOrBlank()) {
                attributes["data-client-device-name"] = clientDeviceName
            }
            renderSkipLink()
            // 汉堡菜单按钮
            with(menuToggle) { render() }

            div {
                classes = setOf("ws-layout")

                // 左侧边栏 - 使用组件渲染（初始为空，等待 WebSocket 填充）
                with(sidebar) {
                    render(emptyList())
                }

                // 主内容区 - 使用组件渲染
                with(mainContent) {
                    render(
                        _root_ide_package_.app.filemanager.service.http.server.templates.websocket.MainContentComponent.ContentData(
                            title = title,
                            breadcrumb = "根目录"
                        )
                    ) {
                        // 文件列表
                        with(fileList) {
                            render(getDefaultFiles())
                        }

                        // 底部操作按钮
                        with(fab) {
                            render(getDefaultFabButtons())
                        }
                    }
                }
            }

            div {
                id = "cryptoNoticeOverlay"
                classes = setOf("modal-overlay", "hidden")
                attributes["aria-hidden"] = "true"
                attributes["role"] = "dialog"
                attributes["aria-modal"] = "true"
                attributes["aria-labelledby"] = "cryptoNoticeTitle"
                div {
                    classes = setOf("modal")
                    h3 {
                        id = "cryptoNoticeTitle"
                        classes = setOf("modal__title")
                        +"安全提示"
                    }
                    p {
                        classes = setOf("text-muted")
                        +"不加密时，传输内容可能被他人看到。"
                    }
                    ul {
                        classes = setOf("notice-list")
                        li { +"文件内容可能被看到" }
                        li { +"文件名与目录可能被看到" }
                        li { +"数据可能被篡改" }
                    }
                    div {
                        classes = setOf("modal-actions")
                        button {
                            id = "cryptoNoticeDismiss"
                            classes = setOf("btn", "btn--outlined")
                            +"我知道了"
                        }
                        button {
                            id = "cryptoNoticeSetup"
                            classes = setOf("btn", "btn--primary")
                            +"设置密钥"
                        }
                    }
                }
            }

            div {
                id = "cryptoPromptOverlay"
                classes = setOf("modal-overlay", "hidden")
                attributes["aria-hidden"] = "true"
                attributes["role"] = "dialog"
                attributes["aria-modal"] = "true"
                attributes["aria-labelledby"] = "cryptoPromptTitle"
                div {
                    classes = setOf("modal")
                    h3 {
                        id = "cryptoPromptTitle"
                        classes = setOf("modal__title")
                        +"访问设备"
                    }
                    p {
                        id = "cryptoPromptHint"
                        classes = setOf("text-muted")
                        +"请输入密钥以解密设备数据"
                    }
                    div {
                        classes = setOf("text-field")
                        input {
                            id = "cryptoPromptInput"
                            type = InputType.password
                            classes = setOf("text-field__input", "text-field__input--plain")
                            placeholder = "输入密钥"
                            attributes["autocomplete"] = "off"
                        }
                    }
                    div {
                        classes = setOf("modal-actions")
                        button {
                            id = "cryptoPromptCancel"
                            classes = setOf("btn", "btn--outlined")
                            +"取消"
                        }
                        button {
                            id = "cryptoPromptConfirm"
                            classes = setOf("btn", "btn--primary")
                            +"确认"
                        }
                    }
                }
            }

            script {
                src = "/static/i18n.js"
            }
            script {
                src = "/static/websocket/wake-lock.js"
            }
            script {
                src = "/static/websocket/websocket-app.js"
                type = "module"
            }
        }
    }

    /**
     * 获取默认文件列表
     */
    private fun getDefaultFiles(): List<app.filemanager.service.http.server.templates.websocket.FileListComponent.FileItem> = emptyList()

    /**
     * 获取默认FAB按钮列表
     */
    private fun getDefaultFabButtons(): List<app.filemanager.service.http.server.templates.websocket.FabComponent.FabButton> = listOf(
        _root_ide_package_.app.filemanager.service.http.server.templates.websocket.FabComponent.FabButton(
            label = "上传文件",
            ariaLabel = "上传文件",
            id = "btnUploadFiles",
            icon = _root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.File
        ),
        _root_ide_package_.app.filemanager.service.http.server.templates.websocket.FabComponent.FabButton(
            label = "上传文件夹",
            ariaLabel = "上传文件夹",
            id = "btnUploadFolder",
            icon = _root_ide_package_.app.filemanager.service.http.server.templates.SvgIcon.Folder
        )
    )
}
