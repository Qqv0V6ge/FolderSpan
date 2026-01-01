
/**
 * 初始化加解密模块，并向 ctx 注入 crypto 能力。
 * @param {Object} ctx 连接上下文与回调集合
 */
export function initCryptoModule(ctx) {
  const encoder = new TextEncoder();
  const cryptoApi = typeof window !== "undefined" ? window.crypto : null;
  const subtle = cryptoApi && cryptoApi.subtle ? cryptoApi.subtle : null;

  const keyCache = new Map();
  const deviceKeys = new Map();
  const pendingKeys = new Map();
  const saltBytes = encoder.encode("filemanager-ws");

  /**
   * 规范化密钥文本，去除首尾空白。
   * @param {string} key 原始密钥
   * @returns {string} 规范化后的密钥
   */
  function normalizeKey(key) {
    return (key || "").trim();
  }

  /**
   * 获取本机设备用于存储密钥的标识。
   * @returns {string} 本机设备标识
   */
  function localKeyId() {
    return ctx.selfDeviceId || "local";
  }

  /**
   * 生成密钥缓存标识。
   * @param {string} deviceId 设备 ID
   * @param {string} key 密钥文本
   * @returns {string} 缓存 ID
   */
  function cacheId(deviceId, key) {
    const id = deviceId || "unknown";
    const normalized = normalizeKey(key);
    return id + "::" + normalized;
  }

  /**
   * 清除指定设备或全部密钥缓存。
   * @param {string} [deviceId] 设备 ID
   */
  function clearKeyCache(deviceId) {
    if (!deviceId) {
      keyCache.clear();
      return;
    }
    const prefix = deviceId + "::";
    Array.from(keyCache.keys()).forEach(function(key) {
      if (key.startsWith(prefix)) {
        keyCache.delete(key);
      }
    });
  }

  /**
   * 获取本机密钥。
   * @returns {string} 本机密钥
   */
  function getLocalKey() {
    return deviceKeys.get(localKeyId()) || "";
  }

  /**
   * 设置本机密钥，并清空相关缓存。
   * @param {string} key 密钥文本
   */
  function setLocalKey(key) {
    deviceKeys.set(localKeyId(), normalizeKey(key));
    clearKeyCache(localKeyId());
  }

  /**
   * 是否已设置本机密钥。
   * @returns {boolean} 是否存在
   */
  function hasLocalKey() {
    return normalizeKey(getLocalKey()).length > 0;
  }

  /**
   * 获取指定设备密钥。
   * @param {string} deviceId 设备 ID
   * @returns {string} 设备密钥
   */
  function getDeviceKey(deviceId) {
    if (!deviceId) return "";
    return deviceKeys.get(deviceId) || "";
  }

  /**
   * 设置指定设备密钥，并清空相关缓存。
   * @param {string} deviceId 设备 ID
   * @param {string} key 密钥文本
   */
  function setDeviceKey(deviceId, key) {
    if (!deviceId) return;
    deviceKeys.set(deviceId, normalizeKey(key));
    clearKeyCache(deviceId);
  }

  /**
   * 清除指定设备的密钥与待确认密钥。
   * @param {string} deviceId 设备 ID
   */
  function clearDeviceKey(deviceId) {
    if (!deviceId) return;
    deviceKeys.delete(deviceId);
    pendingKeys.delete(deviceId);
    clearKeyCache(deviceId);
  }

  /**
   * 是否已设置指定设备密钥。
   * @param {string} deviceId 设备 ID
   * @returns {boolean} 是否存在
   */
  function hasDeviceKey(deviceId) {
    return normalizeKey(getDeviceKey(deviceId)).length > 0;
  }

  /**
   * 获取待确认密钥。
   * @param {string} deviceId 设备 ID
   * @returns {string} 待确认密钥
   */
  function getPendingKey(deviceId) {
    if (!deviceId) return "";
    return pendingKeys.get(deviceId) || "";
  }

  /**
   * 设置待确认密钥。
   * @param {string} deviceId 设备 ID
   * @param {string} key 密钥文本
   */
  function setPendingKey(deviceId, key) {
    if (!deviceId) return;
    pendingKeys.set(deviceId, normalizeKey(key));
  }

  /**
   * 清除待确认密钥。
   * @param {string} deviceId 设备 ID
   */
  function clearPendingKey(deviceId) {
    if (!deviceId) return;
    pendingKeys.delete(deviceId);
  }

  /**
   * 是否存在待确认密钥。
   * @param {string} deviceId 设备 ID
   * @returns {boolean} 是否存在
   */
  function hasPendingKey(deviceId) {
    return normalizeKey(getPendingKey(deviceId)).length > 0;
  }

  /**
   * 获取指定设备实际使用的密钥（自动处理本机设备）。
   * @param {string} deviceId 设备 ID
   * @returns {string} 密钥文本
   */
  function getKeyForDevice(deviceId) {
    if (!deviceId) return getLocalKey();
    if (deviceId && ctx.selfDeviceId && deviceId === ctx.selfDeviceId) {
      return getLocalKey();
    }
    return getDeviceKey(deviceId);
  }

  /**
   * 从原始文本派生 AES-GCM 密钥，并使用缓存复用结果。
   * @param {string} deviceId 设备 ID
   * @param {string} rawKey 原始密钥
   * @returns {Promise<CryptoKey>} 派生后的密钥
   */
  async function getCryptoKeyFromRaw(deviceId, rawKey) {
    if (!subtle) {
      throw new Error("WebCrypto unavailable");
    }
    const normalized = normalizeKey(rawKey);
    if (!normalized) throw new Error("Missing crypto key");
    const cacheKey = cacheId(deviceId, normalized);
    const cached = keyCache.get(cacheKey);
    if (cached) return cached;
    const keyMaterial = await subtle.importKey(
      "raw",
      encoder.encode(normalized),
      "PBKDF2",
      false,
      ["deriveKey"]
    );
    const derived = await subtle.deriveKey(
      {
        name: "PBKDF2",
        salt: saltBytes,
        iterations: 100000,
        hash: "SHA-256"
      },
      keyMaterial,
      { name: "AES-GCM", length: 256 },
      false,
      ["encrypt", "decrypt"]
    );
    keyCache.set(cacheKey, derived);
    return derived;
  }

  /**
   * 基于设备密钥获取可用的 CryptoKey。
   * @param {string} deviceId 设备 ID
   * @returns {Promise<CryptoKey>} 加密密钥
   */
  async function getCryptoKey(deviceId) {
    return getCryptoKeyFromRaw(deviceId, getKeyForDevice(deviceId));
  }

  /**
   * 使用设备密钥加密字节数据，返回 iv + 密文合并结果。
   * @param {string} deviceId 设备 ID
   * @param {Uint8Array|ArrayBuffer} bytes 待加密数据
   * @returns {Promise<Uint8Array>} 加密数据
   */
  async function encryptBytes(deviceId, bytes) {
    const key = await getCryptoKey(deviceId);
    const iv = cryptoApi.getRandomValues(new Uint8Array(12));
    const payload = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes || []);
    const encrypted = await subtle.encrypt({ name: "AES-GCM", iv: iv }, key, payload);
    const cipherBytes = new Uint8Array(encrypted);
    const merged = new Uint8Array(iv.length + cipherBytes.length);
    merged.set(iv, 0);
    merged.set(cipherBytes, iv.length);
    return merged;
  }

  /**
   * 解密字节数据，优先尝试待确认密钥。
   * @param {string} deviceId 设备 ID
   * @param {Uint8Array|ArrayBuffer} bytes 加密数据（iv + 密文）
   * @returns {Promise<Uint8Array>} 解密后的明文
   */
  async function decryptBytes(deviceId, bytes) {
    const pendingKey = normalizeKey(getPendingKey(deviceId));
    if (pendingKey) {
      try {
        const pendingCrypto = await getCryptoKeyFromRaw(deviceId, pendingKey);
        const payload = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes || []);
        if (payload.length <= 12) {
          throw new Error("Invalid encrypted payload");
        }
        const iv = payload.slice(0, 12);
        const cipherBytes = payload.slice(12);
        const decrypted = await subtle.decrypt({ name: "AES-GCM", iv: iv }, pendingCrypto, cipherBytes);
        setDeviceKey(deviceId, pendingKey);
        clearPendingKey(deviceId);
        return new Uint8Array(decrypted);
      } catch (error) {
        clearPendingKey(deviceId);
      }
    }
    const key = await getCryptoKey(deviceId);
    const payload = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes || []);
    if (payload.length <= 12) {
      throw new Error("Invalid encrypted payload");
    }
    const iv = payload.slice(0, 12);
    const cipherBytes = payload.slice(12);
    const decrypted = await subtle.decrypt({ name: "AES-GCM", iv: iv }, key, cipherBytes);
    return new Uint8Array(decrypted);
  }

  /**
   * 向服务端发送客户端加密状态。
   */
  function sendCryptoStatus() {
    if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN) return;
    ctx.socket.send(JSON.stringify({
      type: "CLIENT_CRYPTO",
      cryptoEnabled: hasLocalKey()
    }));
  }

  ctx.crypto = {
    available: !!subtle,
    getLocalKey: getLocalKey,
    setLocalKey: setLocalKey,
    hasLocalKey: hasLocalKey,
    getDeviceKey: getDeviceKey,
    setDeviceKey: setDeviceKey,
    hasDeviceKey: hasDeviceKey,
    clearDeviceKey: clearDeviceKey,
    getPendingKey: getPendingKey,
    setPendingKey: setPendingKey,
    hasPendingKey: hasPendingKey,
    clearPendingKey: clearPendingKey,
    getKeyForDevice: getKeyForDevice,
    encryptBytes: encryptBytes,
    decryptBytes: decryptBytes
  };
  ctx.sendCryptoStatus = sendCryptoStatus;
}
