# 任务传输提示文本说明

本文汇总当前文件复制/移动任务在 UI 中展示的提示文本，便于后续统一文案、排查任务状态显示问题，以及给新链路复用相同文案。

说明：
- 当前文档已覆盖 `Local / Device / Share / Network` 相关任务链路里“主要的静态提示文本”和“进度模板”。
- 但它仍不是“所有最终展示字符串的绝对全集”，因为部分失败文案来自异常透传、远端返回消息或动态拼接文本。
- 如果后续要做完全穷举，应再补一份“动态错误来源表”（异常文案、HTTP 响应透传、远端进度消息）。

## 展示原则
- 任务详情主要使用 `Task.result` 展示当前阶段文案，使用 `Task.values["path"]` 展示当前面向用户的目标路径。
- 跨端中转场景优先显示“最终目标路径”，不暴露 `sync-stage` 这类临时中转路径。
- 进度型文案统一使用“百分比 + 分块进度 + 速度 + 剩余时间”的格式。

## 通用文案

### 取消与失败
- `任务已取消`
- `复制失败`
- `创建失败`
- `文件夹创建失败`
- `创建目标文件夹失败`
- `写入失败`
- `读取失败`
- `上传失败`
- `遍历源目录失败`
- `设备离线`

### 目录扫描/准备阶段
- `正在获取需要复制的数据`
- `正在创建文件夹中...`

### 删除准备阶段
- `正在获取需要删除的数据`
- 某些删除流程会临时把待删除路径直接写入结果区，用于提示当前正在整理的删除项。

## 传输阶段文案模板

### 下载类
- 开始提示：
  - `开始下载`
- 进度提示：
  - `下载进度 {percent} ({doneBlocks}/{totalBlocks}), 速度 {speed}, 剩余 {eta}`

适用方向：
- `Network -> Local`
- `Share -> Local`
- `Device -> Local`
- 部分目录级批量下载场景

### 上传类
- 开始提示：
  - `开始上传`
- 进度提示：
  - `上传进度 {percent} ({doneBlocks}/{totalBlocks}), 速度 {speed}, 剩余 {eta}`

适用方向：
- `Local -> Network`
- `Local -> Device`
- 目录级批量上传场景

### 传输类
- 开始提示：
  - `开始传输`
- 进度提示：
  - `传输进度 {percent} ({doneBlocks}/{totalBlocks}), 速度 {speed}, 剩余 {eta}`

适用方向：
- `Device -> Device`
- `Network -> Device` 单文件直通中继
- `Device -> Network` 单文件中转第一阶段（设备到本地临时文件）

## 设备内复制控制文案
- `正在设备内复制`
- `正在请求远端暂停`
- `暂停请求已发送，等待远端就绪`
- `正在请求远端继续`
- `已恢复，等待继续复制`

这些文案用于同设备内远端复制任务的控制链路，不参与 `上传进度` / `下载进度` / `传输进度` 模板。

### 设备内复制控制失败回退
- `远端暂停请求失败`
- `远端继续请求失败`

这两条通常只在控制请求本身失败、且没有更具体远端错误文案可展示时作为兜底文本出现。

## 跨端中转链路的用户可见阶段

### `Network -> Device`
- 单文件优先显示：
  - `开始传输`
  - `传输进度 ...`
- 若协议或目录场景回退到本地中转，则后续可能继续出现设备侧既有文案（例如 `开始上传` / `上传进度 ...`），但路径仍应保持为最终目标路径。

### `Device -> Network`
- 单文件当前显示两段用户可见阶段：
  1. 设备读取到本地临时文件：
     - `开始传输`
     - `传输进度 ...`
  2. 本地临时文件上传到网络端：
     - `开始上传`
     - `上传进度 ...`
- 两段均应显示最终网络目标路径，不显示临时文件路径。

## 按来源模块补充

### Local
- `Local -> Device`
  - `开始上传`
  - `上传进度 ...`
- `Local -> Network`
  - `开始上传`
  - `上传进度 ...`
- 删除准备
  - `正在获取需要删除的数据`

### Device
- `Device -> Local`
  - `开始下载`
  - `下载进度 ...`
- `Device -> Device`
  - `正在设备内复制`
  - `开始传输`
  - `传输进度 ...`
  - 远端暂停/继续相关控制文案
- `Device -> Network`
  - 第一阶段：`开始传输` / `传输进度 ...`
  - 第二阶段：`开始上传` / `上传进度 ...`

### Share
- `Share -> Local`
  - `正在获取需要复制的数据`
  - `正在创建文件夹中...`
  - `开始下载`
  - `下载进度 ...`
- 常见失败兜底
  - `复制失败`
  - `文件夹创建失败`
  - `创建失败`
  - `读取失败`
  - `写入失败`

### Network
- `Network -> Local`
  - `开始下载`
  - `下载进度 ...`
- `Network -> Device`
  - 单文件直通：`开始传输` / `传输进度 ...`
  - 回退中转：后续可能显示 `开始上传` / `上传进度 ...`
- `Local -> Network`
  - `开始上传`
  - `上传进度 ...`
- 目录级 Network 相关链路
  - `创建目标文件夹失败`
  - `遍历源目录失败`
  - `上传失败`
  - `文件夹创建失败`

## 占位符说明
- `{percent}`：已完成字节占总字节百分比，例如 `12.4%`
- `{doneBlocks}` / `{totalBlocks}`：按 `MAX_LENGTH` 分块后的完成块数与总块数
- `{speed}`：瞬时/平均速度，例如 `8.3 MB/s`
- `{eta}`：预计剩余时间，例如 `04:12`

## 当前主要来源代码
- `shared/src/commonMain/kotlin/app/filemanager/ui/state/file/FileState.kt`
- `shared/src/commonMain/kotlin/app/filemanager/service/http/client/PathRouteClient.kt`
- `shared/src/commonMain/kotlin/app/filemanager/data/main/network/Network.kt`
- `shared/src/commonMain/kotlin/app/filemanager/service/http/client/HttpShareRouteClientManager.kt`
- `shared/src/commonMain/kotlin/app/filemanager/service/http/client/ShareNetworkRouteClient.kt`
