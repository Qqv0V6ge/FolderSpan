package app.filemanager.ui.screen.main.pluginwebview

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 插件 WebView 扩展清单
 *
 * manifest.json 示例:
 * ```json
 * {
 *   "manifest_version": 1,
 *   "id": "550e8400-e29b-41d4-a716-446655440000",
 *   "name": "JSON Viewer",
 *   "version": "1.0.0",
 *   "entry": "index.html",
 *   "description": "A simple JSON viewer",
 *   "icon": "icon.png",
 *   "author": {
 *     "name": "Author",
 *     "email": "author@example.com",
 *     "url": "https://example.com"
 *   },
 *   "category": "viewer",
 *   "tags": ["json", "viewer"],
 *   "homepage_url": "https://github.com/example/json-viewer",
 *   "license": "MIT",
 *   "default_locale": "zh_CN",
 *   "minimum_app_version": "1.0.0",
 *   "permissions": ["/tmp/test/", "/tmp/test/readme.md"],
 *   "host_permissions": ["https://api.example.com/plugin/"],
 *   "optional_permissions": ["https://api.example.com/extra/", "/tmp/secret.txt"],
 *   "content_security_policy": "default-src 'self'"
 * }
 * ```
 */
@Serializable
data class PluginWebViewManifest(
    // ===== 必填字段 =====

    /** manifest 格式版本，当前为 1 */
    @SerialName("manifest_version")
    val manifestVersion: Int,

    /** 插件唯一标识，UUID 格式 */
    val id: String,

    /** 扩展名称，显示在工具箱中 */
    val name: String,

    /** 版本号，如 "1.0.0" */
    val version: String,

    /** 入口页面，如 "index.html" */
    val entry: String,

    // ===== 推荐字段 =====

    /** 扩展简介 */
    val description: String = "",

    /** 工具箱中显示的图标，如 "icon.png" */
    val icon: String? = null,

    /** 作者信息 */
    val author: PluginAuthor? = null,

    /** 分类，用于工具箱内分组展示 */
    val category: PluginCategory = PluginCategory.Other,

    /** 标签，用于搜索和筛选 */
    val tags: List<String> = emptyList(),

    // ===== 可选字段 =====

    /** 扩展主页/仓库链接 */
    @SerialName("homepage_url")
    val homepageUrl: String? = null,

    /** 开源协议 */
    val license: String? = null,

    /** 默认语言 */
    @SerialName("default_locale")
    val defaultLocale: String? = null,

    /** 最低 FileManager 版本要求 */
    @SerialName("minimum_app_version")
    val minimumAppVersion: String? = null,

    /** 默认授予的显式权限规则，支持文件、目录或 URL 前缀 */
    val permissions: List<String> = emptyList(),

    /** 允许访问的显式 URL 前缀白名单，未声明则禁止所有外部请求 */
    @SerialName("host_permissions")
    val hostPermissions: List<String> = emptyList(),

    /** 运行时按需申请的显式权限规则 */
    @SerialName("optional_permissions")
    val optionalPermissions: List<String> = emptyList(),

    /** 内容安全策略 */
    @SerialName("content_security_policy")
    val contentSecurityPolicy: String? = null,
)

@Serializable
data class PluginAuthor(
    val name: String,
    val email: String? = null,
    val url: String? = null,
)

@Serializable
enum class PluginCategory {
    /** 实用工具（编码转换、计算器等） */
    @SerialName("tools")
    Tools,

    /** 文件查看器（JSON、Markdown、图片等） */
    @SerialName("viewer")
    Viewer,

    /** 编辑器类 */
    @SerialName("editor")
    Editor,

    /** 网络相关（API 测试、下载等） */
    @SerialName("network")
    Network,

    /** 开发者工具 */
    @SerialName("developer")
    Developer,

    /** 媒体处理（音视频、图片） */
    @SerialName("media")
    Media,

    /** 其他 */
    @SerialName("other")
    Other,
}
