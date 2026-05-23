(function(global) {
  const i18n = {
    common: {
      canceled: "已取消"
    },
    labels: {
      root: "根目录",
      itemCount: function(count) {
        const safeCount = typeof count === "number" ? count : 0;
        return safeCount + "项";
      },
      unnamed: "未命名",
      genericItem: "该项",
      fileFallback: "该文件"
    },
    device: {
      empty: "暂无连接设备",
      local: "本机",
      encrypted: "加密",
      server: "服务器",
      pending: "待授权",
      rejected: "已拒绝",
      pendingSuffix: " (待授权)",
      rejectedSuffix: " (已拒绝)"
    },
    actions: {
      more: "更多操作",
      download: "下载",
      packDownload: "打包下载",
      delete: "删除",
      editKey: "修改密钥"
    },
    confirm: {
      deleteItem: function(name) {
        const target = name || i18n.labels.genericItem;
        return "确定要删除 " + target + " 吗？";
      }
    },
    fileList: {
      emptySearch: "未找到匹配的文件或文件夹",
      emptyFolder: "当前目录为空",
      loading: "加载中...",
      loadingFolder: "加载目录...",
      loadFailed: "无法加载数据",
      cryptoError: "密钥错误或数据损坏",
      deletePathInvalid: "删除路径无效",
      localDeleteUnavailable: "本地删除能力不可用",
      localDeleteOnly: "仅支持删除浏览器本地保存的文件",
      deleteFailed: "未能删除本地数据"
    },
    crypto: {
      enabled: "已开启",
      disabled: "未开启",
      statusTitle: function(isEnabled) {
        return "数据加密（" + (isEnabled ? i18n.crypto.enabled : i18n.crypto.disabled) + "）";
      },
      notSupported: "当前浏览器不支持加密",
      keySaved: "已保存密钥",
      keyPlaceholder: "输入密钥",
      promptTitle: function(deviceName) {
        return deviceName ? "访问 " + deviceName : "访问设备";
      },
      promptHint: function(deviceName) {
        if (deviceName) {
          return "该设备已开启加密：" + deviceName + "，请输入密钥";
        }
        return "该设备已开启加密，请输入密钥";
      },
      promptDefaultHint: "请输入密钥以解密设备数据",
      keyRequired: "密钥不能为空",
      setLocalKeyFirst: "请先设置本机密钥",
      retryKey: "密钥错误，请重新输入",
      deviceEncryptedUnsupported: "该设备已开启加密，当前浏览器无法解密",
      decryptSnapshotFailed: "解密目录快照失败",
      decryptFailedDetailed: "密钥错误或数据损坏，无法解密该设备数据",
      decryptFailedShort: "密钥错误或数据损坏",
      localNotSupported: "本机已启用加密，但当前浏览器不支持加密"
    },
    download: {
      startFile: function(name) {
        return "开始下载：" + name;
      },
      startFolder: function(name) {
        return "开始打包下载：" + name;
      },
      requestFailed: "请求下载失败",
      chunkProcessFailed: "处理文件分片失败",
      streamSaverRegisterFailed: "注册 StreamSaver Service Worker 失败",
      streamSaverInitFailed: "初始化 StreamSaver 失败，回退到其他方式",
      unavailable: "无法下载：未连接或未选择设备",
      localReadFailed: "读取本地文件失败，改用远程下载",
      initFailedCanceled: "下载初始化失败，已取消",
      initFailed: "下载初始化失败",
      selectFolder: "请选择需要打包下载的文件夹",
      folderUnavailable: "无法打包下载文件夹：未连接或未选择设备",
      folderBusy: "已有正在打包下载的文件夹，请稍候",
      folderWorkerInitFailed: "无法初始化文件夹打包 worker",
      folderWalkFailed: "遍历文件夹失败",
      folderWalkAbort: "遍历失败",
      connectionUnavailable: "连接不可用",
      dirRequestOverridden: "目录请求已被覆盖",
      cleanupOldRequestFailed: "清理旧的目录请求失败",
      listTimeout: "列目录超时",
      listCanceled: "目录请求被取消",
      folderCancelConnection: "连接不可用，取消文件夹下载",
      decryptUnsupported: "无法解密文件分片：浏览器不支持加密",
      decryptUnavailable: "无法解密",
      decryptChunkFailed: "解密文件分片失败",
      localFileMissing: "本地无该文件，无法响应请求",
      encryptChunkFailed: "加密文件分片失败",
      saveCanceled: "用户取消保存或无法创建文件",
      openFileFailed: "无法打开文件",
      writeFailed: "写入失败",
      downloadCanceled: "下载已取消",
      workerFailure: "下载 worker 异常",
      workerError: "下载 worker 报错:",
      streamSaverWriteFailed: "写入 StreamSaver 失败",
      folderWorkerCreateFailed: "创建文件夹打包 worker 失败",
      folderWorkerError: "文件夹打包 worker 异常",
      folderArchiveDone: "文件夹打包下载完成:",
      folderArchived: "文件夹已打包:",
      folderArchiveFailed: "文件夹打包失败:",
      folderCompressError: "文件夹压缩错误:",
      snapshotProcessFailed: "处理目录快照失败",
      listRequestCanceled: "请求已取消",
      listRequestNotifyFailed: "通知目录请求失败",
      cancelFolderCompressFailed: "取消文件夹压缩失败",
      streamZipReady: "可以将当前共享内容打包保存为 ZIP。",
      streamZipHttpsUnavailable: "当前平台暂不支持下载 ZIP，可使用脚本下载。",
      streamZipNeedHttps: "下载 ZIP 需要切换到 HTTPS。",
      streamZipDirectHttps: "你直接打开了 HTTPS。请先确认自签名证书提示是预期现象，再继续。",
      streamZipHttpsDeclined: "已留在 HTTP，可使用脚本下载。",
      streamZipPreparing: "正在准备打包下载...",
      streamZipLoadingRuntime: "正在加载下载组件...",
      streamZipWalking: function(count) {
        return "正在遍历目录，已发现 " + count + " 项";
      },
      streamZipReading: function(name, count) {
        return "正在打包第 " + count + " 个文件：" + name;
      },
      streamZipWriting: function(files, bytes) {
        return "正在写入 ZIP：" + files + " 个文件，" + bytes + " 字节";
      },
      streamZipDone: function(files, bytes) {
        return "ZIP 打包完成：" + files + " 个文件，" + bytes + " 字节";
      },
      streamZipCanceled: "已取消打包下载",
      streamZipFailed: function(message) {
        return message ? ("打包下载失败：" + message) : "打包下载失败";
      },
      streamZipNoReadableStream: "当前浏览器不支持流式读取文件",
      streamZipEmpty: "当前目录没有可打包的内容"
    },
    upload: {
      deviceMissing: "未能识别当前设备，无法上传",
      skipUpload: "跳过上传数据到服务器，文件保留在本设备",
      missingTarget: "缺少上传目标，无法继续",
      uploading: "正在上传中",
      encryptSnapshotFailed: "加密目录快照失败"
    },
    worker: {
      zipModuleUnavailable: function(detail) {
        return detail ? ("压缩模块不可用: " + detail) : "压缩模块不可用";
      },
      zipFailed: "压缩失败"
    },
    wakeLock: {
      requestFailed: "屏幕常亮申请失败"
    },
    logs: {
      snapshotReceived: "收到设备快照:"
    }
  };

  global.I18N = i18n;
})(typeof self !== "undefined" ? self : window);
