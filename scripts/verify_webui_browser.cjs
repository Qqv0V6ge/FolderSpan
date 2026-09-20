#!/usr/bin/env node
// Run against disposable local fixtures: node scripts/verify_webui_browser.cjs fixtures.json output-dir
// fixtures: { site: { url }, runtimes: [{ url, directory }, { url, directory }] }
// Each runtime directory has home/ and a private secret.txt. Requires an installed Playwright + Chromium.
// FOLDERSPAN_PLAYWRIGHT may point to an existing Playwright installation; no dependency is installed here.
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const http = require('node:http');
const { once } = require('node:events');
const { createHash } = require('node:crypto');
const { chromium } = require(process.env.FOLDERSPAN_PLAYWRIGHT || 'playwright');

async function main() {
    const fixtures = JSON.parse(await fs.readFile(process.argv[2], 'utf8'));
    const output = path.resolve(process.argv[3] || 'build/webui-browser');
    await fs.mkdir(output, { recursive: true });
    const secrets = await Promise.all(fixtures.runtimes.map(r => fs.readFile(path.join(r.directory, 'secret.txt'), 'utf8')));
    const browser = await chromium.launch({ executablePath: process.env.FOLDERSPAN_CHROMIUM,
        args: ['--enable-unsafe-swiftshader'] });
    const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, locale: 'en-US' });
    const page = await context.newPage();
    const sockets = [], requests = [], errors = [], tokens = new Map(), inspections = [];
    let activeSocket;
    page.on('pageerror', e => errors.push(e.name));
    page.on('request', request => {
        if (!request.url().includes('/api/web-ui/')) return;
        inspections.push((async () => {
            const headers = await request.allHeaders();
            const origin = new URL(request.url()).origin;
            const target = fixtures.runtimes.findIndex(r => r.url === origin);
            const credentialsLeaked = target >= 0 && fixtures.runtimes.some((r, i) => i !== target && (
                request.postData()?.includes(secrets[i].trim()) ||
                (tokens.has(r.url) && headers['x-folderspan-webui-session'] === tokens.get(r.url))
            ));
            requests.push({ method: request.method(), url: request.url(), cookie: !!headers.cookie, credentialsLeaked });
        })());
    });
    page.on('websocket', socket => {
        activeSocket = socket;
        const record = { url: socket.url(), sent: 0, received: 0, closed: false };
        sockets.push(record);
        socket.on('framesent', () => record.sent++);
        socket.on('framereceived', () => record.received++);
        socket.on('close', () => { record.closed = true; });
    });
    // Compose renders to canvas. Fixed viewport coordinates are verified by screenshots;
    // allow its dialog transition to finish before the next interaction.
    const render = () => page.evaluate(() => new Promise(resolve => {
        let frames = 16;
        const tick = () => --frames ? requestAnimationFrame(tick) : resolve();
        requestAnimationFrame(tick);
    }));
    const click = async (x, y) => { await page.mouse.click(x, y); await render(); };
    const fill = async (x, y, value) => {
        await page.mouse.click(x, y);
        await render(); // Compose must receive focus before Ctrl+A selects the field contents.
        await page.keyboard.press('Control+A');
        await page.keyboard.insertText(value);
        await render();
    };
    const loaded = async () => { await page.waitForLoadState('networkidle'); await render(); };
    const onboard = async () => { await click(127, 852); await click(1069, 853); await click(48, 862); };
    const loginTitle = () => page.getByRole('heading', { name: 'Sign in to FolderSpan', exact: true });
    async function fillLoginField(index, value) {
        // Compose's semantic DOM sits under its canvas; the canvas receives the real pointer event.
        await page.getByRole('textbox').nth(index).click({ force: true });
        await render();
        await page.keyboard.press('Control+A');
        await page.keyboard.insertText(value);
        await render();
    }
    async function select(url) {
        await loginTitle().waitFor({ state: 'visible' });
        assert.equal(await loginTitle().count(), 1);
        await fillLoginField(0, url);
        await Promise.all([page.waitForEvent('load'), page.getByRole('button', { name: 'Switch target', exact: true }).click({ force: true })]);
        await loaded();
        assert.equal(await page.evaluate(() => sessionStorage.getItem('folderspan.webui.target')), url);
    }
    async function login(index) {
        await fillLoginField(1, secrets[index].trim());
        const baseline = page.waitForEvent('websocket', { timeout: 15_000 })
            .then(socket => socket.waitForEvent('framesent', {
                predicate: event => Buffer.from(event.payload).includes(Buffer.from('acknowledge')),
                timeout: 15_000,
            }));
        const response = page.waitForResponse(r => r.url() === fixtures.runtimes[index].url + '/api/web-ui/login');
        const [authenticated] = await Promise.all([response, baseline,
            page.getByRole('button', { name: 'Sign in', exact: true }).click({ force: true })]);
        assert.equal(authenticated.status(), 200);
        tokens.set(fixtures.runtimes[index].url, (await authenticated.json()).sessionToken);
        // Compose may retain a stale dialog semantics node after its canvas content disappears.
        // The client's acknowledgement confirms that the initial runtime state was applied.
        await render();
        assert.equal(sockets.at(-1).url, fixtures.runtimes[index].url.replace('http', 'ws') + '/api/web-ui/session');
        assert.equal(sockets.at(-1).closed, false);
    }
    async function checkFiles(index) {
        const runtime = fixtures.runtimes[index];
        const createdName = `browser-created-${Date.now()}.txt`;
        await click(1250, 31);
        await fill(515, 445, path.join(runtime.directory, 'home'));
        const navigated = activeSocket.waitForEvent('framereceived', {
            predicate: event => Buffer.from(event.payload).includes(Buffer.from(path.join(runtime.directory, 'home'))),
        });
        await click(858, 514);
        await navigated; await render();
        await click(1221, 856);
        await fill(515, 415, createdName);
        await click(422, 475);
        await click(857, 548);
        const deadline = Date.now() + 5_000;
        while (!(await fs.stat(path.join(runtime.directory, 'home', createdName)).catch(() => null))) {
            assert.ok(Date.now() < deadline, 'The runtime did not create the file');
            await new Promise(resolve => setTimeout(resolve, 50));
        }
        assert.equal((await fs.stat(path.join(runtime.directory, 'home', createdName))).size, 0);
        const name = '文件 é +#.txt';
        const content = `runtime-${index}: browser upload`;
        const uploaded = page.waitForResponse(r => r.url().includes('/api/web-ui/files?') && r.request().method() === 'PUT');
        await page.evaluate(({ name, content }) => {
            const transfer = new DataTransfer();
            transfer.items.add(new File([content], name, { type: 'text/plain' }));
            document.dispatchEvent(new DragEvent('drop', { dataTransfer: transfer, bubbles: true, cancelable: true }));
        }, { name, content });
        assert.equal((await uploaded).status(), 200);
        assert.equal(await fs.readFile(path.join(runtime.directory, 'home', name), 'utf8'), content);
        const download = await page.evaluate(async ({ origin, file, token }) => {
            const url = origin + '/api/web-ui/files?protocol=Local&path=' + encodeURIComponent(file);
            const headers = { 'X-FolderSpan-WebUi-Session': token };
            const response = await fetch(url, { headers, credentials: 'omit' });
            const range = await fetch(url, { headers: { ...headers, Range: 'bytes=0-6' }, credentials: 'omit' });
            const denied = await fetch(url, { credentials: 'omit' });
            const invalidEndpoints = [];
            for (const endpoint of ['', '&protocol=invalid', '&protocol=Local&sourceId=wrong',
                '&protocol=Network&sourceId=missing', '&protocol=Share&sourceId=expired']) {
                for (const method of ['GET', 'PUT']) {
                    const failed = await fetch(origin + '/api/web-ui/files?path=' + encodeURIComponent(file) +
                        endpoint + '&fileSize=3&offset=0', {
                        method, headers, credentials: 'omit', body: method === 'PUT' ? 'bad' : undefined,
                    });
                    invalidEndpoints.push({ endpoint, method, status: failed.status, code: (await failed.json()).code });
                }
            }
            return { status: response.status, text: await response.text(), range: range.status,
                rangeText: await range.text(), contentRange: range.headers.get('content-range'),
                denied: denied.status, invalidEndpoints };
        }, { origin: runtime.url, file: path.join(runtime.directory, 'home', name), token: tokens.get(runtime.url) });
        assert.equal(download.status, 200);
        assert.equal(download.text, content);
        assert.equal(download.range, 206);
        assert.equal(download.rangeText, content.slice(0, 7));
        assert.ok(download.contentRange.startsWith('bytes 0-6/'));
        assert.equal(download.denied, 401);
        for (const invalid of download.invalidEndpoints) {
            const unavailable = invalid.endpoint.includes('missing') || invalid.endpoint.includes('expired');
            assert.equal(invalid.status, unavailable ? 409 : 400, JSON.stringify(invalid));
            assert.equal(invalid.code, unavailable ? 'not_connected' : 'invalid_argument');
        }
        assert.equal(await fs.readFile(path.join(runtime.directory, 'home', name), 'utf8'), content,
            'An invalid or unavailable endpoint must not mutate a same-named Local file');
        await page.screenshot({ path: path.join(output, `runtime-${index}.png`) });
    }
    async function createFile(index, name) {
        await click(1221, 856);
        await fill(515, 415, name);
        await click(422, 475);
        await click(857, 548);
        const deadline = Date.now() + 5_000;
        while (!(await fs.stat(path.join(fixtures.runtimes[index].directory, 'home', name)).catch(() => null))) {
            assert.ok(Date.now() < deadline, 'Control command did not create its runtime file');
            await new Promise(resolve => setTimeout(resolve, 50));
        }
    }
    async function checkConnectionRecoveryAndTransfer() {
        const runtime = fixtures.runtimes[1];
        let connections = 0, baselines = 0, droppedHeartbeats = 0;
        // Keep real control traffic flowing but drop heartbeat responses on the first connection.
        // Ordinary snapshots must not mask a missing heartbeat acknowledgement.
        await page.routeWebSocket('**/api/web-ui/session', route => {
            const number = ++connections;
            const server = route.connectToServer();
            let initial = true;
            server.onMessage(message => {
                if (number === 1 && Buffer.from(message).includes(Buffer.from('heartbeatAck'))) {
                    droppedHeartbeats++;
                    return;
                }
                route.send(message);
                if (initial) { baselines++; initial = false; }
            });
        });
        await page.reload(); await loaded();
        await login(1);
        const synced = Date.now() + 10_000;
        while (baselines < 1) {
            assert.ok(Date.now() < synced, 'Initial state did not arrive');
            await new Promise(resolve => setTimeout(resolve, 50));
        }
        await render();
        await click(1250, 31); await fill(515, 445, path.join(runtime.directory, 'home')); await click(858, 514);
        const largePath = path.join(runtime.directory, 'home', `large-${Date.now()}.bin`);
        const chunk = Buffer.alloc(64 * 1024, 0x5a), size = chunk.length * 256;
        const target = new URL('/api/web-ui/files', runtime.url);
        target.search = new URLSearchParams({ protocol: 'Local', sourceId: '', path: largePath, fileSize: String(size), offset: '0' });
        const upload = http.request(target, { method: 'PUT', headers: {
            'X-FolderSpan-WebUi-Session': tokens.get(runtime.url), 'Content-Length': size,
        } });
        const response = once(upload, 'response').then(async ([reply]) => {
            assert.equal(reply.statusCode, 200);
            for await (const ignored of reply) { /* Drain the response before finishing. */ }
        });
        let uploadFinished = false;
        const sending = (async () => {
            try {
                for (let i = 0; i < 256; i++) {
                    if (!upload.write(chunk)) await once(upload, 'drain');
                    await new Promise(resolve => setTimeout(resolve, 25));
                }
                upload.end(); await response; uploadFinished = true;
            } finally { upload.destroy(); }
        })();
        try {
            await createFile(1, `during-transfer-${Date.now()}.txt`);
            assert.equal(uploadFinished, false, 'The control command must complete during the transfer');
            await sending;
        } finally { upload.destroy(); await sending.catch(() => {}); }
        const expected = createHash('sha256');
        for (let i = 0; i < 256; i++) expected.update(chunk);
        assert.equal(createHash('sha256').update(await fs.readFile(largePath)).digest('hex'), expected.digest('hex'));
        const deadline = Date.now() + 22_000;
        for (let i = 0; i < 3 && baselines < 2; i++) {
            // Each successful file command produces normal incoming control traffic.
            await createFile(1, `before-reconnect-${Date.now()}.txt`);
            await new Promise(resolve => setTimeout(resolve, 3_000));
        }
        while (baselines < 2 && Date.now() < deadline) await new Promise(resolve => setTimeout(resolve, 50));
        assert.ok(droppedHeartbeats > 0);
        assert.equal(connections, 2, 'A missing heartbeat reply must replace the connection');
        assert.equal(baselines, 2, 'Reconnection must receive a new baseline');
        await page.keyboard.press('Escape'); await render();
        await createFile(1, `after-reconnect-${Date.now()}.txt`);
        await page.screenshot({ path: path.join(output, 'heartbeat-reconnected.png') });
        return { connections, baselines, droppedHeartbeats, concurrentTransferBytes: size, sha256Verified: true };
    }
    try {
        const cdp = await context.newCDPSession(page);
        await cdp.send('Network.enable');
        await cdp.send('Network.setCookieControls', { enableThirdPartyCookieRestriction: true,
            disableThirdPartyCookieMetadata: true, disableThirdPartyCookieHeuristics: true });
        // localhost C and 127.0.0.1 A/B are different sites, not merely different ports.
        const site = fixtures.site.url.replace('127.0.0.1', 'localhost');
        await page.goto(site); await loaded();
        await loginTitle().waitFor({ state: 'visible' });
        assert.equal(await page.getByRole('textbox').first().textContent(), 'http://127.0.0.1:12043');
        // Old standalone preferences must also require runtime login.
        await page.evaluate(() => sessionStorage.setItem('folderspan.webui.target', ''));
        await page.reload(); await loaded();
        await loginTitle().waitFor({ state: 'visible' });
        assert.equal(await page.getByText('Use standalone Web', { exact: true }).count(), 0);
        await Promise.all(inspections);
        assert.ok(requests.every(r => r.url.endsWith('/api/web-ui/bootstrap')));
        assert.equal(sockets.length, 0);
        for (const [width, height] of [[360, 800], [640, 360], [720, 900], [1024, 768], [1366, 900], [1600, 900]]) {
            await page.setViewportSize({ width, height }); await render();
            await page.screenshot({ path: path.join(output, `login-${width}x${height}.png`) });
            if (height === 360) {
                await page.mouse.move(width / 2, height / 2);
                await page.mouse.wheel(0, 800); await render();
                const button = await page.getByRole('button', { name: 'Sign in', exact: true }).boundingBox();
                assert.ok(button && button.y >= 0 && button.y + button.height <= height);
                await page.screenshot({ path: path.join(output, 'login-short-scrolled.png') });
                await page.mouse.wheel(0, -800); await render();
            }
        }
        await page.setViewportSize({ width: 1280, height: 900 }); await render();
        await page.screenshot({ path: path.join(output, 'runtime-login.png') });
        await fillLoginField(1, 'draft-secret-to-clear');
        await fillLoginField(0, 'http://invalid.example/path');
        await page.getByRole('button', { name: 'Switch target', exact: true }).click({ force: true });
        await render();
        assert.equal(await page.evaluate(() => sessionStorage.getItem('folderspan.webui.target')), '');
        assert.equal(await page.getByRole('textbox').first().textContent(), 'http://invalid.example/path');
        await page.screenshot({ path: path.join(output, 'runtime-login-invalid-address.png') });
        await fillLoginField(0, 'http://127.0.0.1:12043');
        assert.equal(await page.getByRole('textbox').nth(1).textContent(), '');
        await select(fixtures.runtimes[0].url);
        await fillLoginField(1, 'invalid-access-secret');
        const deniedLogin = page.waitForResponse(r => r.url() === fixtures.runtimes[0].url + '/api/web-ui/login');
        const [denied] = await Promise.all([deniedLogin, page.getByRole('button', { name: 'Sign in', exact: true }).click({ force: true })]);
        assert.equal(denied.status(), 401);
        await render();
        assert.equal(sockets.length, 0);
        assert.equal(await loginTitle().count(), 1);
        await login(0); await onboard(); await checkFiles(0);
        let releaseOldResponse, accepted;
        const oldResponse = new Promise(resolve => { releaseOldResponse = resolve; });
        const oldAccepted = new Promise(resolve => { accepted = resolve; });
        const lateName = `late-response-${Date.now()}.txt`;
        await page.route('**/api/web-ui/files?**', async route => {
            if (!route.request().url().includes(lateName)) return route.continue();
            const response = await route.fetch();
            accepted();
            await oldResponse;
            await route.fulfill({ response }).catch(() => {}); // Reload may already have cancelled the request.
        });
        await page.evaluate(name => {
            const transfer = new DataTransfer();
            transfer.items.add(new File(['accepted by A'], name));
            document.dispatchEvent(new DragEvent('drop', { dataTransfer: transfer, bubbles: true, cancelable: true }));
        }, lateName);
        await Promise.race([oldAccepted, new Promise((_, reject) => setTimeout(() => reject(new Error('A upload did not arrive')), 10_000))]);
        await click(332, 31);
        await page.screenshot({ path: path.join(output, 'runtime-menu-attached.png') });
        await click(450, 232);
        await loginTitle().waitFor({ state: 'visible' });
        await page.screenshot({ path: path.join(output, 'runtime-login-switch.png') });
        await select(fixtures.runtimes[1].url);
        assert.ok(sockets.every(s => s.closed));
        await login(1);
        releaseOldResponse();
        await page.unroute('**/api/web-ui/files?**');
        assert.equal(await fs.readFile(path.join(fixtures.runtimes[0].directory, 'home', lateName), 'utf8'), 'accepted by A');
        assert.equal(await fs.stat(path.join(fixtures.runtimes[1].directory, 'home', lateName)).catch(() => null), null);
        await checkFiles(1);
        await Promise.all(inspections);
        const count = requests.length;
        // Observe beyond the previous two-second HTTP polling period.
        await page.waitForTimeout(4_500);
        await Promise.all(inspections);
        assert.equal(requests.length, count);
        assert.ok(requests.every(r => !r.cookie && !r.credentialsLeaked));
        assert.equal(errors.length, 0);
        const stored = await page.evaluate(() => JSON.stringify({ local: { ...localStorage }, session: { ...sessionStorage } }));
        assert.ok([...tokens.values(), ...secrets.map(s => s.trim())].every(secret => !stored.includes(secret)));
        // The same files served by A must still allow direct authentication to B.
        await page.goto(fixtures.runtimes[0].url); await loaded();
        await loginTitle().waitFor({ state: 'visible' });
        assert.equal(await page.getByRole('textbox').first().textContent(), fixtures.runtimes[0].url);
        await select(fixtures.runtimes[1].url);
        await login(1); await onboard(); await checkFiles(1);
        await Promise.all(inspections);
        assert.ok(requests.every(r => !r.cookie && !r.credentialsLeaked));
        assert.equal(errors.length, 0);
        await page.screenshot({ path: path.join(output, 'hosted-a-controls-b.png') });
        const recovery = await checkConnectionRecoveryAndTransfer();
        await fs.writeFile(path.join(output, 'result.json'), JSON.stringify({ passed: true, thirdPartyCookiesBlocked: true,
            sockets, requests, errors, recovery }, null, 2));
        console.log('PASS: C → A/B and A → B login, socket isolation, create, UTF-8 upload, download/range, invalid endpoint isolation, no-token 401, no HTTP polling, no stored credentials');
    } catch (error) {
        await page.screenshot({ path: path.join(output, 'failure.png') }).catch(() => {});
        await fs.writeFile(path.join(output, 'failure.json'), JSON.stringify({ sockets, requests, errors }, null, 2));
        throw error;
    } finally {
        await context.close();
        await browser.close();
    }
}
main().catch(error => { console.error(error); process.exitCode = 1; });
