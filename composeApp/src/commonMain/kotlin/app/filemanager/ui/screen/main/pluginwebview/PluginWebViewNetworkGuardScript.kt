package app.filemanager.ui.screen.main.pluginwebview

internal const val PLUGIN_WEBVIEW_NETWORK_GUARD_MARKER = "__fileManagerNetworkGuardInstalled"

private val NETWORK_GUARD_ALLOWED_SCHEMES_JS =
    PluginWebViewRequestPolicy.allowedSchemes.joinToString(
        separator = ", ",
        prefix = "[",
        postfix = "]",
    ) { "'$it'" }

private const val NETWORK_GUARD_CSP = """
default-src 'self' file: data: blob: about: 'unsafe-inline' 'unsafe-eval';
connect-src 'self' file: data: blob: about:;
img-src 'self' file: data: blob: about:;
media-src 'self' file: data: blob: about:;
font-src 'self' file: data: blob: about:;
style-src 'self' file: data: blob: about: 'unsafe-inline';
script-src 'self' file: data: blob: about: 'unsafe-inline' 'unsafe-eval';
frame-src 'self' file: data: blob: about:;
worker-src 'self' file: data: blob: about:;
child-src 'self' file: data: blob: about:;
form-action 'self' file: data: blob: about:;
"""

internal fun buildPluginWebViewNetworkGuardScript(): String {
    return """
        (function () {
            if (window.$PLUGIN_WEBVIEW_NETWORK_GUARD_MARKER) {
                return;
            }
            Object.defineProperty(window, '$PLUGIN_WEBVIEW_NETWORK_GUARD_MARKER', {
                value: true,
                configurable: false,
                enumerable: false,
                writable: false
            });

            var ALLOWED_SCHEMES = $NETWORK_GUARD_ALLOWED_SCHEMES_JS;
            var ATTRIBUTES_TO_WATCH = ['src', 'href', 'action'];
            var CSP_POLICY = ${NETWORK_GUARD_CSP.trimIndent().replace("\n", " ").trim().quotedForJs()};

            function createBlockedError(kind, target) {
                return new Error('[FileManager] Plugin WebView blocked external ' + kind + ': ' + String(target));
            }

            function rawLogMessage(kind, target) {
                return JSON.stringify({
                    methodName: '$PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER',
                    params: {
                        kind: String(kind || 'unknown'),
                        target: String(target || '')
                    },
                    callbackId: -1
                });
            }

            function emitGuardLog(kind, target) {
                var message = rawLogMessage(kind, target);

                if (window.androidJsBridge && typeof window.androidJsBridge.call === 'function') {
                    window.androidJsBridge.call(message);
                    return;
                }

                if (
                    window.webkit &&
                    window.webkit.messageHandlers &&
                    window.webkit.messageHandlers.iosJsBridge &&
                    typeof window.webkit.messageHandlers.iosJsBridge.postMessage === 'function'
                ) {
                    window.webkit.messageHandlers.iosJsBridge.postMessage(message);
                    return;
                }

                if (window.ipc && typeof window.ipc.postMessage === 'function') {
                    window.ipc.postMessage(message);
                    return;
                }

                if (window.kmpJsBridge && typeof window.kmpJsBridge.callNative === 'function') {
                    window.kmpJsBridge.callNative('$PLUGIN_WEBVIEW_NETWORK_GUARD_LOG_HANDLER', JSON.stringify({
                        kind: String(kind || 'unknown'),
                        target: String(target || '')
                    }));
                }
            }

            function normalizeUrl(candidate, baseUrl) {
                if (candidate === undefined || candidate === null) {
                    return null;
                }
                if (typeof candidate !== 'string') {
                    if (candidate.url && typeof candidate.url === 'string') {
                        candidate = candidate.url;
                    } else {
                        candidate = String(candidate);
                    }
                }

                var trimmed = candidate.trim();
                if (!trimmed) {
                    return null;
                }

                try {
                    return new URL(trimmed, baseUrl || document.baseURI || window.location.href).toString();
                } catch (_) {
                    return trimmed;
                }
            }

            function extractScheme(candidate) {
                if (!candidate) {
                    return null;
                }

                var match = /^([a-zA-Z][a-zA-Z0-9+.-]*):/.exec(candidate);
                return match ? match[1].toLowerCase() : null;
            }

            function isAllowedUrl(candidate, baseUrl) {
                var normalized = normalizeUrl(candidate, baseUrl);
                if (!normalized) {
                    return true;
                }

                var scheme = extractScheme(normalized);
                return scheme !== null && ALLOWED_SCHEMES.indexOf(scheme) >= 0;
            }

            function assertAllowedUrl(kind, candidate, baseUrl) {
                if (!isAllowedUrl(candidate, baseUrl)) {
                    emitGuardLog(kind, candidate);
                    throw createBlockedError(kind, candidate);
                }
            }

            function installCspMeta() {
                if (!document.head) {
                    return false;
                }
                if (document.head.querySelector('meta[data-file-manager-network-guard=\"true\"]')) {
                    return true;
                }

                var meta = document.createElement('meta');
                meta.setAttribute('http-equiv', 'Content-Security-Policy');
                meta.setAttribute('content', CSP_POLICY);
                meta.setAttribute('data-file-manager-network-guard', 'true');

                if (document.head.firstChild) {
                    document.head.insertBefore(meta, document.head.firstChild);
                } else {
                    document.head.appendChild(meta);
                }
                return true;
            }

            if (!installCspMeta()) {
                document.addEventListener('readystatechange', installCspMeta);
            }

            if (typeof window.fetch === 'function') {
                var originalFetch = window.fetch;
                window.fetch = function (input, init) {
                    var target = input && typeof input === 'object' && 'url' in input ? input.url : input;
                    if (!isAllowedUrl(target, document.baseURI)) {
                        return Promise.reject(createBlockedError('fetch', target));
                    }
                    return originalFetch.apply(this, arguments);
                };
            }

            if (typeof XMLHttpRequest !== 'undefined' && XMLHttpRequest.prototype) {
                var originalXhrOpen = XMLHttpRequest.prototype.open;
                XMLHttpRequest.prototype.open = function (method, url) {
                    assertAllowedUrl('XMLHttpRequest', url, document.baseURI);
                    return originalXhrOpen.apply(this, arguments);
                };
            }

            function installConstructorGuard(name) {
                var Original = window[name];
                if (typeof Original !== 'function') {
                    return;
                }

                var Wrapped = function () {
                    assertAllowedUrl(name, arguments[0], document.baseURI);
                    return Reflect.construct(Original, arguments, new.target || Wrapped);
                };
                Wrapped.prototype = Original.prototype;
                Object.setPrototypeOf(Wrapped, Original);
                window[name] = Wrapped;
            }

            installConstructorGuard('WebSocket');
            installConstructorGuard('EventSource');
            installConstructorGuard('Worker');
            installConstructorGuard('SharedWorker');

            if (navigator && typeof navigator.sendBeacon === 'function') {
                var originalSendBeacon = navigator.sendBeacon.bind(navigator);
                navigator.sendBeacon = function (url) {
                    if (!isAllowedUrl(url, document.baseURI)) {
                        emitGuardLog('sendBeacon', url);
                        return false;
                    }
                    return originalSendBeacon.apply(navigator, arguments);
                };
            }

            if (navigator && navigator.serviceWorker && typeof navigator.serviceWorker.register === 'function') {
                navigator.serviceWorker.register = function (scriptURL) {
                    emitGuardLog('serviceWorker.register', scriptURL);
                    return Promise.reject(createBlockedError('serviceWorker.register', scriptURL));
                };
            }

            if (typeof window.open === 'function') {
                var originalOpen = window.open;
                window.open = function (url) {
                    if (url !== undefined && url !== null) {
                        assertAllowedUrl('window.open', url, document.baseURI);
                    }
                    return originalOpen.apply(this, arguments);
                };
            }

            if (window.location && typeof window.location.assign === 'function') {
                var originalAssign = window.location.assign.bind(window.location);
                window.location.assign = function (url) {
                    assertAllowedUrl('location.assign', url, document.baseURI);
                    return originalAssign(url);
                };
            }

            if (window.location && typeof window.location.replace === 'function') {
                var originalReplace = window.location.replace.bind(window.location);
                window.location.replace = function (url) {
                    assertAllowedUrl('location.replace', url, document.baseURI);
                    return originalReplace(url);
                };
            }

            function installPropertyGuard(proto, propertyName) {
                if (!proto) {
                    return;
                }

                var descriptor = Object.getOwnPropertyDescriptor(proto, propertyName);
                if (!descriptor || typeof descriptor.set !== 'function') {
                    return;
                }

                Object.defineProperty(proto, propertyName, {
                    configurable: descriptor.configurable !== false,
                    enumerable: descriptor.enumerable,
                    get: descriptor.get,
                    set: function (value) {
                        assertAllowedUrl((this.tagName || propertyName).toLowerCase() + '.' + propertyName, value, document.baseURI);
                        return descriptor.set.call(this, value);
                    }
                });
            }

            installPropertyGuard(window.HTMLScriptElement && window.HTMLScriptElement.prototype, 'src');
            installPropertyGuard(window.HTMLImageElement && window.HTMLImageElement.prototype, 'src');
            installPropertyGuard(window.HTMLIFrameElement && window.HTMLIFrameElement.prototype, 'src');
            installPropertyGuard(window.HTMLLinkElement && window.HTMLLinkElement.prototype, 'href');
            installPropertyGuard(window.HTMLSourceElement && window.HTMLSourceElement.prototype, 'src');
            installPropertyGuard(window.HTMLMediaElement && window.HTMLMediaElement.prototype, 'src');
            installPropertyGuard(window.HTMLAnchorElement && window.HTMLAnchorElement.prototype, 'href');
            installPropertyGuard(window.HTMLFormElement && window.HTMLFormElement.prototype, 'action');

            var originalSetAttribute = Element.prototype.setAttribute;
            Element.prototype.setAttribute = function (name, value) {
                var attributeName = String(name || '').toLowerCase();
                var tagName = this.tagName ? this.tagName.toLowerCase() : '';
                if (
                    (attributeName === 'src' || attributeName === 'href' || attributeName === 'action') &&
                    (tagName === 'script' ||
                        tagName === 'img' ||
                        tagName === 'iframe' ||
                        tagName === 'link' ||
                        tagName === 'source' ||
                        tagName === 'audio' ||
                        tagName === 'video' ||
                        tagName === 'a' ||
                        tagName === 'form')
                ) {
                    assertAllowedUrl(tagName + '[' + attributeName + ']', value, document.baseURI);
                }
                return originalSetAttribute.apply(this, arguments);
            };

            function clearBlockedAttribute(element, attributeName) {
                var currentValue = element.getAttribute(attributeName);
                if (!currentValue || isAllowedUrl(currentValue, document.baseURI)) {
                    return;
                }

                emitGuardLog(
                    (element.tagName ? element.tagName.toLowerCase() : 'element') + '[' + attributeName + ']',
                    currentValue
                );

                if (attributeName === 'href' && element.tagName && element.tagName.toLowerCase() === 'a') {
                    element.removeAttribute(attributeName);
                } else if (attributeName === 'action') {
                    element.setAttribute(attributeName, 'about:blank');
                } else {
                    element.removeAttribute(attributeName);
                }
            }

            function inspectElement(element) {
                if (!element || element.nodeType !== 1) {
                    return;
                }

                for (var i = 0; i < ATTRIBUTES_TO_WATCH.length; i += 1) {
                    clearBlockedAttribute(element, ATTRIBUTES_TO_WATCH[i]);
                }

                var descendants = element.querySelectorAll ? element.querySelectorAll('[src], [href], [action]') : [];
                for (var j = 0; j < descendants.length; j += 1) {
                    inspectElement(descendants[j]);
                }
            }

            var observer = new MutationObserver(function (mutations) {
                for (var i = 0; i < mutations.length; i += 1) {
                    var mutation = mutations[i];
                    if (mutation.type === 'attributes') {
                        inspectElement(mutation.target);
                    } else if (mutation.type === 'childList') {
                        for (var j = 0; j < mutation.addedNodes.length; j += 1) {
                            inspectElement(mutation.addedNodes[j]);
                        }
                    }
                }
            });

            function startObserver() {
                var root = document.documentElement || document;
                observer.observe(root, {
                    subtree: true,
                    childList: true,
                    attributes: true,
                    attributeFilter: ATTRIBUTES_TO_WATCH
                });
            }

            if (document.documentElement) {
                startObserver();
            } else {
                document.addEventListener('readystatechange', function onReadyStateChange() {
                    if (document.documentElement) {
                        document.removeEventListener('readystatechange', onReadyStateChange);
                        startObserver();
                    }
                });
            }
        })();
    """.trimIndent()
}

private fun String.quotedForJs(): String {
    return buildString(length + 8) {
        append('"')
        for (char in this@quotedForJs) {
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(char)
            }
        }
        append('"')
    }
}
