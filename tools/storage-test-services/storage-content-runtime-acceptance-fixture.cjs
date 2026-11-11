#!/usr/bin/env node
'use strict';
// Private test configuration only; all storage and crypto remain in the real Runtime.
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const { randomBytes } = require('node:crypto');
function readPrivate(file) {
    const stat = fs.statSync(file);
    if (!stat.isFile() || (stat.mode & 0o077) !== 0) throw new Error('private-file-permissions');
    return fs.readFileSync(file, 'utf8');
}
function parsePrivate(file) {
    try { return JSON.parse(readPrivate(file)); } catch { throw new Error('private-config-invalid'); }
}
function loopback(origin) {
    return ['127.0.0.1', 'localhost', '[::1]'].includes(new URL(origin).hostname);
}
const [fixtureFile, originText, keyFile, outputText] = process.argv.slice(2);
if (!fixtureFile || !originText || !keyFile) {
    console.error('Usage: node fixture.cjs PRIVATE_FIXTURES RUNTIME_ORIGIN PRIVATE_KEY_FILE [PRIVATE_STATE_FILE]');
    process.exit(64);
}
let server;
try {
    const runtimeUrl = new URL(originText);
    if (runtimeUrl.username || runtimeUrl.password || (!loopback(runtimeUrl.origin) && runtimeUrl.protocol !== 'https:')) throw new Error('protected-runtime-required');
    const runtimeOrigin = runtimeUrl.origin;
    const fixtures = parsePrivate(fixtureFile);
    // These providers use formally authorized Runtime accounts; the browser needs no native credential material.
    for (const key of ['GoogleDrive', 'Dropbox', 'Nextcloud']) {
        if (fixtures[key]) delete fixtures[key].credential;
    }
    const match = [...readPrivate(keyFile).matchAll(/\bfwui_[A-Za-z0-9_-]{20,}\b/g)].at(-1);
    if (!match) throw new Error('runtime-key-missing');
    const runtimeSecret = match[0];
    const capability = randomBytes(32).toString('base64url');
    const allowed = new Set((process.env.FOLDERSPAN_KARMA_ORIGINS || 'http://localhost:9876,http://127.0.0.1:9876').split(',').map(text => {
        const url = new URL(text);
        if (!loopback(url.origin) || !['http:', 'https:'].includes(url.protocol)) throw new Error('karma-origin-invalid');
        return url.origin;
    }));
    const stateFile = path.resolve(outputText || path.join(path.dirname(fixtureFile), 'runtime-browser-fixture-state.json'));
    const reportFile = path.join(path.dirname(stateFile), 'runtime-browser-acceptance-results.json');
    const stat = fs.statSync(path.dirname(stateFile));
    if (!stat.isDirectory() || (stat.mode & 0o077) !== 0) throw new Error('private-state-directory-required');
    // Ordinary task-owned output, outside Runtime's protected application cache/data directories.
    const localDownloadRoot = fs.mkdtempSync(path.join(path.dirname(stateFile), 'runtime-browser-downloads-'));
    fs.chmodSync(localDownloadRoot, 0o700);
    const caseFixtures = { ftpPassive:'FTP', ftpActive:'FTP', ftpsPassive:'FTPS', ftpsActive:'FTPS',
        sftpPassword:'SFTP', sftpPrivateKey:'SFTP_KEY', smb:'SMB', nfsV3:'NFS3', nfsV4:'NFS4',
        webDav:'WebDAV', s3:'S3', googleDrive:'GoogleDrive', dropbox:'Dropbox', nextcloud:'Nextcloud', seafile:'Seafile' };
    const enabledCases = [], skippedCases = [];
    for (const [name, key] of Object.entries(caseFixtures)) {
        const fixture = fixtures[key];
        const reason = !fixture ? 'No disposable service fixture' :
            ['GoogleDrive','Dropbox','Nextcloud'].includes(key) && !fixture.runtimeAccountId ? 'Runtime authorization unavailable' : '';
        if (reason) skippedCases.push({ case: name, reason }); else enabledCases.push(name);
    }
    const results = skippedCases.map(value => ({ ...value, status: 'skipped', elapsedMs: 0 }));
    const cases = new Set(['ftpPassive', 'ftpActive', 'ftpsPassive', 'ftpsActive', 'sftpPassword', 'sftpPrivateKey',
        'smb', 'nfsV3', 'nfsV4', 'webDav', 's3', 'googleDrive', 'dropbox', 'nextcloud', 'seafile']);
    const write = (file, value) => {
        fs.writeFileSync(file, JSON.stringify(value, null, 2), { mode: 0o600 }); fs.chmodSync(file, 0o600);
    };
    write(reportFile, { scope: 'Real browser public Network through Runtime', results });
    server = http.createServer((request, response) => {
        const origin = request.headers.origin;
        if (!allowed.has(origin) || request.headers.host !== '127.0.0.1:' + server.address().port || request.socket.remoteAddress !== '127.0.0.1') {
            response.writeHead(403, { 'Cache-Control': 'no-store' }); response.end(); return;
        }
        const headers = {
            'Access-Control-Allow-Origin': origin, 'Vary': 'Origin', 'Cache-Control': 'no-store', 'Pragma': 'no-cache',
            'Content-Type': 'application/json', 'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
            'Access-Control-Allow-Headers': 'Content-Type',
        };
        const base = '/' + capability;
        const route = request.url.split('?')[0];
        if (route !== base + '/plan' && route !== base + '/results') { response.writeHead(404, headers); response.end('{}'); return; }
        if (request.method === 'OPTIONS') { response.writeHead(204, headers); response.end(); return; }
        if (request.method === 'GET' && route === base + '/plan') {
            response.writeHead(200, headers); response.end(JSON.stringify({ runtimeOrigin, runtimeSecret, fixtures, localDownloadRoot }));
        } else if (request.method === 'POST' && route === base + '/results') {
            let body = '';
            request.on('data', bytes => { body += bytes; if (body.length > 4096) request.destroy(); });
            request.on('end', () => {
                try {
                    const value = JSON.parse(body);
                    if (!cases.has(value.case) || !['passed', 'skipped', 'failed'].includes(value.status) ||
                        typeof value.elapsedMs !== 'number' || !Number.isFinite(value.elapsedMs) ||
                        !/^[A-Za-z0-9_ .:-]{0,200}$/.test(value.reason || '')) throw new Error();
                    results.push({ case: value.case, status: value.status, elapsedMs: value.elapsedMs, reason: value.reason || '', recordedAt: new Date().toISOString() });
                    write(reportFile, { scope: 'Real browser public Network through Runtime', results });
                    response.writeHead(200, headers); response.end('true');
                } catch { response.writeHead(400, headers); response.end('{}'); }
            });
        } else { response.writeHead(405, headers); response.end('{}'); }
    });
    server.listen(0, '127.0.0.1', () => {
        const base = 'http://127.0.0.1:' + server.address().port + '/' + capability;
        write(stateFile, { url: base + '/plan', resultsUrl: base + '/results', pid: process.pid, runtimeOrigin,
            testClass: 'com.folderspan.service.network.NetworkContentEncryptionRuntimeAcceptanceBrowserTest',
            enabledCases, skippedCases, createdAt: new Date().toISOString() });
        console.log('Runtime acceptance fixture ready; private state file: ' + stateFile);
    });
    const close = () => server.close(() => process.exit(0));
    process.once('SIGINT', close); process.once('SIGTERM', close);
    setTimeout(close, 2 * 60 * 60 * 1000).unref();
} catch (error) {
    console.error('Runtime acceptance fixture failed (' + error.name + ')'); process.exitCode = 1;
    if (server) server.close();
}
