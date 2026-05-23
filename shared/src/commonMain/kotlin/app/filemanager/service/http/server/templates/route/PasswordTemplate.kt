package app.filemanager.service.http.server.templates.route

import app.filemanager.service.http.server.templates.BaseTemplate
import app.filemanager.service.http.server.templates.PageAssets
import app.filemanager.service.http.server.templates.SvgIcon
import app.filemanager.service.http.server.templates.svgIcon
import kotlinx.html.*

/**
 * 密码验证页面模板
 */
class PasswordTemplate : BaseTemplate() {
    /**
     * 生成密码验证页面
     */
    fun render(
        error: String? = null,
        redirectPath: String = "/",
        assets: PageAssets = PageAssets()
    ): HTML.() -> Unit = {
        lang = "zh"
        head {
            applyCommonHead("访问验证", assets)
        }
        body {
            applyBodyClasses()
            renderSkipLink()

            main {
                id = "mainContent"
                classes = setOf("page-container", "page-container--centered")
                attributes["tabindex"] = "-1"

                div {
                    classes = setOf("surface-card", "surface-card--narrow")

                    form {
                        action = "/auth"
                        method = FormMethod.post
                        classes = setOf("form-fields")
                        attributes["aria-labelledby"] = "passwordFormTitle"
                        attributes["aria-describedby"] = "passwordFormDescription"

                        input {
                            type = InputType.hidden
                            name = "redirect"
                            value = redirectPath
                        }

                        div {
                            classes = setOf("text-center")
                            h1 {
                                classes = setOf("form-title")
                                id = "passwordFormTitle"
                                +"访问验证"
                            }
                            p {
                                classes = setOf("form-subtitle")
                                id = "passwordFormDescription"
                                +"此内容需要密码才能访问"
                            }
                        }

                        div {
                            classes = setOf("text-field")
                            label {
                                htmlFor = "passwordInput"
                                classes = setOf("sr-only")
                                +"访问密码"
                            }
                            span {
                                classes = setOf("text-field__icon")
                                svgIcon(SvgIcon.Lock)
                            }
                            input {
                                type = InputType.password
                                name = "pwd"
                                id = "passwordInput"
                                placeholder = "请输入访问密码"
                                classes = setOf("text-field__input")
                                attributes["autocomplete"] = "current-password"
                                attributes["aria-required"] = "true"
                                attributes["aria-describedby"] = buildString {
                                    append("passwordInputHint")
                                    if (error != null) {
                                        append(" passwordError")
                                    }
                                }
                                if (error != null) {
                                    attributes["aria-invalid"] = "true"
                                }
                                required = true
                            }
                        }

                        p {
                            id = "passwordInputHint"
                            classes = setOf("sr-only")
                            +"请输入设备所有者提供的共享密码。密码不会被保存。"
                        }

                        if (error != null) {
                            div {
                                classes = setOf("form-error")
                                id = "passwordError"
                                attributes["role"] = "alert"
                                svgIcon(SvgIcon.Info)
                                +error
                            }
                        }

                        button {
                            type = ButtonType.submit
                            classes = setOf("btn", "btn--primary", "btn--block", "ripple")
                            svgIcon(SvgIcon.ChevronRight)
                            span { +"验证访问" }
                        }
                    }
                }
            }
        }
    }
}
