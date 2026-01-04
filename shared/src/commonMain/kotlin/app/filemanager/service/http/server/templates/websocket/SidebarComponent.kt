package app.filemanager.service.http.server.templates.websocket

import kotlinx.html.*

private const val DeviceIconSvg =
    "<svg xmlns=\"http://www.w3.org/2000/svg\" height=\"24px\" viewBox=\"0 -960 960 960\" width=\"24px\" fill=\"currentColor\"><path d=\"M400-560ZM160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h640q33 0 56.5 23.5T880-720H160v480h80v80h-80Zm640-80v-320H640v320h160Zm-180 80q-25 0-42.5-17.5T560-220v-360q0-25 17.5-42.5T620-640h200q25 0 42.5 17.5T880-580v360q0 25-17.5 42.5T820-160H620Zm100-300q13 0 21.5-9t8.5-21q0-13-8.5-21.5T720-520q-12 0-21 8.5t-9 21.5q0 12 9 21t21 9ZM340-160l-20-70q-19-17-29.5-40T280-320q0-27 10.5-50t29.5-40l20-70h120l20 70q19 17 29.5 40t10.5 50q0 27-10.5 50T480-230l-20 70H340Zm60-100q26 0 43-17.5t17-42.5q0-25-18-42.5T400-380q-24 0-42 17t-18 43q0 26 17 43t43 17Zm320-140Z\"/></svg>"

/**
 * 侧边栏组件 - 显示设备列表
 */
class SidebarComponent {
    data class Device(
        val id: String,
        val name: String,
        val icon: String,
        val count: Int? = null,
        val isActive: Boolean = false,
        val isSeparator: Boolean = false
    )

    fun FlowContent.render(devices: List<Device>) {
        aside {
            id = "sidebar"
            classes = setOf("nav-drawer")

            div {
                classes = setOf("nav-drawer__header")
                h2 {
                    classes = setOf("nav-drawer__title")
                    +"设备"
                }
            }

            nav {
                classes = setOf("nav-drawer__content")
                attributes["aria-label"] = "设备列表"
                ul {
                    id = "deviceList"
                    classes = setOf("nav-drawer__list")

                    devices.forEach { device ->
                        if (device.isSeparator) {
                            li {
                                attributes["data-role"] = "device-item"
                                attributes["data-type"] = "separator"
                                classes = setOf("nav-drawer__divider")
                                attributes["role"] = "separator"
                            }
                        } else {
                            li {
                                attributes["data-role"] = "device-item"
                                if (device.isActive) {
                                    attributes["data-active"] = "true"
                                }
                                attributes["data-device"] = device.id
                                classes = setOf("nav-drawer__item")

                                span {
                                    classes = setOf("nav-drawer__icon")
                                    attributes["data-part"] = "device-icon"
                                    unsafe { +_root_ide_package_.app.filemanager.service.http.server.templates.websocket.DeviceIconSvg }
                                }
                                span {
                                    classes = setOf("nav-drawer__text")
                                    span {
                                        classes = setOf("nav-drawer__label")
                                        attributes["data-part"] = "device-name"
                                        +device.name
                                    }
                                    device.count?.let { count ->
                                        span {
                                            classes = setOf("nav-drawer__supporting")
                                            +("${count}项")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            div {
                classes = setOf("crypto-panel")
                h3 {
                    id = "cryptoStatus"
                    classes = setOf("crypto-panel__title")
                    +"数据加密"
                }
                p {
                    classes = setOf("crypto-panel__hint")
                    +"密钥仅在本次会话保存，留空即关闭加密"
                }
                div {
                    classes = setOf("crypto-panel__field")
                    label {
                        htmlFor = "cryptoKeyInput"
                        classes = setOf("crypto-panel__label")
                        +"密钥"
                    }
                    input(InputType.password) {
                        id = "cryptoKeyInput"
                        classes = setOf("crypto-panel__input")
                        placeholder = "输入密钥"
                        attributes["autocomplete"] = "off"
                    }
                }
                button {
                    id = "cryptoSaveBtn"
                    classes = setOf("btn", "btn--outlined", "btn--block", "crypto-panel__action")
                    +"保存密钥"
                }
            }
        }
    }
}
