# Plugin WebView 交互 API 扩展说明

本文档面向维护者，说明后续给 `window.fileManager` 新增交互 API 时，需要改哪些文件、按什么顺序改。

## 当前桥接分层

当前 `Plugin WebView` 桥接分为 4 层：

1. `shared/src/commonMain/kotlin/app/filemanager/utils/PathUtils.kt`
2. `shared/src/commonMain/kotlin/app/filemanager/utils/FileUtils.kt`
3. `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/`
4. `composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/`

职责分别是：

- `PathUtils` / `FileUtils`：真实业务能力
- `Plugin*WebViewBridgeHandler.kt`：把 WebView action 映射到 Kotlin 方法
- `PluginWebViewBridgeModels.kt` / `PluginWebViewBridgeCodec.kt`：ProtoBuf 模型与编解码
- `PluginWebViewBridgeScript.kt`：注入浏览器的 `window.fileManager.*` API
- `Plugin*JsBridgeHandler.kt`：把 WebView 的字符串消息转给 Kotlin bridge

## 文件对照

- 路由入口：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridge.kt`
- 请求/响应模型：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeModels.kt`
- ProtoBuf 包络与编解码：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeCodec.kt`
- 浏览器脚本注入：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeScript.kt`
- 设备 API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginDeviceWebViewBridgeHandler.kt`
- 路径 API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginPathWebViewBridgeHandler.kt`
- 文件 API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginFileWebViewBridgeHandler.kt`
- 主题 API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginThemeWebViewBridgeHandler.kt`
- Preferences API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginPreferencesWebViewBridgeHandler.kt`
- WebView 注册 handler：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/PluginWebViewPage.kt`
- 设备 handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginDeviceJsBridgeHandler.kt`
- 路径 handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginPathJsBridgeHandler.kt`
- 文件 handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginFileJsBridgeHandler.kt`
- 主题 handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginThemeJsBridgeHandler.kt`
- Preferences handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginPreferencesJsBridgeHandler.kt`
- 内置测试页：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewTestPage.kt`
- 现有桥接测试：`composeApp/src/commonTest/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeCodecTest.kt`
- 对外使用说明：`docs/webview-file-bridge.md`

## Plugin WebView 权限模型

- `permissions`
  - 启动即授予的 bridge 能力或本地路径范围
  - bridge 能力标识：`network`、`device`、`path`、`file`、`theme`、`preferences`
- `host_permissions`
  - 外部网络 URL 前缀白名单
- `optional_permissions`
  - 仅用于运行时按需申请 bridge 能力，不再接受路径或 URL 前缀

当前维护规则：

- 新增 `window.fileManager.<namespace>` 时，要明确它对应哪个 bridge capability
- `path` / `file` 这类会触碰本地资源的命名空间，除了 capability 校验，还要保留路径范围校验
- `theme` / `device` / `preferences` 这类不触碰外部资源的命名空间，只做 capability 校验
- 外部网络先看 `network` capability，再看 `host_permissions`

## Plugin WebView 网络拦截说明

当前 `PluginWebViewPage.kt` 已启用“默认禁止外部请求”的网络拦截，分为两层：

- 主框架导航拦截：由 Kotlin `RequestInterceptor` 统一判断 URL 是否允许加载
- 浏览器启动前注入脚本：在页面执行前封锁 `fetch`、`XMLHttpRequest`、`WebSocket`、`EventSource`、`sendBeacon`、`window.open`、`location.assign/replace` 以及常见资源标签的外链赋值

当前平台行为：

- Android：
  - 主框架导航由 Kotlin `RequestInterceptor` 拦截
  - 子资源请求由原生 `WebViewClient.shouldInterceptRequest(...)` 拦截
  - 启动前脚本通过 `androidx.webkit` 的 document-start 注入
- iOS：
  - 主框架导航由 `WKNavigationDelegate` + Kotlin `RequestInterceptor` 拦截
  - 启动前脚本通过 `WKUserScript(atDocumentStart)` 注入
- Desktop：
  - 当前 `composewebview` / `wrywebview` 后端仍然只提供主框架导航回调
  - 子资源与 JS 主动联网依赖启动前脚本和 CSP 注入进行封锁

当前默认策略：

- 允许：`file:`、`about:`、`data:`、`blob:`
- 拒绝：`http:`、`https:`、`ws:`、`wss:`、`ftp:` 以及其他未知 scheme
- 白名单：`PluginWebViewManifest.hostPermissions`

## 场景一：给 `window.fileManager.path` 新增方法

如果要新增 `window.fileManager.path.xxx()`：

1. 先确认能力是否应该放在 `shared/src/commonMain/kotlin/app/filemanager/utils/PathUtils.kt`
2. 在 `PluginPathWebViewBridgeHandler.kt` 的 `when (request.action)` 中新增分支
3. 在 `PluginWebViewBridgeScript.kt` 的 `path` 命名空间下新增同名 JS 方法
4. 如果入参或返回值超出现有字段，补充 `PluginWebViewBridgeModels.kt`
5. 如果新增了 ProtoBuf 字段，同时更新 `PluginWebViewBridgeScript.kt` 中的编码/解码逻辑
6. 补充测试和文档

### 示例流程

假设新增 `window.fileManager.path.normalize(path)`：

- `PathUtils.kt`：新增 `normalize(path)`
- `PluginPathWebViewBridgeHandler.kt`：新增 `"normalize" -> stringResponse(...)`
- `PluginWebViewBridgeScript.kt`：新增

```js
path.normalize = function (path) {
    return this.invoke('normalize', { path: path }).then(function (response) {
        return requireString(response, 'normalize');
    });
};
```

如果只复用已有字段 `path` 和 `stringValue`，则不需要改 `PluginWebViewBridgeModels.kt`。

## 场景二：给 `window.fileManager.file` 新增方法

如果要新增 `window.fileManager.file.xxx()`：

1. 先确认能力是否应该放在 `shared/src/commonMain/kotlin/app/filemanager/utils/FileUtils.kt`
2. 在 `PluginFileWebViewBridgeHandler.kt` 的 `when (request.action)` 中新增分支
3. 在 `PluginWebViewBridgeScript.kt` 的 `file` 命名空间下新增 JS 方法
4. 如果新增请求参数或响应结构，更新 `PluginWebViewBridgeModels.kt`
5. 如果新增 ProtoBuf 字段，必须同步更新 `PluginWebViewBridgeScript.kt` 的编码/解码
6. 补充测试和文档

### 常见返回类型对应

- 返回字符串：用 `stringResponse(...)` + JS 侧 `requireString(...)`
- 返回布尔：用 `booleanResponse(...)` + JS 侧 `requireBoolean(...)`
- 返回长整型：用 `longResponse(...)` + JS 侧 `requireLong(...)`
- 返回字节：用 `bytesResponse(...)` + JS 侧 `requireBytes(...)`
- 返回主题对象：新增 `SerializableColorScheme` 响应字段 + JS 侧 `requireColorScheme(...)`
- 返回列表或复杂对象：优先复用 `PluginBridgeResponse` 现有字段，不够再加新字段

## 场景三：新增一个新的命名空间

如果不是加到 `path` / `file`，而是想新增例如 `window.fileManager.device`，需要多改几处：

1. `PluginWebViewBridge.kt`
   - 新增 handler 常量
   - 在 `executePluginBridgeCall(...)` 里新增分发分支
2. `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/`
   - 新增对应的 `PluginDeviceWebViewBridgeHandler.kt`
3. `PluginWebViewBridgeScript.kt`
   - 新增 handler 名称常量
   - 新增 `createNamespace(...)` 的实例对象
   - 挂到 `window.fileManager.device`
4. `composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/`
   - 新增 `PluginDeviceJsBridgeHandler.kt`
5. `PluginWebViewPage.kt`
   - 把新的 `PluginDeviceJsBridgeHandler` 注册到 `jsBridge`

只有改了上面的路由、脚本注入、页面注册三个位置，新命名空间才能真正从浏览器访问到。

## 场景四：新增 `window.fileManager.theme` 命名空间

如果要给插件页暴露主题能力，推荐新增 `window.fileManager.theme`，并先提供这 4 个只读方法：

- `getLightTheme(): Promise<SerializableColorScheme>`
- `getDarkTheme(): Promise<SerializableColorScheme>`
- `getCurrentTheme(): Promise<SerializableColorScheme>`
- `getCurrentThemeMode(): Promise<'light' | 'dark'>`

推荐改动点：

1. `PluginWebViewBridge.kt`
   - 新增 `PLUGIN_THEME_HANDLER = "theme"`
   - 在 `executePluginBridgeCall(...)` 中加入 `theme` 分发
2. `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/`
   - 新增 `PluginThemeWebViewBridgeHandler.kt`
   - `getLightTheme` 返回浅色主题
   - `getDarkTheme` 返回深色主题
   - `getCurrentTheme` 根据当前实际生效主题返回浅色或深色主题
   - `getCurrentThemeMode` 返回当前实际模式字符串 `light` 或 `dark`
3. `PluginWebViewBridgeModels.kt`
   - 如果直接复用 `shared/src/commonMain/kotlin/app/filemanager/service/data/HttpRequests.kt` 里的 `SerializableColorScheme`，可在 `PluginBridgeResponse` 追加例如 `@ProtoNumber(13) val colorScheme: SerializableColorScheme? = null`
   - `getCurrentThemeMode()` 可以继续复用 `stringValue`
4. `PluginWebViewBridgeScript.kt`
   - 新增 `THEME_HANDLER`
   - 新增 `theme = createNamespace(THEME_HANDLER)`
   - 挂到 `window.fileManager.theme`
   - 新增 `requireColorScheme(...)`（或等价解析函数），供前三个方法读取颜色方案
5. `composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/`
   - 新增 `PluginThemeJsBridgeHandler.kt`
6. `PluginWebViewPage.kt`
   - 注册 `PluginThemeJsBridgeHandler`

约束建议：

- `getCurrentThemeMode()` 返回“当前实际生效模式”，只返回 `light` / `dark`，不要直接把设置值 `ThemeMode.System` 暴露给 Web 侧
- 这 4 个方法建议分开返回；如果后续需要一次性返回 light/dark/当前模式，再单独新增 DTO，兼容性会更稳

### 示例脚本接口

```js
theme.getCurrentThemeMode = function () {
    return this.invoke('getCurrentThemeMode').then(function (response) {
        var value = requireString(response, 'getCurrentThemeMode');
        if (value !== 'light' && value !== 'dark') {
            throw new Error('getCurrentThemeMode 返回了无效主题模式');
        }
        return value;
    });
};
```

## 什么时候要改 `PluginWebViewBridgeModels.kt`

以下情况需要改：

- 现有请求字段不够表达新参数
- 现有响应字段不够表达新结果
- `flowItems` 结构不够表达分段/流式结果
- 例如新增 `theme` 命名空间后，需要为 `SerializableColorScheme` 追加专门的响应字段

修改要求：

- 新字段必须追加新的 `@ProtoNumber(...)`
- 不要复用已有编号
- 不要随意改已有字段编号或语义

这是为了避免破坏现有 ProtoBuf 兼容性。

## 什么时候要改 `PluginWebViewBridgeScript.kt`

几乎所有新增 API 都要改这个文件，因为这里负责：

- 浏览器侧请求包编码
- 浏览器侧响应包解码
- `window.fileManager.path.*`
- `window.fileManager.file.*`
- 新增主题时的 `window.fileManager.theme.*`
- 顶层导出 `window.fileManager`

如果你只改 Kotlin，不改这个文件，浏览器拿不到新 API。

## 编码约束

当前实现是：

- 业务层：ProtoBuf
- 底层桥：字符串消息
- 包络格式：`pb:<base64>`

因此：

- 业务字段里可以用 `bytes`
- 但底层 `kmpJsBridge.callNative(...)` 仍然走字符串
- 不要把业务层重新退回 JSON

## 建议的新增顺序

建议按这个顺序改，最不容易漏：

1. 先改 `PathUtils.kt` / `FileUtils.kt`
2. 再改 `Plugin*WebViewBridgeHandler.kt`
3. 再改 `PluginWebViewBridgeModels.kt`（如果需要）
4. 再改 `PluginWebViewBridgeScript.kt`
5. 再补测试
6. 最后更新 `docs/webview-file-bridge.md`

## 最小回归检查

至少检查以下几点：

- 浏览器侧能看到 `window.fileManager`
- 新方法在 `window.fileManager.path`、`window.fileManager.file` 或 `window.fileManager.theme` 上可调用
- Kotlin 侧 `request.action` 能命中新分支
- 返回值类型与 JS 侧解析函数一致
- 如果是 `theme.getCurrentThemeMode()`，返回值严格为 `light` 或 `dark`
- 相关 ProtoBuf 字段能正常往返编解码
- 内置 HTML 测试页里，`theme` 四个方法与 `path/file` 命名空间都可调用
- 内置 HTML 测试页里的“访问拦截”由 Kotlin `RequestInterceptor` 回调

## 推荐测试文件

当前可以优先补到：

- `composeApp/src/commonTest/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeCodecTest.kt`

如果后续桥接逻辑继续扩展，可以再拆分：

- `PluginPathWebViewBridgeHandlerTest.kt`
- `PluginFileWebViewBridgeHandlerTest.kt`
- `PluginWebViewBridgeScriptTest.kt`
- `PluginPreferencesStoreTest.kt`

## 场景五：新增 `window.fileManager.preferences` 命名空间

如果要给插件页暴露“首选项/设置”能力，推荐新增 `window.fileManager.preferences`，而不是继续塞进 `file` / `path`。

推荐原因：

- 语义是“插件私有配置”，不是文件系统操作
- typed getter / setter 更稳定，插件不用自己约定文件格式
- 更容易统一限制 key、分页和类型错误语义

当前实现约定：

- 存储目录：`plugin/<pluginId>/data/preferences/`
- 持久化文件：`plugin/<pluginId>/data/preferences/preferences.pb`
- 底层实现：append-only journal + 内存快照
- 继续受插件 `data + cache` 总配额限制

### 首版推荐暴露的方法

- `getString(key, defaultValue?)`
- `putString(key, value)`
- `getBoolean(key, defaultValue?)`
- `putBoolean(key, value)`
- `getLong(key, defaultValue?)`
- `putLong(key, value)`
- `getDouble(key, defaultValue?)`
- `putDouble(key, value)`
- `contains(key)`
- `remove(key)`
- `keys({ prefix?, limit?, cursor? })`
- `removeByPrefix(prefix)`
- `clear()`

### 推荐改动点

1. `PluginWebViewBridge.kt`
   - 新增 `PLUGIN_PREFERENCES_HANDLER = "preferences"`
   - 在 `executePluginBridgeCall(...)` 中加入 `preferences` 分发
2. `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/`
   - 新增 `PluginPreferencesStore.kt`
   - 新增 `PluginPreferencesWebViewBridgeHandler.kt`
3. `PluginWebViewBridgeModels.kt`
   - 为 request 追加 `key`、`prefix`、`limit`、`cursor`、`boolValue`
   - `long` / `double` 继续通过字符串字段穿桥，避免扩展浏览器侧数值 ProtoBuf 解码
4. `PluginWebViewBridgeScript.kt`
   - 新增 `PREFERENCES_HANDLER`
   - 新增 `preferences = createNamespace(PREFERENCES_HANDLER)`
   - 挂到 `window.fileManager.preferences`
   - 新增 JS 侧 typed helper 与 safe integer / finite number 校验
5. `composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/`
   - 新增 `PluginPreferencesJsBridgeHandler.kt`
6. `PluginWebViewPage.kt`
   - 注册 `PluginPreferencesJsBridgeHandler`

### 行为约束

- `key` 必须是非空字符串，UTF-8 最大 `1024` 字节
- `getXxx(...)`
  - key 存在且类型匹配时返回对应值
  - key 不存在时返回 `defaultValue`；若未传则返回 `null`
  - key 存在但类型不匹配时，宿主直接返回错误
- `keys(...)`
  - `prefix` 为空时表示列举全部 key
  - `cursor` 表示“上一页最后一个 key”
  - `limit` 当前限制为 `1..1000`
  - 返回结构为 `{ keys, nextCursor }`
- `removeByPrefix(prefix)` 要求 `prefix` 非空；清空全部应使用 `clear()`
- `putLong(...)` 在浏览器侧只接受 safe integer
- `putDouble(...)` 在浏览器侧只接受有限数字

### 示例脚本接口

```js
preferences.getString = function (key, defaultValue) {
    return this.invoke('getString', { key: key }).then(function (response) {
        if (typeof response.stringValue === 'string') {
            return response.stringValue;
        }
        return defaultValue !== undefined ? defaultValue : null;
    });
};

preferences.putBoolean = function (key, value) {
    return this.invoke('putBoolean', { key: key, boolValue: !!value }).then(function (response) {
        return requireBoolean(response, 'putBoolean');
    });
};

preferences.keys = function (options) {
    var payload = {};
    var normalized = options || {};
    if (typeof normalized.prefix === 'string') {
        payload.prefix = normalized.prefix;
    }
    if (normalized.limit !== undefined && normalized.limit !== null) {
        payload.limit = normalizeInteger(normalized.limit, 'limit');
    }
    if (typeof normalized.cursor === 'string' && normalized.cursor.length > 0) {
        payload.cursor = normalized.cursor;
    }
    return this.invoke('keys', payload).then(function (response) {
        return {
            keys: response.stringList || [],
            nextCursor: typeof response.stringValue === 'string' ? response.stringValue : null
        };
    });
};
```
