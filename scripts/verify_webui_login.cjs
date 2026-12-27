#!/usr/bin/env node
// Run against a disposable loopback host. The login screen must render without a session.
const assert = require('node:assert/strict');
const { performance } = require('node:perf_hooks');
const { launchFixtureBrowser } = require('./webui_fixture_browser.cjs');

async function main() {
    const url = new URL(process.argv[2]);
    assert.equal(url.hostname, '127.0.0.1');
    assert.equal(url.href, `http://127.0.0.1:${url.port}/`);
    const secure = 'https://' + url.host;
    const browser = await launchFixtureBrowser([secure]);
    try {
        for (const width of [1100, 380]) {
            const page = await browser.newPage({ locale: 'en-US', viewport: { width, height: 820 } });
            let errors = 0;
            page.on('pageerror', () => errors++);
            const start = performance.now();
            const entry = width === 1100 ? '/' : '/index.html?source=fixture&lang=en';
            const response = await page.goto(url.origin + entry, { waitUntil: 'commit', timeout: 30000 });
            assert.equal(response?.status(), 200);
            const redirect = await response.request().redirectedFrom()?.response();
            assert.equal(redirect?.status(), 307);
            assert.equal(redirect.headers().location, secure + entry);
            assert.equal(page.url(), secure + entry);
            assert.ok(await page.evaluate(() => isSecureContext && !!crypto.subtle));
            // Compose publishes its accessible names over several frames.
            await Promise.all([
                page.getByRole('button', { name: 'Sign in', exact: true }),
                page.getByRole('textbox', { name: 'Runtime address', exact: true }),
                page.getByRole('textbox', { name: 'Access secret', exact: true }),
                page.getByRole('switch', { name: 'Remember password', exact: true, checked: true }),
                page.getByRole('button', { name: 'Show password', exact: true }),
                page.getByRole('heading', { name: 'Sign in to FolderSpan', exact: true }),
            ].map(element => element.waitFor({
                state: 'visible', timeout: Math.max(1, 30000 - (performance.now() - start)),
            })));
            const tree = await page.locator('body').ariaSnapshot();
            assert.match(tree, /Sign in to FolderSpan/);
            assert.match(tree, /textbox "Access secret"/);
            assert.match(tree, /Show password/);
            assert.doesNotMatch(tree, /Switch target/);
            assert.equal(await page.getByRole('textbox').count(), 2);
            assert.equal(errors, 0, 'Runtime errors before login');
            console.log(`Login ready at ${width}px in ${Math.round(performance.now() - start)}ms`);
            await page.close();
        }
    } finally {
        await browser.close();
    }
}

main().catch(error => {
    console.error(error.message);
    process.exitCode = 1;
});
