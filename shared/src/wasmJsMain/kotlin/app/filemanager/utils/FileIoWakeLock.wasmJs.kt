@file:OptIn(ExperimentalWasmJsInterop::class)

package app.filemanager.utils

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

private external interface WasmWakeLockBridge : JsAny {
    fun activate(): Boolean
    fun deactivate(): Boolean
}

private val wasmWakeLockBridgeJs: JsAny = js(
    """
    (function () {
      var state = {
        active: false,
        inFlight: false,
        sentinel: null,
        visibilityRegistered: false
      };

      function isSupported() {
        return typeof globalThis !== "undefined" &&
          globalThis.isSecureContext === true &&
          typeof document !== "undefined" &&
          globalThis.navigator &&
          navigator.wakeLock &&
          typeof navigator.wakeLock.request === "function";
      }

      function detachReleaseListener() {
        if (state.sentinel && typeof state.sentinel.removeEventListener === "function" && state.releaseHandler) {
          state.sentinel.removeEventListener("release", state.releaseHandler);
        }
      }

      function requestWakeLock() {
        if (!state.active || state.inFlight || !isSupported() || document.hidden === true) return;
        state.inFlight = true;
        navigator.wakeLock.request("screen").then(function (sentinel) {
          state.inFlight = false;
          if (!state.active) {
            if (sentinel && typeof sentinel.release === "function") {
              Promise.resolve(sentinel.release()).catch(function () {});
            }
            return;
          }
          detachReleaseListener();
          state.sentinel = sentinel || null;
          if (state.sentinel && typeof state.sentinel.addEventListener === "function") {
            state.sentinel.addEventListener("release", state.releaseHandler);
          }
        }).catch(function () {
          state.inFlight = false;
          state.sentinel = null;
        });
      }

      state.releaseHandler = function () {
        state.sentinel = null;
        if (state.active && document.hidden !== true) {
          requestWakeLock();
        }
      };

      state.visibilityHandler = function () {
        if (!state.active) return;
        if (document.hidden === true) return;
        if (state.sentinel == null) {
          requestWakeLock();
        }
      };

      return {
        activate: function () {
          if (!isSupported()) return false;
          state.active = true;
          if (!state.visibilityRegistered) {
            document.addEventListener("visibilitychange", state.visibilityHandler);
            state.visibilityRegistered = true;
          }
          requestWakeLock();
          return true;
        },
        deactivate: function () {
          state.active = false;
          state.inFlight = false;
          detachReleaseListener();
          if (state.visibilityRegistered) {
            document.removeEventListener("visibilitychange", state.visibilityHandler);
            state.visibilityRegistered = false;
          }
          if (state.sentinel && typeof state.sentinel.release === "function") {
            Promise.resolve(state.sentinel.release()).catch(function () {});
          }
          state.sentinel = null;
          return true;
        }
      };
    })()
    """
)

actual object FileIoWakeLock {
    private var refCount = 0

    actual fun acquire(reason: String): FileIoWakeLockHandle {
        refCount++
        if (refCount == 1) {
            runCatching {
                val enabled = wasmWakeLockBridgeJs.unsafeCast<WasmWakeLockBridge>().activate()
                if (enabled) {
                    LogKit.d("FileIoWakeLock Web(Wasm) 已启用，reason=$reason, refCount=$refCount")
                } else {
                    LogKit.w("FileIoWakeLock Web(Wasm) 不支持 Wake Lock，降级执行，reason=$reason")
                }
            }.onFailure { error ->
                LogKit.w("FileIoWakeLock Web(Wasm) 启用失败，降级执行，reason=$reason", error)
            }
        } else {
            LogKit.d("FileIoWakeLock Web(Wasm) 引用增加，reason=$reason, refCount=$refCount")
        }
        return WasmJsFileIoWakeLockHandle()
    }

    private fun releaseInternal() {
        if (refCount <= 0) return
        refCount--
        if (refCount > 0) {
            LogKit.d("FileIoWakeLock Web(Wasm) 引用减少，remaining=$refCount")
            return
        }
        runCatching {
            wasmWakeLockBridgeJs.unsafeCast<WasmWakeLockBridge>().deactivate()
            LogKit.d("FileIoWakeLock Web(Wasm) 已释放")
        }.onFailure { error ->
            LogKit.w("FileIoWakeLock Web(Wasm) 释放失败", error)
        }
    }

    private class WasmJsFileIoWakeLockHandle : FileIoWakeLockHandle {
        private var released = false

        override fun release() {
            if (released) return
            released = true
            releaseInternal()
        }
    }
}
