# 插件签名与升级身份

开发工具 0.1.0 的全部正式构建必须签名，SDK 仍为 0.1.0，业务 API 仍为 1。插件 `id` 标识插件，签名公钥标识发布者；首次有效安装绑定两者。同 ID 升级必须使用原签名私钥并提高 SemVer。签名不能证明首次下载来源可信。

## 作者操作

首次发布前执行一次：

```bash
npx --no-install folderspan sign-keygen author.fsplugin-signing-key
npm run build
```

项目模板配置 `"signing": {"keyFile": "author.fsplugin-signing-key"}`。`folderspan build --signing-key /abs/author.fsplugin-signing-key` 覆盖配置，对应 `buildProject(directory, {signingKey})`。相对路径以项目目录为基准。缺少文件或配置时正式构建失败，不自动创建身份；开发配对不读取签名私钥。

`sign-keygen` 独占创建权限为 `0600` 的文件，拒绝覆盖及非 `.fsplugin-signing-key` 后缀。JSON 的固定字段为 `format`（`folderspan-plugin-signing-key-v1`）、`algorithm`（`ECDSA-P256-SHA256`）、`publicKey`（SPKI DER）和 `privateKey`（PKCS#8 DER），二进制字段使用规范 Base64。读取时校验曲线、公私钥匹配和签名证明。私钥只交给作者构建环境，安全备份，升级继续使用同一文件；本版本不支持密钥轮换。

配置路径、CLI 路径、专用后缀和已知私钥格式均排除出输入捕获、代码导入、源码映射及资源。分发的源码项目模板不包含私钥，`.gitignore` 排除专用后缀。改用其他文件名时作者仍须将该路径加入自己的忽略规则。

## 包协议

全部正式加密模式（`none`、`embedded-key`、`external-key`）先签名完整文件集合，再 ZIP 打包及可选 AES-GCM 加密。解密后的 ZIP 根目录有保留文件 `signature.json`，最多 4096 字节，固定字段如下：

| 字段 | 值 |
| --- | --- |
| `format` | `folderspan-plugin-signature-v1` |
| `algorithm` | `ECDSA-P256-SHA256` |
| `publicKey` | 规范 Base64 的 91 字节 P-256 SPKI DER |
| `signature` | 规范 Base64 的 64 字节 `r || s`，每个整数固定 32 字节 |

公钥采用命名曲线 `prime256v1`，未压缩点；SPKI 固定前缀为 `3059301306072a8648ce3d020106082a8648ce3d030107034200`，随后为 65 字节 `04 || x || y`。拒绝其他编码、算法、未知字段及无效公钥，点有效性由平台密码提供方校验。

签名输入直接串联下列字节，不加文本分隔符：

1. UTF-8 协议域 `FolderSpan/plugin-signature/v1`，随后一个 NUL 字节。
2. 91 字节公钥 DER。
3. 4 字节无符号大端文件数量。
4. 按路径 UTF-8 **无符号字节**排序的每个文件记录：4 字节大端路径字节长度、路径字节、8 字节大端文件长度、32 字节文件内容 SHA-256。

只排除根目录的 `signature.json` 自身；清单、代码和全部资源均参与签名。新增、删除或修改任意文件均使验签失败。空文件也参与记录。ZIP 目录条目不是文件记录，仍接受现有安全检查。签名文件计入 512 条目和 32 MiB 解压总量限制；标准包最多包含 509 个资源文件。

Node 使用原生 Crypto 的 IEEE-P1363 编码；Android/Desktop 使用 JCA，iOS 使用 Security，JS/Wasm 使用 WebCrypto。JCA/iOS 的 DER 与固定 `r || s` 转换只处理编码，不实现 ECDSA 算法。

## 宿主行为

正式安装依次执行：解密与 ZIP 安全检查、实际文件集合验签、清单校验、已安装身份比较、必要的用户确认、原子写入。内部传入的 `PluginPackage` 也重新验签，不接收“已验证”标记。签名缺失、无效或算法不支持时拒绝正式安装。

同 ID、同公钥且更高版本允许升级，保留数据、已授予及已撤销权限、闹钟、崩溃记录和启停状态。新增声明权限或扩大访问范围时再次确认。不同 ID 独立确认、隔离数据，即使使用同一签名者。

同 ID、不同签名者立即拒绝，提示“签名者与已安装插件不一致，不能升级”，显示双方公钥 DER 的 SHA-256 十六进制指纹。正常安装、升级与详情不显示指纹，冲突对话框只有关闭操作。拒绝发生在停止旧实例和写入之前，旧版本、授权、数据、闹钟与启停状态保持不变。

安装记录保存算法与规范公钥，纳入现有 HMAC 认证链。重启读取真实包文件重新验签，与记录签名者和清单比较；缓存同时绑定包摘要与签名者。缺少签名者的旧正式记录直接拒绝，不做迁移或补绑。卸载删除身份绑定；重装按全新插件重新确认权限。

已配对的开发入口只在独立开发仓库接受明文 ZIP，不要求正式签名，不修改正式安装身份。正式入口拒绝未签名开发包，开发仓库拒绝正式安装接口。

## 示例和互通验收

正式示例使用 `./gradlew --no-daemon :plugin:packageShowcasePlugin -Pfolderspan.pluginSigningKey=/abs/author.fsplugin-signing-key`。测试进程临时生成密钥，仓库不保存测试私钥；Node 生成的同一公开签名样本用于 Android、Desktop、iOS、JS/Wasm 验签和路径排序测试。实际验证结果及未运行的平台见 [范围与限制](plugin-development.md)。
