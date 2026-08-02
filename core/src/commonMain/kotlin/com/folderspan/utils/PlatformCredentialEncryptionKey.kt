package com.folderspan.utils

import com.russhwolf.settings.Settings

/**
 * 返回受平台保护、按安装隔离的本地凭据加密密钥。
 *
 * 实现必须在无法获得安全随机数或安全存储时失败关闭，不得退回仓库内置常量。
 */
internal expect fun platformCredentialEncryptionKey(settings: Settings): String
