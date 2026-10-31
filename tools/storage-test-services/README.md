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
