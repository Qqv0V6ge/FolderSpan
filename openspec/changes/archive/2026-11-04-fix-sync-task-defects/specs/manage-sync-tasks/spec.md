## MODIFIED Requirements

### Requirement: One-way sync task model
Each sync task SHALL represent exactly one direction (`source -> target`).
The system SHALL NOT suggest pairs of opposite-direction tasks as a way to keep two locations in sync.
When saving a task whose source and target overlap the target and source of another task executed by the current device, the system SHALL warn that files can be copied back and forth and SHALL save only after the user confirms.
Locations overlap when they share an endpoint and one path equals or contains the other.

#### Scenario: Configure bidirectional behavior
- **GIVEN** a task syncs `Local:/docs` to `Network N:/backup`
- **WHEN** the user saves a second task that syncs `Network N:/backup` to `Local:/docs`
- **THEN** the system warns that the two tasks can copy files back and forth
- **AND** saves the second task only after the user confirms

#### Scenario: Warn when reverse paths are nested
- **GIVEN** a task syncs `Local:/docs` to `Network N:/backup`
- **WHEN** the user saves a task that syncs `Network N:/backup/2024` to `Local:/docs/archive`
- **THEN** the system shows the same reverse task warning

#### Scenario: Cancel saving after the warning
- **WHEN** the user dismisses the reverse task warning without confirming
- **THEN** the task is not saved and the form keeps the user's input

#### Scenario: Save an unrelated task without warning
- **WHEN** the user saves a task whose source and target do not overlap the target and source of any other task assigned to the current device
- **THEN** the system saves the task without the reverse task warning

## ADDED Requirements

### Requirement: 同步文件变化判断
系统 SHALL 在源条目与目标条目类型不同、文件大小不同，或源文件修改时间比目标文件晚超过 2 秒时，判定该文件已变化，并按冲突策略处理；否则 SHALL 判定为无变化并跳过。任一端修改时间未知且大小相同时，系统 SHALL 判定为无变化。

#### Scenario: 时间精度差异不触发复制
- **GIVEN** 源文件与目标文件大小相同
- **WHEN** 目标端只保存到秒，目标文件的修改时间因此比源文件早 0.8 秒
- **THEN** 系统 SHALL 判定为无变化，不复制该文件

#### Scenario: 源文件修改后复制
- **WHEN** 源文件与目标文件大小相同，源文件的修改时间比目标文件晚 10 秒
- **THEN** 系统 SHALL 判定为已变化，并按冲突策略处理

#### Scenario: 文件大小不同
- **WHEN** 源文件与目标文件大小不同
- **THEN** 系统 SHALL 判定为已变化，不论两端修改时间的先后

### Requirement: 复制后保留修改时间
文件复制成功后，目标端支持设置修改时间时，系统 SHALL 将目标文件的修改时间设为源文件的修改时间。支持范围为本机、SFTP、SMB（iOS 除外），以及支持设置修改时间的 FTP 服务器；WebDAV、S3 和设备端不在范围内。目标端不支持或设置失败时，该文件 SHALL 仍记为复制成功，运行 SHALL 继续。源文件的修改时间未知时，系统 SHALL NOT 设置目标文件的修改时间。

#### Scenario: 复制到 SFTP 后保留修改时间
- **WHEN** 本机文件复制到 SFTP 目标
- **THEN** 目标文件的修改时间 SHALL 等于源文件的修改时间，精度以 SFTP 支持的为准

#### Scenario: 目标端不支持设置修改时间
- **WHEN** 文件复制到 S3 目标
- **THEN** 该文件 SHALL 记为复制成功
- **AND** 源文件没有再修改时，下一次运行 SHALL 判定该文件无变化

#### Scenario: 互为反向的任务不再来回复制
- **GIVEN** 当前设备上有本机目录与 SFTP 目录之间互为反向的两个任务，用户已确认保存
- **WHEN** 两个任务各运行一次后再次运行，期间两端都没有修改文件
- **THEN** 两个任务 SHALL 都不复制任何文件

### Requirement: 运行前连接源端与目标端
每次运行开始扫描前，源端或目标端是未连接的设备或网络盘时，系统 SHALL 尝试连接该端点并最多等待 30 秒。连接失败或超时时，系统 SHALL 将本次运行记录为失败，注明失败的是源端还是目标端以及原因，并 SHALL NOT 修改目标端。

#### Scenario: 定时运行时自动连接源设备
- **GIVEN** 任务的源端是一台已发现但未连接的设备
- **WHEN** 任务到期运行
- **THEN** 系统 SHALL 先连接该设备，连接成功后再扫描源端

#### Scenario: 源设备无法连接
- **WHEN** 源设备在 30 秒内没有连接成功
- **THEN** 本次运行 SHALL 记录为失败，并注明源设备连接失败
- **AND** 目标端 SHALL 保持不变

#### Scenario: 网络盘认证失败
- **WHEN** 目标网络盘因认证失败无法连接
- **THEN** 本次运行 SHALL 记录为失败并说明认证失败，记录中 SHALL NOT 包含密码等凭据

### Requirement: 单个文件的自动重试、超时与并发
系统 SHALL 按任务的重试次数、超时和并发数传输文件。单个文件失败后，系统 SHALL 在本次运行内最多自动重试指定次数；一次尝试连续没有传输进展超过超时时间时，SHALL 视为该次尝试失败；同时传输的文件数 SHALL 不超过并发数。目标文件由失败的尝试新建时，系统 SHALL 在重试前和最终失败时删除这个不完整的文件。重试次数为 0–5，默认 1；超时为 0（不限制）或 30–3600 秒，默认 120 秒；并发数为 1–8，默认 1。

#### Scenario: 重试后成功
- **GIVEN** 任务的重试次数为 1
- **WHEN** 一个文件第一次传输失败，第二次成功
- **THEN** 该文件 SHALL 记为复制成功，本次运行不计入失败

#### Scenario: 重试用尽
- **GIVEN** 任务的重试次数为 1
- **WHEN** 一个文件两次传输都失败
- **THEN** 该文件 SHALL 记为失败，并保留最后一次失败的原因

#### Scenario: 传输停滞超时
- **GIVEN** 任务的超时为 120 秒
- **WHEN** 一个文件的传输连续 120 秒没有进展
- **THEN** 系统 SHALL 停止该次尝试并视为失败，再按剩余的重试次数重试

#### Scenario: 限制同时传输的文件数
- **GIVEN** 任务的并发数为 3
- **WHEN** 一次运行需要传输 10 个文件
- **THEN** 任一时刻同时传输的文件 SHALL 不超过 3 个

#### Scenario: 失败后不留下不完整的文件
- **GIVEN** 目标端原本没有 `video.mp4`
- **WHEN** `video.mp4` 复制到网络盘的过程中失败，且重试也失败
- **THEN** 系统 SHALL 删除目标端不完整的 `video.mp4`
- **AND** 下一次运行 SHALL 把它当作新文件复制，不按冲突处理

#### Scenario: 取消时不再重试
- **WHEN** 用户取消正在运行的任务
- **THEN** 系统 SHALL 停止进行中的传输，SHALL NOT 再重试或开始新的文件

#### Scenario: 已有任务使用默认值
- **WHEN** 系统加载本变更之前创建的任务
- **THEN** 这些任务 SHALL 使用默认的重试次数、超时和并发数

### Requirement: 只重试失败项
用户在一次运行的详情中选择“重试失败项”时，系统 SHALL 只处理该次运行记录的失败条目，并 SHALL 将其记为一次新的运行，触发方式为重试。重试时，系统 SHALL 重新读取两端状态，并按任务当前的过滤规则、Ignore 和冲突策略处理每个条目。该次运行在列出条目之前就已失败，或其失败条目记录不可用时，系统 SHALL 改为运行整个任务，并告知用户。

#### Scenario: 只重试失败的文件
- **GIVEN** 一次运行中 1000 个文件复制成功、2 个文件失败
- **WHEN** 用户在该次运行的详情中选择“重试失败项”
- **THEN** 新运行 SHALL 只处理这 2 个文件
- **AND** 新运行的触发方式 SHALL 显示为重试

#### Scenario: 失败文件已从源端删除
- **WHEN** 重试时某个失败文件在源端已不存在
- **THEN** 该条目 SHALL 记为跳过，并注明源文件已不存在

#### Scenario: 整次运行失败后重试
- **GIVEN** 一次运行因源设备无法连接而失败
- **WHEN** 用户选择重试
- **THEN** 系统 SHALL 运行整个任务，并告知用户将重新同步全部内容

### Requirement: 运行结果分类与传输统计
每次运行 SHALL 分别统计复制、重命名后复制、新建目录、无变化、因冲突跳过和失败的条目数，并记录传输字节数和传输阶段耗时。运行详情 SHALL 显示这些计数、传输字节数和平均传输速度。无变化的条目 SHALL 只计数，不写入明细。失败条目 SHALL 单独保存，最多 10000 条，不占用其余明细的条数上限；其余明细 SHALL 优先保留实际发生的变更。没有变更也没有失败的运行，结果 SHALL 显示为“无变化”。

#### Scenario: 大目录中只有少量变化
- **GIVEN** 源目录有 5000 个文件，其中 3 个是新文件，其余与目标端相同
- **WHEN** 运行完成
- **THEN** 结果 SHALL 显示复制 3、无变化 4997
- **AND** 明细 SHALL 只列出这 3 个复制的文件

#### Scenario: 没有任何变化
- **WHEN** 一次运行没有复制、新建目录或失败的条目
- **THEN** 运行结果和任务的最近结果 SHALL 显示为“无变化”

#### Scenario: 大量失败不会被截断
- **GIVEN** 一次运行有 500 个文件复制成功、300 个文件失败
- **WHEN** 用户查看该次运行
- **THEN** 300 个失败条目 SHALL 全部保存，并都能用于重试失败项

#### Scenario: 失败条目超过上限
- **WHEN** 一次运行有 12000 个文件失败
- **THEN** 运行记录 SHALL 保存 10000 个失败条目，并注明还有 2000 个未保存
- **AND** 对该次运行选择重试失败项时，系统 SHALL 改为运行整个任务，并告知用户

#### Scenario: 显示传输量和速度
- **WHEN** 一次运行在 50 秒的传输阶段内传输了 100 MB
- **THEN** 运行详情 SHALL 显示传输量 100 MB 和平均速度约 2 MB/s

### Requirement: 定时运行互不阻塞
到期的定时任务 SHALL 各自开始运行，一个任务运行时间长 SHALL NOT 推迟其他到期任务的开始。所有触发方式合计 SHALL 最多同时运行 2 个同步任务，超出的运行 SHALL 显示为排队并按触发顺序开始，排队中的运行 SHALL 可以取消。同一任务 SHALL NOT 同时存在两个排队或运行中的运行。

#### Scenario: 长时间运行的任务不阻塞其他任务
- **GIVEN** 任务 A 正在运行，需要较长时间，且没有其他任务在运行
- **WHEN** 任务 B 到期
- **THEN** 任务 B SHALL 立即开始运行，不等待任务 A 结束

#### Scenario: 达到同时运行上限
- **GIVEN** 已有 2 个同步任务正在运行
- **WHEN** 用户手动运行第 3 个任务
- **THEN** 第 3 个任务 SHALL 显示为排队，并在其中一个运行结束后开始

#### Scenario: 取消排队中的运行
- **WHEN** 用户取消一个排队中的运行
- **THEN** 该运行 SHALL 不再开始，并记为已取消

#### Scenario: 排队或运行中再次触发
- **WHEN** 一个排队或运行中的任务再次到期，或被再次手动运行
- **THEN** 系统 SHALL NOT 为该任务创建第二个运行

### Requirement: 同步任务的执行设备
每个同步任务 SHALL 记录执行它的设备及该设备名称。新建或复制的任务 SHALL 由当前设备执行；没有执行设备记录的已有任务 SHALL 在加载时改由当前设备执行。只有执行设备 SHALL 运行该任务，包括手动、定时、重试和自动化工具触发。在其他设备上，系统 SHALL 标明任务由哪台设备执行，并 SHALL 只提供查看、复制、删除和接管操作。

#### Scenario: 新建任务由当前设备执行
- **WHEN** 用户在电脑 A 上新建任务
- **THEN** 任务 SHALL 记录由电脑 A 执行

#### Scenario: 其他设备不运行任务
- **GIVEN** 一个由电脑 A 执行的任务经配置同步出现在手机 B 上
- **WHEN** 该任务在手机 B 上到期
- **THEN** 手机 B SHALL NOT 运行该任务
- **AND** 手机 B 的列表 SHALL 显示该任务由电脑 A 执行，且不提供运行、暂停、恢复和编辑操作

#### Scenario: 批量操作跳过其他设备的任务
- **WHEN** 用户在手机 B 上批量运行、暂停或恢复的任务中包含由电脑 A 执行的任务
- **THEN** 系统 SHALL 只处理由手机 B 执行的任务，并提示跳过的任务数量

#### Scenario: 复制其他设备的任务
- **WHEN** 用户在手机 B 上复制一个由电脑 A 执行的任务
- **THEN** 新任务 SHALL 由手机 B 执行，原任务保持不变

#### Scenario: 已有任务升级后继续运行
- **WHEN** 当前设备加载本变更之前创建、没有执行设备记录的任务
- **THEN** 这些任务 SHALL 由当前设备执行，并保留原有的定时设置

#### Scenario: 通过 Web 管理宿主设备
- **WHEN** 用户在连接到宿主设备 H 的 Web 管理页面中新建任务
- **THEN** 任务 SHALL 记录由宿主设备 H 执行，因为任务中的本机文件是 H 上的文件

### Requirement: 接管其他设备的任务
用户 SHALL 能在当前设备上接管由其他设备执行的任务。接管 SHALL 在创建同步页打开该任务；用户保存后，系统 SHALL 执行与新建任务相同的校验，并确认源路径在当前设备上存在，通过后任务 SHALL 改由当前设备执行。原执行设备收到更新后的任务后 SHALL 停止运行它。用户取消接管时，任务 SHALL 保持不变。

#### Scenario: 接管并保存
- **WHEN** 用户在手机 B 上接管由电脑 A 执行的任务，确认路径后保存
- **THEN** 任务 SHALL 改由手机 B 执行
- **AND** 电脑 A 收到更新后的任务后 SHALL 不再运行它

#### Scenario: 接管时源路径在本机不存在
- **WHEN** 用户接管任务时，任务的源路径在当前设备上不存在
- **THEN** 系统 SHALL 阻止保存，并提示源路径不可用

#### Scenario: 取消接管
- **WHEN** 用户打开接管后没有保存就返回
- **THEN** 任务 SHALL 仍由原设备执行，且配置不变
