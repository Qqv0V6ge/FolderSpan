/**
 * 使用 Wake Lock API 保持屏幕常亮，并在可见性/用户激活时管理唤醒锁。
 */
(function() {
  const i18n = typeof globalThis !== "undefined" ? globalThis.I18N : null;
  if (typeof navigator === "undefined" || !("wakeLock" in navigator)) {
    return;
  }

  let wakeLock = null;

  /**
   * 申请屏幕唤醒锁，避免设备进入休眠。
   * 页面不可见或已持有锁时直接返回。
   * @returns {Promise<boolean>} 是否成功获取唤醒锁
   */
  function requestWakeLock() {
    if (wakeLock || document.visibilityState !== "visible") {
      return Promise.resolve(!!wakeLock);
    }
    return navigator.wakeLock.request("screen")
      .then(function(lock) {
        wakeLock = lock;
        wakeLock.addEventListener("release", function() {
          wakeLock = null;
        });
        return true;
      })
      .catch(function(error) {
        console.warn(i18n.wakeLock.requestFailed, error);
        return false;
      });
  }

  /**
   * 释放当前唤醒锁（如存在）。
   */
  function releaseWakeLock() {
    if (!wakeLock) return;
    const lock = wakeLock;
    wakeLock = null;
    try {
      lock.release();
    } catch (error) {}
  }

  /**
   * 根据页面可见性变化申请或释放唤醒锁。
   */
  function handleVisibilityChange() {
    if (document.visibilityState === "visible") {
      requestWakeLock();
    } else {
      releaseWakeLock();
    }
  }

  /**
   * 首次用户交互后尝试申请唤醒锁。
   * 成功后移除激活监听，避免重复触发。
   */
  function handleUserActivation() {
    requestWakeLock().then(function(ok) {
      if (ok) {
        removeActivationListeners();
      }
    });
  }

  /**
   * 绑定用户激活相关事件，用于触发唤醒锁申请。
   */
  function addActivationListeners() {
    document.addEventListener("pointerdown", handleUserActivation, { passive: true });
    document.addEventListener("keydown", handleUserActivation);
    document.addEventListener("touchstart", handleUserActivation, { passive: true });
  }

  /**
   * 移除用户激活相关事件监听。
   */
  function removeActivationListeners() {
    document.removeEventListener("pointerdown", handleUserActivation);
    document.removeEventListener("keydown", handleUserActivation);
    document.removeEventListener("touchstart", handleUserActivation);
  }

  addActivationListeners();
  document.addEventListener("visibilitychange", handleVisibilityChange);
  window.addEventListener("focus", handleVisibilityChange);
  window.addEventListener("pagehide", releaseWakeLock);

  requestWakeLock();
})();
