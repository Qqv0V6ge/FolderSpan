# AGENTS 指南（service/http）

本文件适用于目录 `app.filemanager.service.http` 及其子目录（client、plugins、templates 等），以及 `serverRouteMain` 下的 `app.filemanager.routes`。用于约束该区域内的代码风格、结构与协作约定。

## 代码风格与命名
- 采用 Kotlin 官方风格，四空格缩进，建议每行 ≤120 列。
- 包名根为 `app.filemanager.service.http`。
- 命名：类型 UpperCamelCase；方法/属性 lowerCamelCase；常量 UPPER_SNAKE_CASE。
- 多平台差异放到对应后缀文件：`*.android.kt`、`*.jvm.kt`、`*.ios.kt`、`*.js.kt`、`*.native.kt`。

## 结构与依赖边界
- 分层约定：
  - `client/`：HTTP/WebSocket 客户端、连接与复用（优先复用 `HttpClientFactory`）。
  - `routes/`（`serverRouteMain/kotlin/app/filemanager/routes`）：服务端路由定义与处理器（Ktor）。
  - `plugins/`：Ktor 插件（如鉴权、协议校验、压缩）。
  - `templates/`：HTTP 返回的 HTML 模板/片段。
- 禁止在本层直接依赖 UI；与 UI 交互通过状态/事件或上层管理器（如 `HttpRouteClientManager`）。
- 公共模型/协议优先放在 `commonMain`，平台特定逻辑放入对应平台后缀文件。

## 协程、并发与资源管理
- 不使用 `GlobalScope`；在组件生命周期内注入/传入 `CoroutineScope`。
- 高并发时使用 `Semaphore`/`Mutex` 控制并发与统计一致性（与现有实现保持一致）。
- 长生命周期/易被 UI 取消的任务，使用 `SupervisorJob` 包装（避免 UI 作用域取消导致中断）。
- 客户端实例尽量复用，避免每次请求都新建 `HttpClient`；按需配置超时与连接池。
- 注意释放 I/O 资源（流、通道、文件句柄）；Ktor `HttpClient` 在应用结束或组件卸载时关闭。

## 协议与中间件
- Protobuf：
  - 客户端请求必须携带 `Content-Type: application/x-protobuf`。
  - 服务端启用并依赖 `ProtobufRequest` 插件校验 Content-Type。
- 鉴权：
  - 需鉴权的路由使用 `AuthRequired` 插件；响应 401，文案和行为与现有实现保持一致。
- 错误处理：
  - 明确区分网络错误、协议错误与业务错误；统一映射到 `HttpStatusCode`。
  - 日志中避免泄露敏感信息（令牌、密钥、绝对路径）。

## 日志与可观测性
- 统一使用 `LogKit`：
  - `LogKit.i`：关键状态/进度（如传输开始/进度/完成）。
  - `LogKit.d`：调试细节（必要时，避免噪声）。
  - `LogKit.e`：错误与异常（附 `throwable`）。
- 传输过程按现有实现输出：百分比、速度、剩余时间；降低打印频率（约 1s 一次）。

## 测试
- 测试目录：`composeApp/src/<target>Test/kotlin`（`commonTest`、`jvmTest` 等）。
- 优先在 `commonTest` 放置纯逻辑测试；涉及 Ktor Test Engine 的路由测试放在 `jvmTest`。
- 使用 `kotlin("test")` 断言；避免测试发起真实网络请求。

## 提交流程与文档
- 提交信息遵循 Conventional Commits（如 `feat(service/http): ...`、`fix(service/http): ...`）。
- 协议/路由行为变更需同步：
  - 更新 `http/linkShare/*.http` 示例与 README/注释。
  - 如 Protobuf 消息结构有变更，需在提交描述中注明影响范围与兼容性策略。

## 接口新增的联动要求（routes → client → Device）
- 在 `routes/` 新增接口时，必须同步完成以下内容：
  - 在 `client/` 或相应管理器中添加同名/等价调用方法（与路由语义一致，参数/返回值映射清晰）。
  - 在 `composeApp/src/commonMain/kotlin/app/filemanager/data/main/Drawer.kt` 的 `Device` 类中，添加对应的业务调用方法，供上层直接使用。
  - 更新 HTTP 示例（`http/linkShare/*.http`）和必要的开发文档。
- 命名建议：
  - 路由：REST 风格（动词用 HTTP Method 表达，路径用资源名），示例：`POST /api/files/{id}/share`。
  - 客户端：`fun shareFile(id: String, ...)`，必要时提供 `suspend` 版本；对 Protobuf 请求体/响应体进行序列化/反序列化封装。
  - Device：`suspend fun shareFile(...)`，内部委托给 client/manager，并处理必要的状态更新与日志。
- 失败处理与日志：
  - 统一返回 `Result<T>` 或抛出受控异常；对网络/协议/业务错误做区分与映射。
  - 使用 `LogKit` 打印关键流程与错误，避免泄露敏感信息。

## 安全
- 禁止提交密钥、私有证书或本地绝对路径；遵循根目录 `SECURITY.md`。
- 令牌只在内存中传递与校验，避免写入日志或持久化。

## 兼容性
- 尽量在 `commonMain` 复用逻辑；平台差异通过 expect/actual 或平台后缀文件隔离。
- 变更并发/缓冲大小等参数时，评估对 Android/JVM/JS/iOS 的影响。


## Protobuf 顶层响应约束（必须遵守）
- Protobuf 响应不得为可空类型。
- 不得向 `respondProtobuf` 传入可空顶层类型（`T` 不能是 `X?`）。
- 在 `Result.isSuccess` 分支，务必使用非空值：
  - 优先使用 `val v = result.getOrThrow()` 再进行 `copy/apply`。
  - 禁止 `getOrNull()?.copy { ... }` 或任何导致静态类型变为 `X?` 的写法。
- 失败场景使用 HTTP 状态码或封装类型 `SerializableResult<T>`，不要通过返回 `null` 表达失败。

原因：`respondProtobuf` 是 reified 泛型，若静态类型被推断为可空（`X?`），kotlinx.serialization 会采用“可空包装”的 Protobuf 编码；而客户端若按非空类型解码（常见），将出现格式不匹配并抛出 `ProtobufDecodingException`（包含 "Fail to get element index" / "Unsupported ... wire type: INVALID(-1)" 等）。

示例（禁止 → 正确）：

// 禁止（顶层可空）
val info = result.getOrNull()?.copy(protocol = FileProtocol.Device)
call.respondProtobuf(info) // T 被推断为 FileInfo?

// 正确（顶层非空）
val info = result.getOrThrow().copy(protocol = FileProtocol.Device)
call.respondProtobuf(info) // T 为 FileInfo

## 提交前自检清单
- 搜索 `respondProtobuf(`，确认所有调用的实参静态类型为非空。
- 避免 `?.` 链导致类型提升为可空；需要时先绑定非空局部变量。
- 失败路径用 `call.respond(HttpStatusCode.* , ...)` 或 `SerializableResult<T>`，不要返回 `null`。

## 序列化与模型约定（与仓库根规范一致）
- 使用 `@Serializable` 的数据类必须为每个字段标注 `@ProtoNumber(tag)`，tag 从 1 递增。
- 新增字段只能追加新 tag，不得修改/重用既有 tag。
- 避免顶层可空类型；表达失败用封装类型或 HTTP 状态码。

## 其他
- HTTP 内容类型固定为 `ContentType.Application.ProtoBuf`，统一通过 `CryptoProtoBuf` 进行加解密。
- 仅在确认类型非空时调用 `call.respondProtobuf`；客户端解码也应与之保持非空类型一致。
