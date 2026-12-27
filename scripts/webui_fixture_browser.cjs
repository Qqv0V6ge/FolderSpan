// Only trust the disposable loopback hosts' current public keys in this test browser.
const assert = require('node:assert/strict');
const { X509Certificate, createHash } = require('node:crypto');
const { once } = require('node:events');
const tls = require('node:tls');
const { chromium } = require(process.env.FOLDERSPAN_PLAYWRIGHT || 'playwright');

async function fixturePin(origin) {
    const { port } = new URL(origin);
    assert.equal(origin, 'https://127.0.0.1:' + port);
    const socket = tls.connect({ host: '127.0.0.1', port, rejectUnauthorized: false });
    try {
        socket.setTimeout(5000, () => socket.destroy(new Error('Fixture TLS handshake timeout')));
        await once(socket, 'secureConnect');
        const cert = new X509Certificate(socket.getPeerCertificate().raw);
        const key = cert.publicKey.export({ type: 'spki', format: 'der' });
        return createHash('sha256').update(key).digest('base64');
    } finally {
        socket.destroy();
    }
}

async function launchFixtureBrowser(origins) {
    const pins = await Promise.all(origins.map(fixturePin));
    return chromium.launch({ executablePath: process.env.FOLDERSPAN_CHROMIUM,
        args: ['--enable-unsafe-swiftshader', '--ignore-certificate-errors-spki-list=' + pins.join(',')] });
}

async function signIn(page, runtime, secret) {
    await page.getByRole('heading', { name: 'Sign in to FolderSpan', exact: true }).waitFor();
    assert.equal(new URL(page.url()).origin, runtime.url);
    await page.getByRole('textbox', { name: 'Access secret', exact: true }).click({ force: true });
    await page.waitForFunction(() => {
        let active = document.activeElement;
        while (active?.shadowRoot?.activeElement) active = active.shadowRoot.activeElement;
        return active?.isContentEditable || /^(INPUT|TEXTAREA)$/.test(active?.tagName);
    });
    await page.keyboard.insertText(secret.trim());
    const button = page.getByRole('button', { name: 'Sign in', exact: true, disabled: false });
    await button.click({ timeout: 5000, force: true });
}

// Seed only the disposable host namespace selected by the actual, unmodified login response.
function seedFixtureSettings({origin, settings}) {
    if (location.origin !== origin) return;
    const fetch = globalThis.fetch.bind(globalThis);
    globalThis.fetch = async (...args) => {
        const response = await fetch(...args);
        if (response.ok && response.url === origin + '/api/web-ui/login') {
            const {host} = await response.clone().json();
            const id = host.deviceId;
            const identity = `${origin.length}:${origin}:${id.length}:${id}:${host.fingerprint}`;
            const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(identity));
            const scope = 'host:' + Array.from(new Uint8Array(hash), byte => byte.toString(16).padStart(2, '0')).join('');
            const prefix = `runtime:${scope.length}:${scope}:`;
            for (const [key, value] of Object.entries(settings)) {
                if (localStorage.getItem(prefix + key) === null) localStorage.setItem(prefix + key, value);
            }
        }
        return response;
    };
}

module.exports = { fixturePin, launchFixtureBrowser, signIn, seedFixtureSettings };
