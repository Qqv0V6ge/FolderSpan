# WebView 文件桥接 ProtoBuf 调用说明

本文档说明 `PluginWebViewPage` 注入的 `window.fileManager` API。页面侧调用 `window.fileManager.device`、`window.fileManager.path`、`window.fileManager.file`、`window.fileManager.theme` 与 `window.fileManager.preferences` 时，业务协议统一使用 ProtoBuf，不再使用 JSON 作为桥接请求/响应格式。

## 概览

页面加载完成后，会自动注入以下对象：

- `window.kmpJsBridge`：ComposeNativeWebview 原始桥接对象
- `window.fileManager`：本项目封装后的桥接入口
- `window.fileManager.device`：设备信息读取封装
- `window.fileManager.path`：`PathUtils` 的 ProtoBuf 调用封装
- `window.fileManager.file`：`FileUtils` 的 ProtoBuf 调用封装
- `window.fileManager.theme`：主题信息读取封装
- `window.fileManager.preferences`：插件私有 preferences 调用封装

判断桥接是否已注入：

```js
if (window.fileManager?.__pluginWebViewInjected) {
  console.log('bridge ready');
}
```

## 权限模型

插件 manifest 当前使用三组权限字段：

- `permissions`
  - 用于声明启动即授予的桥接能力，支持：`network`、`device`、`path`、`file`、`theme`、`preferences`
  - 也用于声明本地路径范围，例如 `/tmp/workspace/`、`C:/Users/Alice/Desktop/`
- `host_permissions`
  - 仅用于声明允许访问的外部 URL 前缀
- `optional_permissions`
  - 仅用于声明运行时按需申请的桥接能力，支持：`network`、`device`、`path`、`file`、`theme`、`preferences`

示例：

```json
{
  "permissions": ["path", "file", "/tmp/workspace/"],
  "host_permissions": ["https://api.example.com/base/"],
  "optional_permissions": ["theme", "preferences", "network"]
}
```

行为说明：

- 调 `window.fileManager.theme.*` 前，需要已授予 `theme` 能力
- 调 `window.fileManager.file.*` 前，需要已授予 `file` 能力
- 外部网络请求前，需要已授予 `network` 能力
- `file` / `path` 除了能力权限，还会继续检查目标路径是否落在 manifest 允许的本地路径范围内
- 外部网络请求既要有 `network` 能力，也要命中 `host_permissions`
- 插件自己的 `data/` 和 `cache/` 目录仍然自动授权，但访问它们前仍需要对应的 `path` 或 `file` 能力
- 工具箱里点击插件时，宿主会先在 Toolbox 层把本次声明的 `optional_permissions` 合并成一份说明弹窗，再进入 WebView，避免弹窗被 WebView 遮挡

## 传输约束

- 业务请求包与响应包都是 ProtoBuf 二进制 `Uint8Array`
- 由于底层 `window.kmpJsBridge.callNative(handler, paramsString, callback)` 只能传字符串
- 注入层会自动把 ProtoBuf 包络为 `pb:<base64>` 再发送给 Kotlin 侧
- `readFile`、`readFileRange`、`readFileChunks` 的业务结果直接返回字节，不再把文件内容包装成 JSON 或业务 Base64
- `writeBase64(...)` 仅保留为兼容辅助方法，推荐优先使用 `writeBytes(...)`

业务代码正常使用 `window.fileManager` 时，无需手动处理 `pb:<base64>` 包络。

## 高层调用

推荐直接使用高层 API：

```js
const appPath = await window.fileManager.path.getAppPath();
const bytes = await window.fileManager.file.readFile(appPath + '/demo.txt');
const text = await window.fileManager.file.readFileText(appPath + '/demo.txt');
```

## 底层 ProtoBuf 调用

如果你需要自己组 ProtoBuf 包，可以直接调用注入层暴露的二进制接口。

### 根级接口

- `window.fileManager.createRequestPacket(action, params): Uint8Array`
- `window.fileManager.invokePacket(handlerName, packet): Promise<Uint8Array>`
- `window.fileManager.decodeBridgeResponse(packet): PluginBridgeResponse`

### 按命名空间接口

- `window.fileManager.device.createRequest(action, params): Uint8Array`
- `window.fileManager.device.call(packet): Promise<Uint8Array>`
- `window.fileManager.device.decodeResponse(packet): PluginBridgeResponse`
- `window.fileManager.path.createRequest(action, params): Uint8Array`
- `window.fileManager.path.call(packet): Promise<Uint8Array>`
- `window.fileManager.path.decodeResponse(packet): PluginBridgeResponse`
- `window.fileManager.file.createRequest(action, params): Uint8Array`
- `window.fileManager.file.call(packet): Promise<Uint8Array>`
- `window.fileManager.file.decodeResponse(packet): PluginBridgeResponse`
- `window.fileManager.preferences.createRequest(action, params): Uint8Array`
- `window.fileManager.preferences.call(packet): Promise<Uint8Array>`
- `window.fileManager.preferences.decodeResponse(packet): PluginBridgeResponse`

示例：

```js
const requestPacket = window.fileManager.path.createRequest('getHomePath');
const responsePacket = await window.fileManager.path.call(requestPacket);
const response = window.fileManager.path.decodeResponse(responsePacket);

if (!response.success) {
  throw new Error(response.error || 'call failed');
}

console.log(response.stringValue);
```

## ProtoBuf 字段

### `PluginBridgeRequest`

- `1 action: string`
- `2 path: string`
- `3 fileName: string`
- `4 file: string`
- `5 oldName: string`
- `6 newName: string`
- `7 start: uint64`
- `8 end: uint64`
- `9 chunkSize: uint64`
- `10 fileSize: uint64`
- `11 data: bytes`
- `12 offset: uint64`
- `13 content: string`
- `14 key: string`
- `15 prefix: string`
- `16 limit: uint64`
- `17 cursor: string`
- `18 boolValue: bool`

### `PluginBridgeResponse`

- `1 success: bool`
- `2 error: string`
- `3 stringValue: string`
- `4 boolValue: bool`
- `5 longValue: uint64/int64`
- `6 bytesValue: bytes`
- `7 fileSimpleInfo: FileSimpleInfo`
- `8 fileSimpleInfoList: FileSimpleInfo[]`
- `9 fileInfo: FileInfo`
- `10 pathInfoList: PathInfo[]`
- `11 stringList: string[]`
- `12 flowItems: PluginBridgeFlowItem[]`
- `13 colorScheme: SerializableColorScheme`
- `14 socketDevice: PluginBridgeSocketDevice`

### `PluginBridgeFlowItem`

- `1 success: bool`
- `2 error: string`
- `3 fileSimpleInfoList: FileSimpleInfo[]`
- `4 chunkIndex: uint64`
- `5 chunkBytes: bytes`

### `PluginBridgeSocketDevice`

- `1 id: string`
- `2 name: string`
- `3 pathSeparator: string`
- `4 host: string`
- `5 port: uint64/int32`
- `6 type: string`
- `7 connectType: string`

## `window.fileManager.device`

### 设备方法

- `getPlatformType(): Promise<'Android' | 'IOS' | 'JVM' | 'JS'>`
- `getSocketDevice(): Promise<{ id: string, name: string, pathSeparator: string, host: string, port: number, type: string, connectType: string }>`

示例：

```js
const platformType = await window.fileManager.device.getPlatformType();
const selfDevice = await window.fileManager.device.getSocketDevice();

console.log(platformType, selfDevice.name, selfDevice.host, selfDevice.port);
```

## `window.fileManager.path`

### 路径方法

- `getFileAndFolder(path): Promise<FileSimpleInfo[]>`
- `getAppPath(): Promise<string>`
- `getHomePath(): Promise<string>`
- `getCachePath(): Promise<string>`
- `getPathSeparator(): Promise<string>`
- `getRootPaths(): Promise<PathInfo[]>`
- `traverse(path): Promise<Array<{ success: boolean, data?: FileSimpleInfo[], error?: string }>>`
- `exists(path): Promise<boolean>`
- `createDirectoryIfNotExists(path): Promise<boolean>`
- `deleteDirectory(path): Promise<boolean>`

示例：

```js
const items = await window.fileManager.path.getFileAndFolder('/tmp');
const exists = await window.fileManager.path.exists('/tmp/demo');
```

## `window.fileManager.file`

### 文件方法

- `getFile(path, fileName?): Promise<FileSimpleInfo>`
- `getFileInfo(path): Promise<FileInfo>`
- `openFile(path): Promise<boolean>`
- `deleteFile(path): Promise<boolean>`
- `totalSpace(path): Promise<number>`
- `freeSpace(path): Promise<number>`
- `createFolder(path): Promise<boolean>`
- `rename(path, oldName, newName): Promise<boolean>`
- `readFile(path): Promise<Uint8Array>`
- `readFileText(path): Promise<string>`
- `readFileRange(path, start, end): Promise<Uint8Array>`
- `readFileChunks(path, chunkSize): Promise<Array<{ success: boolean, data?: { index: number, bytes: Uint8Array, size: number }, error?: string }>>`
- `writeBytes(path, fileSize, data, offset = 0): Promise<boolean>`
- `writeBase64(path, fileSize, dataBase64, offset = 0): Promise<boolean>`
- `writeText(path, text): Promise<boolean>`
- `createFile(path): Promise<boolean>`
- `readFileLines(path): Promise<string[]>`
- `appendToFile(path, content): Promise<boolean>`

### `readFile`

```js
const bytes = await window.fileManager.file.readFile('./README.md');
console.log(bytes instanceof Uint8Array); // true
```

### `readFileRange`

```js
const part = await window.fileManager.file.readFileRange('./README.md', 0, 128);
console.log(part.length);
```

### `readFileChunks`

```js
const chunks = await window.fileManager.file.readFileChunks('./README.md', 1024);
for (const item of chunks) {
  if (item.success) {
    console.log(item.data.index, item.data.bytes.length);
  }
}
```

### `writeBytes`

`data` 支持：

- `Uint8Array`
- `ArrayBuffer`
- `TypedArray`
- `number[]`
- `string`（会按 UTF-8 编码）

```js
await window.fileManager.file.writeBytes(
  './demo.txt',
  5,
  new Uint8Array([72, 101, 108, 108, 111]),
  0
);
```

### `writeText`

```js
await window.fileManager.file.writeText('./demo.txt', 'Hello');
```

## `window.fileManager.theme`

### 主题方法

- `getLightTheme(): Promise<SerializableColorScheme>`
- `getDarkTheme(): Promise<SerializableColorScheme>`
- `getCurrentTheme(): Promise<SerializableColorScheme>`
- `getCurrentThemeMode(): Promise<'light' | 'dark'>`

## `window.fileManager.preferences`

### 首选项方法

- `getString(key, defaultValue?): Promise<string | null>`
- `putString(key, value): Promise<boolean>`
- `getBoolean(key, defaultValue?): Promise<boolean | null>`
- `putBoolean(key, value): Promise<boolean>`
- `getLong(key, defaultValue?): Promise<number | null>`
- `putLong(key, value): Promise<boolean>`
- `getDouble(key, defaultValue?): Promise<number | null>`
- `putDouble(key, value): Promise<boolean>`
- `contains(key): Promise<boolean>`
- `remove(key): Promise<boolean>`
- `keys(options?): Promise<{ keys: string[], nextCursor: string | null }>`
- `removeByPrefix(prefix): Promise<number>`
- `clear(): Promise<number>`

### `getString`

```js
const theme = await window.fileManager.preferences.getString('prefs.theme', 'light');
```

### `putBoolean`

```js
await window.fileManager.preferences.putBoolean('prefs.enabled', true);
```

### `keys`

```js
const page = await window.fileManager.preferences.keys({
  prefix: 'prefs.ui.',
  limit: 20,
  cursor: null
});

console.log(page.keys, page.nextCursor);
```

### 类型与分页约束

- `key` 必须是非空字符串
- `getXxx(...)` 在 key 缺失且未传 `defaultValue` 时返回 `null`
- key 存在但类型不匹配时，Promise 会 reject
- `putLong(...)` 仅接受 JS safe integer
- `putDouble(...)` 仅接受有限数字
- `keys(...)` 的 `limit` 当前限制为 `1..1000`
- `removeByPrefix(prefix)` 的 `prefix` 必须非空

## 编码辅助

注入层还提供以下字节辅助方法：

- `window.fileManager.file.bytesToBase64(bytes): string`
- `window.fileManager.file.base64ToBytes(base64): Uint8Array`
- `window.fileManager.file.encodeTextToBase64(text): string`
- `window.fileManager.file.decodeBase64ToText(base64): string`

## Handler 对照

### `path`

- `getFileAndFolder`
- `getAppPath`
- `getHomePath`
- `getCachePath`
- `getPathSeparator`
- `getRootPaths`
- `traverse`
- `exists`
- `createDirectoryIfNotExists`
- `deleteDirectory`

### `file`

- `getFile`
- `getFileInfo`
- `openFile`
- `deleteFile`
- `totalSpace`
- `freeSpace`
- `createFolder`
- `rename`
- `readFile`
- `readFileRange`
- `readFileChunks`
- `writeBytes`
- `createFile`
- `readFileLines`
- `appendToFile`

### `theme`

- `getLightTheme`
- `getDarkTheme`
- `getCurrentTheme`
- `getCurrentThemeMode`

### `preferences`

- `getString`
- `putString`
- `getBoolean`
- `putBoolean`
- `getLong`
- `putLong`
- `getDouble`
- `putDouble`
- `contains`
- `remove`
- `keys`
- `removeByPrefix`
- `clear`
