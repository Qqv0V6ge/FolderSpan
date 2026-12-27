#!/usr/bin/env node
// Disposable fixtures only: node scripts/verify_webui_browser.cjs fixtures.json output-dir
// See start_webui_fixtures.py. No dependency installation or production credentials are required.
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { launchFixtureBrowser, signIn, seedFixtureSettings } = require('./webui_fixture_browser.cjs');
const { observePlatform, fixtureCommand } = require('./webui_transport.cjs');

async function main() {
    const fixtures = JSON.parse(await fs.readFile(process.argv[2], 'utf8'));
    const output = path.resolve(process.argv[3] || 'build/platform-http/browser');
    await fs.mkdir(output, { recursive: true });
    const secrets = await Promise.all(fixtures.runtimes.map(r => fs.readFile(path.join(r.directory, 'secret.txt'), 'utf8')));
    const browser = await launchFixtureBrowser(fixtures.runtimes.map(runtime => runtime.url));
    const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, locale: 'en-US' });
    await context.addInitScript(() => {
        const NativeWebSocket = globalThis.WebSocket;
        const managementSockets = [];
        globalThis.WebSocket = class extends NativeWebSocket {
            constructor(...args) {
                super(...args);
                if (this.url.endsWith('/api/web-ui/socket')) managementSockets.push(this);
            }
        };
        globalThis.__webUiCloseFixtureSockets = () => managementSockets.forEach(socket => socket.close());
    });
    for (const runtime of fixtures.runtimes) {
        await context.addInitScript(seedFixtureSettings, {
            origin: runtime.url, settings: {
                'settings.app.onboarding.completed': 'true',
                'settings.app.welcomeAgreement.accepted.2.1': 'true',
                'settings.appearance.language': 'en',
                'settings.fileShare.port': String(runtime.devicePort),
                'settings.easyFileShare.port': String(runtime.sharePort),
                'settings.easyFileShare.autoStart': 'true',
                'settings.easyFileShare.sharePaths': JSON.stringify([runtime.directory + '/home/alpha.txt']),
                'settings.mcp.port': String(runtime.mcpPort),
            },
        });
    }
    const page = await context.newPage();
    const platform = observePlatform(page);
    const navigation = [];
    page.on('framenavigated', frame => { if (frame === page.mainFrame()) navigation.push(frame.url()); });
    const errors = [], requests = [], fileResponses = [], sessions = new Map(), checks = [], tokenOrigins = new Map();
    page.on('pageerror', error => errors.push(error.stack || error.message));
    platform.on('response', async response => {
        const pathname = new URL(response.url()).pathname;
        if (!pathname.startsWith('/api/web-ui/platform/files')) return;
        const status = response.status();
        const failure = status >= 400 ? await response.json().catch(() => null) : null;
        fileResponses.push({ method: response.request().method(), path: pathname, status, code: failure?.code });
    });
    page.on('request', request => {
        if (!request.url().includes('/api/web-ui/')) return;
        const headers = request.headers();
        requests.push({ method: request.method(), path: new URL(request.url()).pathname, origin: new URL(request.url()).origin,
            cookie: !!headers.cookie, token: headers['x-folderspan-webui-session'] });
    });
    const render = () => page.evaluate(() => new Promise(resolve => {
        let frames = 8;
        const tick = () => --frames ? requestAnimationFrame(tick) : resolve();
        requestAnimationFrame(tick);
    }));
    const loginHeading = page.getByRole('heading', { name: 'Sign in to FolderSpan', exact: true });
    async function login(index, trigger) {
        const runtime = fixtures.runtimes[index];
        const [response] = await Promise.all([
            page.waitForResponse(r => r.url() === runtime.url + '/api/web-ui/login' && r.request().method() === 'POST'),
            platform.waitForRequest(r => r.url().startsWith(runtime.url + '/api/web-ui/platform/files/')),
            trigger ? trigger() : signIn(page, runtime, secrets[index]),
        ]);
        assert.equal(response.status(), 200);
        const result = await response.json();
        assert.ok(result.ok && result.host?.cache && result.sessionToken, 'Runtime did not complete login');
        assert.ok(!tokenOrigins.has(result.sessionToken), 'Reauthentication must issue a fresh session');
        sessions.set(index, result);
        tokenOrigins.set(result.sessionToken, runtime.url);
        await render();
        await page.getByRole('button', { name: /alpha\.txt/ }).first().waitFor();
        const storage = await page.evaluate(() => JSON.stringify([localStorage, sessionStorage]));
        assert.ok(!storage.includes(secrets[index].trim()) && !storage.includes(result.sessionToken));
        assert.equal(await page.evaluate(() => sessionStorage.getItem('folderspan.webui.target')), null);
        checks.push(`Runtime ${index} ${trigger ? 'automatic' : 'manual'} same-origin login starts browser business`);
        console.log(checks.at(-1));
    }
    async function exit(index) {
        const runtime = fixtures.runtimes[index];
        await page.getByRole('button', { name: 'More options', exact: true }).first().click({ force: true });
        const action = page.getByRole('button', { name: 'Exit software', exact: true })
            .or(page.getByRole('menuitem', { name: 'Exit software', exact: true })).or(page.getByText('Exit software', { exact: true })).first();
        await action.waitFor();
        assert.equal(await page.getByText('Switch target', { exact: true }).count(), 0);
        const count = navigation.length;
        const [logout] = await Promise.all([
            page.waitForResponse(r => r.url() === runtime.url + '/api/web-ui/logout' && r.request().method() === 'POST'),
            page.waitForNavigation({ waitUntil: 'load' }),
            action.click({ force: true }),
        ]);
        assert.equal(logout.status(), 200, 'Exit must release the active session before closing the socket');
        await loginHeading.waitFor();
        assert.equal(navigation.length, count + 1, 'Explicit exit must reload exactly once');
        const status = await page.evaluate(async ({ token, version }) => (await fetch('/api/web-ui/platform/files/roots', {
            headers: { 'X-FolderSpan-WebUi-Session': token, 'X-FolderSpan-WebUi-Version': String(version) },
        })).status, { token: sessions.get(index).sessionToken, version: runtime.protocolVersion });
        assert.equal(status, 401, 'Old session must be rejected after exit');
        await page.reload();
        await loginHeading.waitFor();
        checks.push('Exit software clears the local login, POST logout returns 200, and old session returns 401');
    }
    async function api(index, method, suffix, body) {
        const { url: origin, protocolVersion } = fixtures.runtimes[index];
        assert.equal(new URL(page.url()).origin, origin);
        if (!suffix.startsWith('platform/files/content?')) {
            return page.evaluate(fixtureCommand, { origin, protocolVersion, secret: secrets[index].trim(), method, suffix, body });
        }
        return page.evaluate(async ({ origin, protocolVersion, token, method, suffix, body }) => {
            const reply = await fetch(origin + '/api/web-ui/' + suffix, {
                method, credentials: 'omit', headers: { 'X-FolderSpan-WebUi-Session': token, 'X-FolderSpan-WebUi-Version': String(protocolVersion),
                    ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
                body: body === undefined ? undefined : JSON.stringify(body),
            });
            const bytes = new Uint8Array(await reply.arrayBuffer());
            return { status: reply.status, text: new TextDecoder().decode(bytes), bytes: Array.from(bytes) };
        }, { origin, protocolVersion, token: sessions.get(index).sessionToken, method, suffix, body });
    }
    async function fileFlow(index) {
        const root = path.join(fixtures.runtimes[index].directory, 'home');
        const name = `浏览器 é +#-${Date.now()}.bin`;
        const bytes = Array.from({ length: 1024 * 1024 + 73 }, (_, i) => i % 251);
        await page.screenshot({ path: path.join(output, `before-files-${index}.png`) });
        await page.evaluate(({ name, bytes }) => {
            const transfer = new DataTransfer();
            transfer.items.add(new File([new Uint8Array(bytes)], name, { type: 'application/octet-stream' }));
            document.dispatchEvent(new DragEvent('drop', { dataTransfer: transfer, bubbles: true, cancelable: true }));
        }, { name, bytes });
        const destination = path.join(root, name);
        const expected = Buffer.from(bytes);
        const deadline = Date.now() + 30000;
        // Sized writes can allocate the complete destination before the last chunk arrives.
        while (!(await fs.readFile(destination).catch(error => {
            if (error.code === 'ENOENT') return null;
            throw error;
        }))?.equals(expected)) {
            assert.ok(Date.now() < deadline, 'Shared browser import did not produce the expected bytes');
            await new Promise(resolve => setTimeout(resolve, 100));
        }
        const range = await api(index, 'GET', 'platform/files/content?path=' + encodeURIComponent(destination) + '&offset=1048570&length=10');
        assert.equal(range.status, 200);
        assert.deepEqual(range.bytes, bytes.slice(1048570, 1048580));
        assert.equal((await api(index, 'POST', 'platform/files/rename', { path: root, oldName: name, newName: name + '.renamed' })).status, 200);
        assert.equal((await api(index, 'DELETE', 'platform/files?path=' + encodeURIComponent(destination + '.renamed'))).status, 200);
        assert.equal(await fs.stat(destination + '.renamed').catch(() => null), null);
        await page.screenshot({ path: path.join(output, `files-${index}.png`) });
        checks.push(`Runtime ${index} shared import task and binary chunks; WebSocket rename/delete`);
        console.log(checks.at(-1));
    }
    try {
        await page.goto(fixtures.runtimes[0].url, { waitUntil: 'load' });
        await login(0);
        await fileFlow(0);
        // A real external request must be answered by the shared handler in this browser.
        const sharing = await fetch(`http://127.0.0.1:${fixtures.runtimes[0].sharePort}/`, { signal: AbortSignal.timeout(15000) });
        assert.equal(sharing.status, 200);
        assert.equal(await sharing.text(), 'a: alpha');
        const rangeShare = await fetch(`http://127.0.0.1:${fixtures.runtimes[0].sharePort}/alpha.txt`, {
            headers: { Range: 'bytes=2-5' }, signal: AbortSignal.timeout(15000),
        });
        assert.equal(rangeShare.status, 206);
        assert.equal(await rangeShare.text(), ' alp');
        checks.push('Share listener → WebSocket callback → browser business → streamed HTTP response');
        const firstCache = sessions.get(0).host.cache;
        await login(0, () => page.reload());
        await exit(0);
        const remember = { name: 'Remember password', exact: true };
        await page.getByRole('switch', { ...remember, checked: true }).click({ force: true });
        await page.getByRole('switch', { ...remember, checked: false }).waitFor();
        await login(0);
        assert.ok(await page.evaluate(async () => {
            const storage = await import('/folderspan-webui-login.mjs');
            return await storage.read() === null;
        }), 'Opting out must leave no saved access key');
        const beforeReload = requests.length;
        await page.reload();
        await loginHeading.waitFor();
        assert.ok(!requests.slice(beforeReload).some(r => r.path === '/api/web-ui/login'));
        checks.push('Turning off Remember password leaves no saved key and reload returns to sign-in');
        const destination = fixtures.runtimes[1].url;
        await page.getByRole('textbox', { name: 'Runtime address', exact: true }).click({ force: true });
        await render();
        await page.keyboard.press('Control+A');
        await page.keyboard.insertText(destination);
        await Promise.all([
            page.waitForURL(destination + '/'),
            page.getByRole('button', { name: 'Switch target', exact: true }).click({ force: true }),
        ]);
        await page.getByRole('button', { name: 'Sign in', exact: true, disabled: true }).waitFor();
        assert.ok(!requests.some(r => r.origin === destination && r.path === '/api/web-ui/login'));
        checks.push('Editing the address opens the other HTTPS origin without submitting a secret');
        await login(1);
        await fileFlow(1);
        const ports = await page.evaluate(() => Object.entries(localStorage)
            .filter(([key]) => key.endsWith(':settings.easyFileShare.port')).map(([, value]) => value));
        assert.deepEqual(ports, [String(fixtures.runtimes[1].sharePort)]);
        checks.push('Each host has its own browser storage');
        await context.setOffline(true);
        // Chromium keeps established sockets when offline. Simulate the host disappearing.
        await page.evaluate(() => globalThis.__webUiCloseFixtureSockets());
        await page.getByRole('button', { name: 'Exit software', exact: true }).waitFor();
        assert.equal(await loginHeading.count(), 0);
        await login(1, () => context.setOffline(false));
        const secondCache = sessions.get(1).host.cache;
        await page.close();
        const deadline = Date.now() + 70000;
        while (await fs.stat(secondCache).catch(() => null)) {
            assert.ok(Date.now() < deadline, 'Page-close lease did not release the session cache');
            await new Promise(resolve => setTimeout(resolve, 500));
        }
        assert.equal(await fs.stat(firstCache).catch(() => null), null);
        checks.push('Management socket interruption, offline login recovery and page-close resource lease');
        for (const request of requests) {
            assert.equal(request.cookie, false);
            if (request.token) {
                assert.equal(tokenOrigins.get(request.token), request.origin, 'Session credential sent to the wrong Runtime');
            }
        }
        assert.ok(platform.sockets.length >= 3, '登录后应使用管理 WebSocket');
        assert.ok(!requests.some(request => request.path === '/api/web-ui/events'), '管理长轮询应已移除');
        assert.deepEqual(errors, []);
        await fs.writeFile(path.join(output, 'result.json'), JSON.stringify({ passed: true, checks, requestCount: requests.length }, null, 2));
        console.log(JSON.stringify({ passed: true, checks }));
    } catch (error) {
        if (!page.isClosed()) {
            await page.screenshot({ path: path.join(output, 'failure.png') }).catch(() => {});
            await fs.writeFile(path.join(output, 'failure-dom.txt'), await page.locator('body').ariaSnapshot().then(tree => secrets.reduce((s, key) => s.replaceAll(key.trim(), '[redacted]'), tree)).catch(() => ''));
        }
        await fs.writeFile(path.join(output, 'failure.json'), JSON.stringify({ message: error.message, errors, checks, navigation, requests: requests.map(({token, ...request}) => request), fileResponses }, null, 2));
        throw error;
    } finally { await browser.close(); }
}
main().catch(error => { console.error(error); process.exitCode = 1; });
