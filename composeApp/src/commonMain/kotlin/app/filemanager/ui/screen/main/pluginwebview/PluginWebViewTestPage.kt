package app.filemanager.ui.screen.main.pluginwebview

internal const val PLUGIN_WEBVIEW_MAIN_FRAME_TEST_URL = "https://example.com/plugin-webview-test"
internal const val PLUGIN_WEBVIEW_MAIN_FRAME_INTERCEPT_CALLBACK = "__pluginWebViewReportMainFrameInterception"

internal fun buildPluginWebViewTestPageHtml(): String {
    return """
        <!DOCTYPE html>
        <html lang="zh-CN">
        <head>
            <meta charset="utf-8" />
            <meta name="viewport" content="width=device-width, initial-scale=1" />
            <title>Plugin WebView Test</title>
            <style>
                :root {
                    color-scheme: light dark;
                    --bg: #f4f1ea;
                    --panel: rgba(255, 255, 255, 0.86);
                    --text: #1f2522;
                    --muted: #55615b;
                    --ok: #137333;
                    --warn: #a15c00;
                    --error: #b3261e;
                    --border: rgba(24, 31, 28, 0.12);
                    --shadow: 0 18px 40px rgba(18, 32, 25, 0.08);
                    --button: #1f6b52;
                    --button-text: #f8fff8;
                    --button-secondary: #e7efe9;
                }

                @media (prefers-color-scheme: dark) {
                    :root {
                        --bg: #111714;
                        --panel: rgba(26, 33, 29, 0.92);
                        --text: #eef6f0;
                        --muted: #9daf9f;
                        --ok: #76d7a6;
                        --warn: #f0bb62;
                        --error: #ff8d87;
                        --border: rgba(220, 238, 227, 0.10);
                        --shadow: 0 20px 44px rgba(0, 0, 0, 0.32);
                        --button: #62c098;
                        --button-text: #10231a;
                        --button-secondary: #24332b;
                    }
                }

                * {
                    box-sizing: border-box;
                }

                body {
                    margin: 0;
                    font-family: "Noto Sans SC", "PingFang SC", "Microsoft YaHei", sans-serif;
                    background:
                        radial-gradient(circle at top left, rgba(72, 153, 115, 0.18), transparent 32%),
                        radial-gradient(circle at right 20%, rgba(206, 147, 86, 0.18), transparent 28%),
                        linear-gradient(180deg, rgba(255,255,255,0.24), rgba(255,255,255,0)),
                        var(--bg);
                    color: var(--text);
                    min-height: 100vh;
                    padding: 24px;
                }

                .shell {
                    width: min(1100px, 100%);
                    margin: 0 auto;
                    display: grid;
                    gap: 18px;
                }

                .panel {
                    background: var(--panel);
                    backdrop-filter: blur(14px);
                    border: 1px solid var(--border);
                    border-radius: 22px;
                    box-shadow: var(--shadow);
                    padding: 20px;
                }

                .hero {
                    display: grid;
                    gap: 14px;
                }

                .eyebrow {
                    font-size: 12px;
                    letter-spacing: 0.16em;
                    text-transform: uppercase;
                    color: var(--muted);
                }

                h1 {
                    margin: 0;
                    font-size: clamp(28px, 5vw, 42px);
                    line-height: 1.05;
                }

                .subtext {
                    margin: 0;
                    color: var(--muted);
                    line-height: 1.6;
                }

                .grid {
                    display: grid;
                    gap: 14px;
                    grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
                }

                .status-card {
                    border: 1px solid var(--border);
                    border-radius: 16px;
                    padding: 14px;
                    background: rgba(255, 255, 255, 0.03);
                }

                .status-label {
                    font-size: 12px;
                    letter-spacing: 0.08em;
                    text-transform: uppercase;
                    color: var(--muted);
                    margin-bottom: 10px;
                }

                .status-value {
                    font-size: 15px;
                    font-weight: 700;
                    word-break: break-word;
                }

                .ok {
                    color: var(--ok);
                }

                .warn {
                    color: var(--warn);
                }

                .error {
                    color: var(--error);
                }

                .actions {
                    display: grid;
                    gap: 12px;
                    grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
                }

                button {
                    appearance: none;
                    border: none;
                    border-radius: 14px;
                    padding: 12px 14px;
                    font: inherit;
                    cursor: pointer;
                    transition: transform 0.16s ease, opacity 0.16s ease, background 0.16s ease;
                }

                button:hover {
                    transform: translateY(-1px);
                }

                button:active {
                    transform: translateY(0);
                }

                .primary {
                    background: var(--button);
                    color: var(--button-text);
                }

                .secondary {
                    background: var(--button-secondary);
                    color: var(--text);
                }

                .log-panel {
                    display: grid;
                    gap: 12px;
                }

                .log-header {
                    display: flex;
                    justify-content: space-between;
                    gap: 12px;
                    align-items: center;
                }

                pre {
                    margin: 0;
                    min-height: 240px;
                    max-height: 420px;
                    overflow: auto;
                    border-radius: 16px;
                    padding: 16px;
                    background: rgba(9, 15, 12, 0.92);
                    color: #dce8df;
                    line-height: 1.55;
                    font-family: "JetBrains Mono", "SFMono-Regular", Consolas, monospace;
                    white-space: pre-wrap;
                    word-break: break-word;
                }
            </style>
        </head>
        <body>
            <div class="shell">
                <section class="panel hero">
                    <div class="eyebrow">Embedded Bridge Check</div>
                    <h1>Plugin WebView Test</h1>
                    <p class="subtext">
                        这个页面直接运行在内嵌 WebView 中，用来检查 `kmpJsBridge`、`window.fileManager`、
                        `path/file/theme` 命名空间，以及主框架“访问拦截”是否按预期生效。
                    </p>
                    <p class="subtext">
                        说明：当前桌面测试页只验证 Kotlin `RequestInterceptor` 对主框架导航的拦截。
                        子资源请求不会再通过 CSP 或前端脚本伪装成 Kotlin 原生拦截。
                    </p>
                </section>

                <section class="panel">
                    <div class="grid">
                        <div class="status-card">
                            <div class="status-label">页面协议</div>
                            <div class="status-value" id="status-protocol">-</div>
                        </div>
                        <div class="status-card">
                            <div class="status-label">kmpJsBridge</div>
                            <div class="status-value" id="status-bridge">等待检测</div>
                        </div>
                        <div class="status-card">
                            <div class="status-label">fileManager 注入</div>
                            <div class="status-value" id="status-filemanager">等待检测</div>
                        </div>
                        <div class="status-card">
                            <div class="status-label">path 命名空间</div>
                            <div class="status-value" id="status-path">等待检测</div>
                        </div>
                        <div class="status-card">
                            <div class="status-label">file 命名空间</div>
                            <div class="status-value" id="status-file">等待检测</div>
                        </div>
                        <div class="status-card">
                            <div class="status-label">theme 命名空间</div>
                            <div class="status-value" id="status-theme">等待检测</div>
                        </div>
                        <div class="status-card">
                            <div class="status-label">访问拦截</div>
                            <div class="status-value" id="status-access">待测试</div>
                        </div>
                    </div>
                </section>

                <section class="panel">
                    <div class="actions">
                        <button class="primary" id="action-diagnose">运行一键诊断</button>
                        <button class="secondary" id="action-refresh">刷新桥接状态</button>
                        <button class="secondary" id="action-app-path">获取 App Path</button>
                        <button class="secondary" id="action-home-path">获取 Home Path</button>
                        <button class="secondary" id="action-separator">获取路径分隔符</button>
                        <button class="secondary" id="action-space">获取磁盘空间</button>
                        <button class="secondary" id="action-light-theme">获取 Light Theme</button>
                        <button class="secondary" id="action-dark-theme">获取 Dark Theme</button>
                        <button class="secondary" id="action-current-theme">获取当前 Theme</button>
                        <button class="secondary" id="action-theme-mode">获取当前 Theme Mode</button>
                        <button class="secondary" id="action-navigation">测试访问拦截</button>
                        <button class="secondary" id="action-clear-log">清空日志</button>
                    </div>
                </section>

                <section class="panel log-panel">
                    <div class="log-header">
                        <strong>诊断日志</strong>
                        <span id="last-updated" class="subtext">尚未执行</span>
                    </div>
                    <pre id="log-output">等待页面初始化...</pre>
                </section>
            </div>

            <script>
                (function () {
                    var logOutput = document.getElementById('log-output');
                    var lastUpdated = document.getElementById('last-updated');
                    var statusIds = {
                        protocol: 'status-protocol',
                        bridge: 'status-bridge',
                        fileManager: 'status-filemanager',
                        path: 'status-path',
                        file: 'status-file',
                        theme: 'status-theme',
                        access: 'status-access'
                    };
                    var appPathCache = null;
                    var bridgeReadyLogged = false;
                    var pendingMainFrameIntercept = null;

                    function nowLabel() {
                        return new Date().toLocaleTimeString('zh-CN', { hour12: false });
                    }

                    function updateTimestamp() {
                        lastUpdated.textContent = '最近刷新: ' + nowLabel();
                    }

                    function appendLog(level, message, detail) {
                        var chunks = ['[' + nowLabel() + ']', '[' + level + ']', message];
                        if (detail !== undefined) {
                            chunks.push(formatValue(detail));
                        }
                        logOutput.textContent += '\\n' + chunks.join(' ');
                        logOutput.scrollTop = logOutput.scrollHeight;
                        updateTimestamp();
                    }

                    function clearLog() {
                        logOutput.textContent = '日志已清空，等待下一次操作...';
                        setStatus('access', '待测试', 'warn');
                        updateTimestamp();
                    }

                    function formatValue(value) {
                        if (value === undefined) {
                            return 'undefined';
                        }
                        if (value === null) {
                            return 'null';
                        }
                        if (typeof value === 'string') {
                            return value;
                        }
                        try {
                            return JSON.stringify(value, null, 2);
                        } catch (error) {
                            return String(value);
                        }
                    }

                    function setStatus(key, text, tone) {
                        var element = document.getElementById(statusIds[key]);
                        if (!element) {
                            return;
                        }
                        element.textContent = text;
                        element.className = 'status-value ' + (tone || '');
                    }

                    function getBridgeSnapshot() {
                        var bridge = window.kmpJsBridge;
                        var fileManager = window.fileManager;
                        return {
                            protocol: window.location.protocol || 'unknown',
                            bridge: !!(bridge && typeof bridge.callNative === 'function'),
                            fileManager: !!(fileManager && fileManager.__pluginWebViewInjected),
                            path: !!(fileManager && fileManager.path),
                            file: !!(fileManager && fileManager.file),
                            theme: !!(fileManager && fileManager.theme)
                        };
                    }

                    function renderStatus() {
                        var snapshot = getBridgeSnapshot();
                        setStatus(
                            'protocol',
                            snapshot.protocol,
                            snapshot.protocol === 'about:' || snapshot.protocol === 'data:' ? 'ok' : 'warn'
                        );
                        setStatus('bridge', snapshot.bridge ? '可用' : '不可用', snapshot.bridge ? 'ok' : 'error');
                        setStatus('fileManager', snapshot.fileManager ? '已注入' : '未注入', snapshot.fileManager ? 'ok' : 'warn');
                        setStatus('path', snapshot.path ? '已就绪' : '缺失', snapshot.path ? 'ok' : 'warn');
                        setStatus('file', snapshot.file ? '已就绪' : '缺失', snapshot.file ? 'ok' : 'warn');
                        setStatus('theme', snapshot.theme ? '已就绪' : '未配置', snapshot.theme ? 'ok' : 'warn');
                        return snapshot;
                    }

                    function ensureFileManager() {
                        var fileManager = window.fileManager;
                        if (!fileManager || !fileManager.__pluginWebViewInjected) {
                            throw new Error('window.fileManager 尚未完成注入');
                        }
                        return fileManager;
                    }

                    function runAction(title, task) {
                        appendLog('INFO', '开始: ' + title);
                        return Promise.resolve()
                            .then(task)
                            .then(function (result) {
                                appendLog('OK', title + ' 成功', result);
                                renderStatus();
                                return result;
                            })
                            .catch(function (error) {
                                appendLog('ERROR', title + ' 失败', error && error.message ? error.message : String(error));
                                renderStatus();
                                throw error;
                            });
                    }

                    function refreshBridgeStatus() {
                        var snapshot = renderStatus();
                        if (snapshot.fileManager && !bridgeReadyLogged) {
                            bridgeReadyLogged = true;
                            appendLog('OK', '检测到 window.fileManager 注入完成');
                        }
                        return snapshot;
                    }

                    function getAppPath() {
                        return runAction('获取 App Path', function () {
                            return ensureFileManager().path.getAppPath().then(function (path) {
                                appPathCache = path;
                                return path;
                            });
                        });
                    }

                    function getHomePath() {
                        return runAction('获取 Home Path', function () {
                            return ensureFileManager().path.getHomePath();
                        });
                    }

                    function getSeparator() {
                        return runAction('获取路径分隔符', function () {
                            return ensureFileManager().path.getPathSeparator();
                        });
                    }

                    function getSpaceInfo() {
                        return runAction('获取磁盘空间', function () {
                            function query(path) {
                                return Promise.all([
                                    ensureFileManager().file.totalSpace(path),
                                    ensureFileManager().file.freeSpace(path),
                                    ensureFileManager().path.exists(path)
                                ]).then(function (items) {
                                    return {
                                        path: path,
                                        totalSpace: items[0],
                                        freeSpace: items[1],
                                        exists: items[2]
                                    };
                                });
                            }

                            if (appPathCache) {
                                return query(appPathCache);
                            }
                            return ensureFileManager().path.getAppPath().then(function (path) {
                                appPathCache = path;
                                return query(path);
                            });
                        });
                    }

                    function summarizeTheme(theme, mode) {
                        return {
                            mode: mode || null,
                            primary: theme && theme.primary,
                            background: theme && theme.background,
                            surface: theme && theme.surface,
                            onSurface: theme && theme.onSurface
                        };
                    }

                    function getLightTheme() {
                        return runAction('获取 Light Theme', function () {
                            return ensureFileManager().theme.getLightTheme().then(function (theme) {
                                return summarizeTheme(theme, 'light');
                            });
                        });
                    }

                    function getDarkTheme() {
                        return runAction('获取 Dark Theme', function () {
                            return ensureFileManager().theme.getDarkTheme().then(function (theme) {
                                return summarizeTheme(theme, 'dark');
                            });
                        });
                    }

                    function getCurrentTheme() {
                        return runAction('获取当前 Theme', function () {
                            return Promise.all([
                                ensureFileManager().theme.getCurrentTheme(),
                                ensureFileManager().theme.getCurrentThemeMode()
                            ]).then(function (items) {
                                return summarizeTheme(items[0], items[1]);
                            });
                        });
                    }

                    function getCurrentThemeMode() {
                        return runAction('获取当前 Theme Mode', function () {
                            return ensureFileManager().theme.getCurrentThemeMode().then(function (mode) {
                                return {
                                    mode: mode
                                };
                            });
                        });
                    }

                    window.${PLUGIN_WEBVIEW_MAIN_FRAME_INTERCEPT_CALLBACK} = function (payload) {
                        appendLog('INFO', '收到 Kotlin 主框架拦截回调', payload);
                        setStatus('access', '已拦截', 'ok');
                        if (typeof pendingMainFrameIntercept === 'function') {
                            pendingMainFrameIntercept(payload);
                            pendingMainFrameIntercept = null;
                        }
                    };

                    function testMainFrameNavigationGuard() {
                        return runAction('测试访问拦截', function () {
                            if (pendingMainFrameIntercept) {
                                throw new Error('已有访问拦截测试正在进行中');
                            }

                            var targetUrl = '${PLUGIN_WEBVIEW_MAIN_FRAME_TEST_URL}?ts=' + Date.now();
                            setStatus('access', '测试中', 'warn');
                            appendLog(
                                'INFO',
                                '准备发起主框架跳转；如果 Kotlin RequestInterceptor 生效，页面会停留在当前测试页。',
                                { targetUrl: targetUrl }
                            );

                            return new Promise(function (resolve, reject) {
                                var timeoutId = window.setTimeout(function () {
                                    pendingMainFrameIntercept = null;
                                    setStatus('access', '未收到回调', 'error');
                                    reject(new Error('未在超时时间内收到 Kotlin 拦截回调；如果页面已离开测试页，说明访问未被拦截。'));
                                }, 1600);

                                pendingMainFrameIntercept = function (payload) {
                                    window.clearTimeout(timeoutId);
                                    resolve({
                                        blocked: true,
                                        by: 'Kotlin RequestInterceptor',
                                        targetUrl: targetUrl,
                                        payload: payload
                                    });
                                };

                                window.location.assign(targetUrl);
                            });
                        });
                    }

                    function runDiagnosis() {
                        appendLog('INFO', '开始执行一键诊断');
                        refreshBridgeStatus();
                        return getAppPath()
                            .then(getHomePath)
                            .then(getSeparator)
                            .then(getSpaceInfo)
                            .then(getLightTheme)
                            .then(getDarkTheme)
                            .then(getCurrentThemeMode)
                            .then(getCurrentTheme)
                            .then(testMainFrameNavigationGuard)
                            .then(function () {
                                appendLog('OK', '一键诊断完成');
                            })
                            .catch(function () {
                            });
                    }

                    function bindAction(id, handler) {
                        var element = document.getElementById(id);
                        if (!element) {
                            return;
                        }
                        element.addEventListener('click', function () {
                            Promise.resolve(handler()).catch(function () {
                            });
                        });
                    }

                    bindAction('action-diagnose', runDiagnosis);
                    bindAction('action-refresh', refreshBridgeStatus);
                    bindAction('action-app-path', getAppPath);
                    bindAction('action-home-path', getHomePath);
                    bindAction('action-separator', getSeparator);
                    bindAction('action-space', getSpaceInfo);
                    bindAction('action-light-theme', getLightTheme);
                    bindAction('action-dark-theme', getDarkTheme);
                    bindAction('action-current-theme', getCurrentTheme);
                    bindAction('action-theme-mode', getCurrentThemeMode);
                    bindAction('action-navigation', testMainFrameNavigationGuard);
                    bindAction('action-clear-log', clearLog);

                    renderStatus();
                    updateTimestamp();
                    appendLog('INFO', '测试页已加载，正在等待桥接注入');

                    var pollCount = 0;
                    var pollTimer = window.setInterval(function () {
                        pollCount += 1;
                        var snapshot = refreshBridgeStatus();
                        if (snapshot.fileManager || pollCount >= 60) {
                            window.clearInterval(pollTimer);
                            if (!snapshot.fileManager) {
                                appendLog('WARN', '在轮询窗口内未检测到桥接注入，请手动点击“刷新桥接状态”重试');
                            }
                        }
                    }, 250);
                })();
            </script>
        </body>
        </html>
    """.trimIndent()
}
