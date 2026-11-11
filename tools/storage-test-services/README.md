# 统一存储协议验证服务

本目录只提供隔离测试服务，不用于生产部署。所有服务通过 Podman 启动，仅将端口发布到远端主机的 127.0.0.1；不需要 SSH 端口转发。

## NFS 和 HTTP 目录

在应用工作树根目录执行：

```bash
podman build -t localhost/folderspan-storage-test:unified-storage tools/storage-test-services
podman run --detach --name folderspan-storage-test --publish 127.0.0.1::2049 --publish 127.0.0.1::20048 --publish 127.0.0.1::8080 localhost/folderspan-storage-test:unified-storage
podman port folderspan-storage-test
```

将实际发布端口设置为 FOLDERSPAN_NFS_TEST_PORT、FOLDERSPAN_NFS_TEST_MOUNT_PORT，并把 HTTP 根地址设置为 FOLDERSPAN_HTTP_TEST_URL。运行：

```bash
./gradlew --no-daemon -PincludeProMain=false :core:jvmTest --tests 'com.folderspan.service.network.nfs.*'
```

Ganesha 使用 MEM 后端，单文件上限 2 MiB，导出 /export（读写）和 /readonly（只读）；覆盖 NFSv3、NFSv4.0、TCP 与 AUTH_SYS。此环境验证协议和导出权限，不代表 POSIX UID/GID 文件权限、Kerberos、NFSv4.1/4.2 或服务端重启恢复已经验收。

## 受控 Nextcloud 和 Seafile

cloud-fixture.py 模拟 Login Flow v2、WebDAV、Seafile 账号/资料库 Token 和临时传输链接，单文件上限 2 MiB。使用上述镜像，以 python3 为 entrypoint，将脚本只读挂载到 /opt/cloud-fixture.py，并发布容器 8081 端口。

将地址设置为 FOLDERSPAN_CLOUD_TEST_URL，运行 CloudProtocolIntegrationTest。该服务验证 HTTP 契约与凭据边界，不代表真实云盘或 OAuth 联调。

真实 Nextcloud 另用官方 nextcloud:stable-apache 镜像启动。通过 occ 为独立测试用户生成临时应用密码后，设置 FOLDERSPAN_NEXTCLOUD_TEST_URL、FOLDERSPAN_NEXTCLOUD_TEST_USER、FOLDERSPAN_NEXTCLOUD_TEST_PASSWORD；同一测试类的 realNextcloudWebdavCrudUsesAnAppPassword 会验证真实 WebDAV CRUD、中文/空格文件名、空文件、1 MiB 内容和取消。密码只放在受限临时配置和进程环境中。

## 两个 Headless Runtime

使用 :app:headlessRuntime:createDistributable -PruntimeWebUi=none 生成应用镜像。在任务专用 Podman 网络中启动两个数据目录独立的 Runtime，以及别名为 cloud-fixture 的受控服务。Runtime 使用不同的临时 /data，设置 JAVA_TOOL_OPTIONS=-Duser.home=/data，只发布 127.0.0.1 的 12043 端口。

headless-smoke.cjs 通过真实登录、二进制 WebSocket 管理协议和 HTTP 文件传输执行检查。配置文件是数组，包含 name 为 a、b、fixture 的条目；a/b 包含 url 和一次性 setup secret，fixture 包含从宿主机访问的 url。配置文件权限必须为 0600，不进入仓库。

```bash
node --max-old-space-size=256 tools/storage-test-services/headless-smoke.cjs /受限临时目录/headless-smoke-config.json
```

检查跨会话授权资源隔离、跨 Runtime 账号隔离、无凭据元数据、Nextcloud/Seafile 的中文文件名与流式 CRUD、账号移除。仅针对本任务创建的隔离 Runtime 执行，脚本会移除其中现有的临时测试账号。

完成后只停止并删除本次创建的容器、其匿名卷和任务网络。不得使用无范围限制的容器或进程清理命令。每次 Gradle 结束后确认本次进程树已退出。

详细结果与未验收范围见 openspec/changes/add-unified-storage-mvp/verification.md。

## 通用内容加密的真实协议验收

`NetworkContentEncryptionAcceptanceTest` 是 opt-in 的桌面 JVM 公共文件访问验收。
它以实际 `Network` 的上传、列表、下载、重命名、删除入口操作受管条目；原始
`StorageProvider` 只用于创建随机隔离目录、预放普通文件、核对远端字节和清理。
每次运行分别使用两个本机连接引用（云盘同时使用两个本机账号引用），不复用解锁状态。
缺少某协议的私有配置时该用例会跳过；跳过不代表真实服务验收通过。

覆盖内容包括首次设置、只读探测不写入、两引用同密码解锁、普通文件共存、完整下载比对、
重命名及删除、错误密码前后远端所有文件与目录一致、锁定后拒绝上传，
以及在首个正进度回调取消上传后核对完整认证修订。进度回调取消是公共入口故障测试，
各提交阶段的细粒度故障注入仍由内容提交单元测试覆盖。

### 真实路径协议服务

`Containerfile.protocols` 安装 Debian 的 vsftpd、OpenSSH、Samba 和 Apache WebDAV。
`run-protocol-services.sh` 仅监听 loopback，在同一容器内共享测试目录；
使用 host network 以验证 FTP 主动模式。容器不挂载宿主机业务目录。

```bash
podman build --memory 768m --cpu-quota 200000 \
  -f tools/storage-test-services/Containerfile.protocols \
  -t localhost/folderspan-encryption-protocols:test tools/storage-test-services
podman run -d --name folderspan-encryption-protocols-UNIQUE \
  --label io.folderspan.task=YOUR-UNIQUE-RUN --network host --memory 768m --cpus 2 \
  --env-file /private/test-run/protocols.env localhost/folderspan-encryption-protocols:test
```

`protocols.env` 应由本次测试随机生成并限制为 `0600`，存放在仓库外的 `0700` 临时目录。
不得复用生产口令。必须设置下列变量：

| 变量 | 内容 |
| --- | --- |
| `FSP_TEST_PASSWORD` | 用户 `acceptance` 的临时服务口令，不含冒号和换行 |
| `FSP_FTP_PORT` | 空闲的 FTP/显式 FTPS 控制端口 |
| `FSP_FTP_PASV_MIN`、`FSP_FTP_PASV_MAX` | 空闲的连续被动端口范围 |
| `FSP_SFTP_PORT` | 空闲的 SFTP 端口 |
| `FSP_SMB_PORT` | 空闲的 SMB 端口，共享名 `test` |
| `FSP_WEBDAV_PORT` | 空闲的 WebDAV 端口 |
| `FSP_TEST_SFTP_AUTHORIZED_KEY` | 可选的测试客户端 SSH 公钥；私钥留在私有配置目录 |

所有端口必须在 `1024..65535`。FTP、SMB 和 WebDAV 使用服务根目录；
SFTP chroot 后使用 `/data`。SSH 公钥置于 root 拥有的运行时文件，保持 StrictModes；
不要通过关闭主机校验使 SFTP 测试通过。FTPS 在启动时生成包含
`127.0.0.1` 和 `localhost` SAN 的临时证书，可从容器的 `/run/ftps.crt` 复制，
导入本次运行专属的 JVM truststore；客户端继续验证证书和端点名称。

只停止和删除本次唯一名称/标签的容器及卷。启动器在任一服务退出后终止本容器内其他服务；
各进程日志位于容器 `/run/*-test.log`，Apache 为 `/run/apache-test.log`。

### 验收配置与命令

`FOLDERSPAN_ENCRYPTION_ACCEPTANCE_CONFIG` 指向仓库外的 `0600` JSON 文件。
顶层键为 `FTP`、`FTPS`、`SFTP`、`SFTP_KEY`、`SMB`、`NFS3`、`NFS4`、
`WebDAV`、`S3`、`GoogleDrive`、`Dropbox`、`Nextcloud`、`Seafile`。
每项包含：

- `config`：序列化的 `NetworkConnectionConfig`，含协议的测试凭据与 extras；不得预置加密引用。
- `root`：允许创建随机测试子目录的根路径；省略时采用 provider 的根位置。
- `serviceVersion`：本次实际服务版本。
- `credential`：云盘使用的序列化 `StorageCredential`。用例会安装两个随机本机账号并在退出时移除。Nextcloud 使用测试实例正式签发的应用密码；不使用网页登录密码代替，以免认证成本污染读写耗时。省略可选的 `expiresAt` 即使用默认有效期，避免将 64 位整数经过 JavaScript 浮点数转换。

```bash
export FOLDERSPAN_ENCRYPTION_ACCEPTANCE_CONFIG=/private/test-run/acceptance-fixtures.json
# FTPS 使用包含本次证书的 truststore；其密码也应通过本次私有环境设置。
export JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=/private/test-run/ftps-truststore -Djavax.net.ssl.trustStorePassword=YOUR-TEST-TRUSTSTORE-PASSWORD"
./gradlew --no-daemon :core:jvmTest \
  --tests 'com.folderspan.service.network.NetworkContentEncryptionAcceptanceTest'
```

仅测试单个协议时使用对应方法名，例如 `NetworkContentEncryptionAcceptanceTest.webDav`。
Google Drive 和 Dropbox 必须使用专门授权的真实测试账号，不能拿模拟服务替代；
没有私有授权时保留未验证状态。Nextcloud 和 Seafile 使用独立实例及测试账号。
S3 兼容服务通过不等于 Amazon S3 所有行为均通过。

本目录原有 `cloud-fixture.py`、`seafile-fixture.py` 属于受控夹具；服务健康检查或原始
FTP/SFTP/WebDAV 传输探针也不能代替受管内容加密验收。桌面 JVM 的这组结果不覆盖
独立 Headless 进程、Web 经 Runtime、Android 或 Apple 平台，需分别记录证据。
现有 NFS MEM 测试后端每文件上限为 2 MiB，大文件性能应使用其他真实路径服务。

### 性能记录准备

至少选择一类真实路径协议（例如 SFTP）及一类真实云盘（例如 Nextcloud）。
明文与加密使用不同随机目录，固定同一组字节；大文件与多小文件各用独立的密码位置，避免大文件历史进入小文件测量。每种至少三个样本，
另外分别测量首次密码解锁和新执行端冷缓存重建。上传与下载都需比对完整内容。

每个样本记录实际服务版本、执行端/提交、文件数与总字节、墙钟耗时、执行进程 CPU 时间、
采样峰值 RSS、临时目录峰值新增空间、远端对象数量及元数据字节增长。
记录采样间隔及内存/空间测量范围；容器、Gradle 和测试 JVM 的资源分别归属，
不把整台主机或整个构建的最大值当成单次传输指标。保留原始 JSON/文本指标于私有临时目录，
汇总时只发布不含凭据的结果。尚未运行的样本必须标为待测。

`NetworkContentEncryptionReadOnlySourceAcceptanceTest` 补充 HTTP 目录和 LinkShare 只读来源。
配置需提供 `SFTP` 加密目标及 `HTTP_SOURCE`（`HttpDirectory` 类型）的实际目录服务。
LinkShare 使用生产 RawHttpServer、RouteDispatcher 和本地文件响应器在 loopback 临时端口运行，
分享本用例临时创建的文件，不使用 MockEngine。测试通过生产 FileStateCopyCoordinator
调用两端公共 copyTo，核对源端拒绝远端直拷的回退契约、目标受管身份和下载内容，
再验证只读源拒绝密码位置初始化及反向上传、源文件保持不变。

性能用例 `NetworkContentEncryptionPerformanceTest` 已准备为 `write` 与 `cold` 两阶段。
设置 `FOLDERSPAN_ENCRYPTION_PERFORMANCE_DIR` 为新建的 `0700` 本任务目录，
并保持 `FOLDERSPAN_ENCRYPTION_ACCEPTANCE_CONFIG` 指向前述私有配置。
每个阶段的 `-Duser.home` 及 XDG 配置/缓存/数据目录都使用该任务目录下的新路径，
保留原 HOME，不改共享用户目录；GRADLE_USER_HOME 可继续使用原 Gradle 缓存。
用例会拒绝性能缓存落到任务目录外。

每批传输默认重复 3 次；可显式设置 `FOLDERSPAN_ENCRYPTION_PERFORMANCE_SAMPLES=1/2/3`，
用例拒绝范围外的值。降低样本数时须记录实际值和原因，不将不同样本数混为同一统计。
该值仅影响 `write` 的传输批次与远端预期文件数，`cold` 仍按独立 JVM 样本执行。

先以 `FOLDERSPAN_ENCRYPTION_PERFORMANCE_PHASE=write` 运行两个性能用例，
生成 SFTP 和 Nextcloud 各自的明文/加密传输样本及私有测试状态。
随后执行三次 `FOLDERSPAN_ENCRYPTION_PERFORMANCE_PHASE=cold`，
分别设置 `FOLDERSPAN_ENCRYPTION_PERFORMANCE_COLD_SAMPLE=0/1/2`，
每次启动全新的 JVM 和 user.home，不能仅改 connectionId；
最后一次可设 `FOLDERSPAN_ENCRYPTION_PERFORMANCE_CLEANUP=1` 删除用例自有远端目录。

```bash
./gradlew --no-daemon --no-configuration-cache :core:jvmTest --rerun \
  --tests 'com.folderspan.service.network.NetworkContentEncryptionPerformanceTest'
```

使用 Test 任务的 `--rerun` 确保环境变量变化后实际执行，避免误把 up-to-date 当成新样本。

低成本请求诊断可改选 `NetworkContentEncryptionPerformanceTest.nextcloudRequestProfile`，
使用同样的私有配置、隔离目录及 `write` 阶段，只测一批 4×4 KiB 的明文/加密上传下载，
成功后清理本次 UUID 根。报告的操作起止时间可关联隔离服务的请求计数；
服务日志仅记录方法、无查询参数的路径、状态、响应字节及耗时，不能记录认证头或密码。
各 JSON 报告记录 50 ms 采样的测试 JVM RSS/暂存空间，CPU 包含同进程采样开销，
不含采样线程结束等待时间；首次解锁与随后首次历史列举分别记录，
冷重建开销可能分布在这两步。远端清单将 `.folderspan-vault` 下非 `.object`
文件计为实测元数据，密文数据对象单独累计。
私有 `*-state.json` 含本次合成内容密码，只用于跨进程测量，不得提交或公开。

### 浏览器经真实 Runtime 的公共 Network 验收

`NetworkContentEncryptionRuntimeAcceptanceBrowserTest` 在 Karma 的真实浏览器中运行生产 `Network`，
经已登录 Runtime 完成每种协议的首次设置、两次独立管理会话、上传/下载字节比对、普通文件共存、
重命名、删除、错误密码只读核对和中断后核对。它不使用模拟服务替代协议或加密实现。
缺少真实夹具或正式云盘授权的方法必须从运行过滤器中排除，并在结果中保留 skipped，不能空返回当作通过。

`storage-content-runtime-acceptance-fixture.cjs` 只提供本任务的私有测试配置。
它监听随机 loopback 端口，要求随机能力地址和 Karma loopback Origin，
只在浏览器内存中提供连接凭据与 Runtime 一次性密钥，不将这些值写到源码、控制台或普通配置。
输出 state、结果和服务配置均须放在同一个权限为 0700 的私有目录，文件权限为 0600。
浏览器下载取证使用夹具创建的普通临时目录，不访问 Runtime 受保护的应用缓存。

```bash
node tools/storage-test-services/storage-content-runtime-acceptance-fixture.cjs \
  /private/acceptance-fixtures.json http://127.0.0.1:12043 \
  /private/runtime.log /private/runtime-browser-fixture-state.json
```

先在隔离 Runtime 中通过正式账号授权入口准备 Nextcloud / Google Drive / Dropbox；
Seafile 使用正式 Token 安装入口。夹具中的 `runtimeAccountId` 仅为已授权账号的公开标识，
不能用任意凭据注入代替上述授权。FTPS 的测试 CA 只加入本任务 Runtime 的信任库，保留证书校验。

从私有 state 的 `url` 设置 `FOLDERSPAN_STORAGE_CONTENT_RUNTIME_FIXTURE_URL`，
并仅选择 `enabledCases` 列出的测试方法：

```text
./gradlew --no-daemon --max-workers=2 -PstorageContentBrowserTest=true \
  :core:jsBrowserTest --rerun \
  --tests 'com.folderspan.service.network.NetworkContentEncryptionRuntimeAcceptanceBrowserTest.<enabled method>'
```

浏览器清理使用完整原始列表，逐项删除本 UUID 子树内文件；每层重新确认目录确实为空后，直接调用目录删除执行空 RMDIR。保留根归属、子路径、符号链接与循环保护，不过滤保留 namespace；任何 false 或异常仍使验收失败，不依赖跨 RPC 的可选空目录删除异常类型。

每次 Runtime 或服务配置改变后重新运行测试。保留私有结果中的 skipped 清单；
服务健康检查、表单截图、模拟 RPC 通过均不能替代真实公共 Network 读写结果。
结束后登出管理会话、断开连接并停止本次启动的夹具进程；只清理任务拥有的随机远端目录和本地输出目录。

### 跨独立密码位置复制、移动与提交失败

本轮 Linux JVM 两个真实服务用例已通过：SFTP 与 Nextcloud 的跨独立密钥复制、生产移动，以及目标对象写入后提交权限失败保留源文件。

`NetworkContentEncryptionCrossLocationAcceptanceTest` 在同一 SFTP 或 Nextcloud 服务中创建两个
独立密码位置，使用公共复制协调器和生产移动任务。权限故障监视器仅监听该用例新建的随机
`cross-vault-.../target/.folderspan-vault`：看到对象实际写入后撤销目录写权限，
核对提交失败时源文件仍在，随后恢复原权限并清理本次目录。
它需要 Linux、rootless Podman、主机 Python 3，以及本任务独占的协议容器和 Nextcloud 数据卷。

先将下面的容器与卷名替换为本次隔离服务的实际名称。配置文件沿用本节的 `0600` 私有 JSON。
在启动 Gradle 前捕获 Podman 的公开 storage 身份；仓库的 Test fork 会隔离 HOME，
故障监视器需要这些显式参数才能找到原服务，不能只去掉 XDG 环境。

```bash
export FOLDERSPAN_ENCRYPTION_ACCEPTANCE_CONFIG=/private/test-run/acceptance-fixtures.json
export FOLDERSPAN_ENCRYPTION_SFTP_FAULT_CONTAINER='fsp-encryption-YOUR_RUN_ID-protocols'
export FOLDERSPAN_ENCRYPTION_NEXTCLOUD_FAULT_VOLUME='fsp-encryption-YOUR_RUN_ID-nextcloud'
export FOLDERSPAN_ENCRYPTION_NEXTCLOUD_FAULT_CONTAINER='fsp-encryption-YOUR_RUN_ID-nextcloud'
export FOLDERSPAN_ENCRYPTION_FAULT_PODMAN_GRAPH_ROOT="$(podman info --format '{{.Store.GraphRoot}}')"
export FOLDERSPAN_ENCRYPTION_FAULT_PODMAN_RUN_ROOT="$(podman info --format '{{.Store.RunRoot}}')"
export FOLDERSPAN_ENCRYPTION_FAULT_PODMAN_DRIVER="$(podman info --format '{{.Store.GraphDriverName}}')"
./gradlew --no-daemon --max-workers=2 \
  -Pkotlin.compiler.execution.strategy=in-process \
  :core:jvmTest --rerun \
  --tests 'com.folderspan.service.network.NetworkContentEncryptionCrossLocationAcceptanceTest'
```

两个方法可分别过滤为 `sftpIndependentPasswordLocations`、
`nextcloudIndependentPasswordLocations`。缺少服务或上述环境会跳过，跳过不代表通过。
权限故障必须实际观察到对象事件；只在准备阶段失败不能作为“提交失败保源”的证据。
Nextcloud 恢复目录权限后仅扫描本次 UUID 根以刷新删除权限缓存；SFTP 故障路径以容器 chroot 为基准。
监视器日志与权限恢复状态只保留在任务私有临时目录，不能对共享或生产服务运行此测试。

### 真实本地磁盘空间耗尽

本轮 Linux JVM 独占 12 MiB tmpfs 的真实 ENOSPC 用例已通过；下述复现命令仍需实际运行，缺少环境导致的跳过不计通过。

`NetworkContentEncryptionDiskSpaceAcceptanceTest.encryptionAndPublicationSurviveActualTmpfsExhaustion`
在独立的 12 MiB tmpfs 中制造真实 ENOSPC，核对加密准备、解密发布、源数据保留、
释放空间后重试和临时文件清理。远端使用测试提供器；这项证据属于本地文件系统故障，
不计入任何真实网络协议的服务验收。

下面命令直接创建私有 user/mount namespace，不依赖仓库外的运行脚本。使用项目要求的 JDK 17。
只有本次新建的 tmpfs 会被填满；Gradle 缓存继续使用原用户目录，Test fork 保留仓库默认的隔离配置。

```bash
(
  set -euo pipefail
  fixture_run=$(mktemp -d /tmp/folderspan-encryption-diskspace-XXXXXXXX)
  mkdir "$fixture_run/tmpfs"
  export FOLDERSPAN_ENCRYPTION_DRIVER_HOME="$HOME"
  export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
  trap 'rmdir "$fixture_run/tmpfs" "$fixture_run" 2>/dev/null || true' EXIT
  unshare -Urm -- bash -s -- "$fixture_run" <<'NAMESPACE'
set -euo pipefail
fixture_run="$1"
mount --make-rprivate /
mount -t tmpfs -o size=12m,mode=700,nr_inodes=4096 \
  folderspan-encryption-diskspace "$fixture_run/tmpfs"
trap 'umount "$fixture_run/tmpfs"' EXIT
mkdir "$fixture_run/tmpfs/case"
export FOLDERSPAN_ENCRYPTION_DISK_SPACE_ROOT="$fixture_run/tmpfs/case"
export LC_ALL=C
./gradlew --no-daemon --max-workers=2 \
  "-Duser.home=$FOLDERSPAN_ENCRYPTION_DRIVER_HOME" \
  "-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -Duser.home=$FOLDERSPAN_ENCRYPTION_DRIVER_HOME" \
  -Pkotlin.compiler.execution.strategy=in-process \
  :core:jvmTest --rerun \
  --tests 'com.folderspan.service.network.NetworkContentEncryptionDiskSpaceAcceptanceTest'
NAMESPACE
)
```

用例要求目录形状为 `/tmp/folderspan-encryption-diskspace-.../tmpfs/case`，
文件系统类型为 tmpfs、容量约 12 MiB 且目录初始为空；其他目录会被拒绝。
缺少 `FOLDERSPAN_ENCRYPTION_DISK_SPACE_ROOT` 时会跳过。
只有实际 ENOSPC、完整内容比对和清理断言全部完成，才可记录本地磁盘空间故障验收通过。

### 移动端实际验证范围

本轮 Android 实际测试已通过 Host 9 例与 Device 2 例，包含固定密码向量及真实文件加解密；这不增加未执行协议在 Android 上的验收范围。iOS 本轮未实测。
