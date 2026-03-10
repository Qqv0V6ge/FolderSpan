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
- 路径 API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginPathWebViewBridgeHandler.kt`
- 文件 API 映射：`composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginFileWebViewBridgeHandler.kt`
- WebView 注册 handler：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/PluginWebViewPage.kt`
- 路径 handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginPathJsBridgeHandler.kt`
- 文件 handler 适配：`composeApp/src/webViewMain/kotlin/app/filemanager/ui/screen/main/pluginwebview/page/PluginFileJsBridgeHandler.kt`
- 现有桥接测试：`composeApp/src/commonTest/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeCodecTest.kt`
- 对外使用说明：`docs/webview-file-bridge.md`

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

## 什么时候要改 `PluginWebViewBridgeModels.kt`

以下情况需要改：

- 现有请求字段不够表达新参数
- 现有响应字段不够表达新结果
- `flowItems` 结构不够表达分段/流式结果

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
- 新方法在 `window.fileManager.path` 或 `window.fileManager.file` 上可调用
- Kotlin 侧 `request.action` 能命中新分支
- 返回值类型与 JS 侧解析函数一致
- 相关 ProtoBuf 字段能正常往返编解码

## 推荐测试文件

当前可以优先补到：

- `composeApp/src/commonTest/kotlin/app/filemanager/ui/screen/main/pluginwebview/PluginWebViewBridgeCodecTest.kt`

如果后续桥接逻辑继续扩展，可以再拆分：

- `PluginPathWebViewBridgeHandlerTest.kt`
- `PluginFileWebViewBridgeHandlerTest.kt`
- `PluginWebViewBridgeScriptTest.kt`
