# 可移植同步规则包

`.fsrule` 格式 1 每包只有一条规则。客户端的 `SyncRulePackage` 可离线读写个人免费包。个人包的 SHA-256 用来发现损坏，不能证明发布者身份。界面应提示用户该来源未经市场认证。个人包读取器 `decode` 遇到市场或付费标识时拒绝导入。

## 文件结构

单个无 BOM 的 UTF-8 JSON 对象，整包最多 1,048,576 字节。文件选择器和下载适配器须在读到上限后再读至多 1 字节，超出立即停止。解析器独立检查大小，拒绝无效 UTF-8、孤立代理项、重复键（包括转义后同名的键）、未知或缺失字段、错误类型、超过 8 层嵌套或超过 8,192 个值。根对象为第 0 层。数字采用无冗余前导零的十进制整数。

| 顶层字段 | 格式 1 的个人免费包 |
| --- | --- |
| `format` | 字符串 `fsrule` |
| `version` | 整数 `1` |
| `origin` | 字符串 `personal` |
| `protection` | 字符串 `none` |
| `sha256` | `payload` 原始字节的 SHA-256，64 个小写十六进制字符 |
| `payload` | 下面定义的规则对象 |

摘要从 `payload` 的左花括号到对应的右花括号计算，含两端括号和内部空白，不含外层空白。校验前保持原始字节和字段顺序。重新排列键或改变内部空白后，发送方须重新计算摘要。

## 规则字段

格式 1 的写入方显式输出所有基础字段，包括空数组、空对象、布尔值和默认策略。`groups` 仅在使用分组时写入，未分组个人包的字节和摘要保持不变。用 [照片示例](sync-rule-samples/photo-backup.fsrule) 查看完整 JSON。文本长度按 UTF-16 码元计，单个目录段的上限按 UTF-8 字节计。

| 字段 | 含义与值域 |
| --- | --- |
| `name`、`description` | 非空白名称至多 128，说明至多 4,096 |
| `source`、`targets` | 单个来源与 1 到 64 个互不重复的目标。使用分组时必须与第一组的首来源及完整目标列表一致 |
| `groups` | 可选非空列表。每组由 `sources` 与 `targets` 组成，同组全配对，跨组独立，总计最多 64 条路径 |
| `variables` | 至多 64 个自定义位置，每项包含 `name`、`purpose`、`label`、`description`、`defaultPath`、`overrides`、`connection` |
| `includeSubdirectories`、`includeEmptyDirectories` | 是否递归和保留空目录 |
| `includeRaw`、`filterRaw` | 包含与排除的相对通配模式，各至多 8,192，可用逗号、分号或换行分隔 |
| `useIgnoreFiles`、`ignoreFileNames` | 使用忽略文件时至少选一个客户端支持的名称，只传名称 |
| `mode` | `Update`、`Mirror`、`BackupThenClean`、`Bidirectional` |
| `conflictPolicy`、`bidiConflictPolicy` | 单向为 `Replace`、`Skip`、`Rename`，备份后清理禁止 `Replace`。双向为 `KeepBoth`、`Newer`、`Source`、`Target` |
| `backup` | 是否采用备份任务策略 |
| `recycleEnabled`、`recycleRetentionDays`、`deleteThreshold` | 回收开关，保留 1 到 365 天，删除阈值 1 到 100,000 |
| `scheduleType`、`intervalMinutes` | `Manual`、`Interval`、`Daily`、`Weekly`。间隔 0 到 525,600 分钟，间隔触发时至少 1 分钟 |
| `scheduleTimeMinutes`、`scheduleWeekdays` | 当日第 0 到 1,439 分钟，星期位掩码 0 到 127，周调度须非零 |
| `triggerOnDeviceConnect`、`triggerOnNetworkAvailable` | 设备连接和网络恢复触发开关 |
| `requireWifi`、`requireCharging` | 运行条件开关 |
| `retryCount`、`timeoutSeconds`、`parallelism` | 重试 0 到 5 次，超时为 0 或 30 到 3,600 秒，并行数 1 到 8 |
| `notifyLevel` | `All`、`FailuresAndConfirmations`、`Off` |

内置目录、用途与名称片段使用[统一词表](../core/src/commonMain/kotlin/com/folderspan/sync/rules/SyncRuleVariables.kt)。表达式首段为 `$` 加位置名，后续为安全单段或一个完整的名称片段变量。每条表达式至多 4,096 码元、64 段，字面段至多 255 字节。禁止绝对路径、空段、越界、设备保留名、百分号转义和未知变量。

自定义名称以英文字母起始，只含英文字母、数字、下划线，长度 1 到 64。名称不写 `$`，按忽略大小写检查重复与保留名。`purpose` 为空或内置位置名。`label` 和 `description` 上限分别为 128、1,024。`connection` 指示是否需要选择连接。`defaultPath` 为位置表达式或 `null`。`overrides` 的键限 `windows`、`macos`、`linux`、`android`、`ios`。通用默认值和所有覆盖值一起检查循环。

## 来源和目标的分组

`groups` 中每个来源只含 `location` 和 `subdirectory`，目标是位置表达式列表。以下是[分组示例](sync-rule-samples/folder-groups.fsrule)里的两个组，共 5 条同步路径。

```json
[
  {
    "sources": [
      {"location": "$photos", "subdirectory": "$sourceName"},
      {"location": "$videos", "subdirectory": "年度/旅行"}
    ],
    "targets": ["$backup", "$archives"]
  },
  {
    "sources": [{"location": "$documents", "subdirectory": ""}],
    "targets": ["$downloads/合同"]
  }
]
```

第一组只把相册和录像分别写入两个目标。第二组只把文档写入下载目录下的合同文件夹。单个来源可将 `subdirectory` 留空，多来源必须分开存放。默认值 `$sourceName` 取实际来源文件夹名。自定义值使用安全的相对目录，变量片段只允许 `$sourceName`。目标表达式本身的子目录与上述值按顺序拼接，都会显示在写入位置预览中。

保存前逐项复查目录和权限，拒绝同组重复来源、重复或嵌套的写入路径、来源与写入目录重叠，以及双向或备份后清理跨组改写同一来源。修改任何路径都会使旧预览过期。普通更新支持本地、设备与网络目录。自动备份沿用已连接网络存储的现有可写目录要求。

## 提取和导入边界

制作入口应先确认来源为可读目录。`SyncRuleExtraction.extract` 只从允许字段构造新对象，按路径段优先匹配最具体的已知本机目录。未知位置改为待选变量，设备与连接路径不和本机目录比较。具体文件选择、自动推荐目标和不透明存储引用需先重设。设备与任务标识、凭据、授权、文件字节、运行状态、基线和历史都没有对应的包字段。

重新导出时，已记住的本地用途与系统目录按完整路径段匹配，优先采用最具体的位置。设备名独占一个目录段时会还原成 `$deviceName`。例如已记住备份位置的照片任务可以再次生成 `$backup/$deviceName/Photos`。不会把设备名作为子串从其他文件夹名中删除。导出前核对名称、说明、过滤文本和所有相对路径，手动移除人名等隐私信息。校验拦截绝对路径、常见凭据标记等，无法识别任意自由文本中的所有个人信息。

导入只生成待确认配置。导入器按每组解析出的位置创建关联任务，原有单路径规则仍通过 `SyncRuleExtraction.instantiate` 构造，ID 为 0，默认关闭自动运行。保存时由本机任务服务复查连接、权限和反向任务，分配新 ID 及执行设备。规则包不授予文件权限，不创建目标目录，不改变危险模式首次运行保护。

导入预览可直接修改来源和各目标的相对子目录。即使多个目标共用一个位置，各自的子目录仍可独立修改。留空使用根目录，恢复原值会还原包内表达式。输入必须符合上面的路径规则。来源的子目录可使用 `$deviceName`、`$deviceType`、`$os`、`$osVersion`、`$arch`、`$ruleName`、`$taskName` 和 `$sourceDeviceName`。目标还可使用 `$sourceName` 和 `$targetDeviceName`。配置了忽略文件时，实际来源必须包含这些文件。

子目录改动只用于本次导入。修改会使旧预览失效，保存前按当前表达式重新展开和检查路径。私有位置仍按原规则的摘要隔离，记住的值只包含所选位置。原包、签名、许可和已有任务都保持不变。

任务保存成功后再写入用户明确选择记住的位置。如果偏好存储写入失败，`RuleImportReceipt` 仍返回已创建的任务并标明映射未全部保存。可在变量管理中补设位置，无需再次创建任务。

## 市场免费包

市场免费包的 `origin` 为 `market`，`protection` 为 `none`。顶层另有 `keyId`、`ruleId`、`snapshotId`、`ruleVersion`、`artifactId`、空串 `buyerBinding` 和 `signature`。前五个标识各含 1 到 256 个可打印非空格 ASCII 字符。签名采用 P-256 ECDSA 和 SHA-256，将两个 32 字节大端整数按 IEEE P1363 顺序连接后编码为标准 Base64。

`decodeMarket` 使用安装版本提供的受信公钥验签。将字符串 `FolderSpan/sync-rule-package/v1`、`fsrule`、`1`、`market`、`none` 和上述六个标识值、负载小写摘要逐个写入，每项后加一个 LF，最后直接追加原始负载字节。保留 `buyerBinding` 所占空行。缺失受信密钥、签名错误或出现受保护标识时停止，不降级到个人包。

[市场免费样本](sync-rule-samples/market-free.fsrule) 与[测试公钥](sync-rule-samples/market-free.spki.b64) 配套，公钥为 SPKI DER 标准 Base64。`fixture-market-v1` 仅用于测试，禁止安装为生产受信密钥。

## 跨端样本

[样本目录](sync-rule-samples/) 中的 `photo-backup.fsrule` 从 `$photos` 以更新模式备份到 `$backup/$deviceName/Photos`，每天 02:00。负载摘要为 `db27d37374e903dc2cfa63f1eed08deba0510cdb27736bc732d65dcd21adab14`。服务端同名副本位于 `services/plugin/rpc/internal/syncrule/testdata/`。

[项目资料双盘备份](sync-rule-samples/project-dual-backup.fsrule) 填写了格式 1 的全部 30 个字段，包括 3 个自定义位置及 5 个平台的覆盖值。请准备以下目录。

- 来源默认使用文档目录下的 `Projects`，Android 改用下载目录下的 `Projects`。实际来源中要有 `.gitignore`。
- 选择两个已连接、可写的网络位置。默认子目录分别为 `$deviceName/Projects` 和 `$os/$sourceName`。双目标备份要求两个最终目录都已存在。也可以直接选择最终目录并清空子目录。
- 默认使用单向更新和重命名策略。启用自动运行后，工作日 21:30 或相关设备、网络盘连接时触发，要求接通电源并使用 Wi-Fi 或有线网络。仅在选用了设备位置时，设备连接事件才适用。

这份规则使用每周计划。间隔分钟数仅在间隔模式下使用，双向冲突策略仅用于双向同步，回收和删除阈值设置不会让单向更新主动删除原件。

| 失败样本 | 客户端错误 |
| --- | --- |
| `bad-digest.fsrule` | `Integrity` |
| `unknown-version.fsrule` | `UnsupportedVersion` |
| `duplicate-key.fsrule`、`deep-payload.fsrule` | `InvalidFormat` |
| `bad-variable.fsrule`、`unsafe-path.fsrule` | `Unsafe` |

超限报 `TooLarge`，受保护来源报 `Protected`，无法提取的选择与引用分别报 `UnsupportedSelection` 和 `UnsupportedReference`。错误信息不回显输入内容。
