#!/usr/bin/env node
// Synthetic Runtime commands only; browser connection and content actual stay real.
const { readdirSync, existsSync } = require('node:fs');
const { join } = require('node:path');
const { homedir } = require('node:os');
const http = require('node:http');
let ws;
try { ws = require('ws'); } catch {
    const cache = join(homedir(), '.cache/yarn/v6');
    const candidates = existsSync(cache) ? readdirSync(cache).filter(name => /^npm-ws-\d/.test(name)).sort().reverse() : [];
    for (const candidate of candidates) {
        try { ws = require(join(cache, candidate, 'node_modules/ws')); break; } catch {}
    }
}
if (!ws) throw new Error('Use an already installed ws package; this fixture never downloads dependencies');
const runtimes = {};
function send(socket, header, value) {
    if (socket.readyState !== ws.OPEN) return;
    const bytes = Buffer.from(JSON.stringify(header));
    const size = Buffer.alloc(4);
    size.writeUInt32BE(bytes.length);
    const body = value === undefined ? Buffer.alloc(0) : Buffer.from(JSON.stringify(value));
    socket.send(Buffer.concat([size, bytes, body]));
}
function start(name) {
    return new Promise(resolve => {
        const httpServer = http.createServer((request, response) => {
            const headers = { 'Content-Type': 'application/json',
                'Access-Control-Allow-Origin': request.headers.origin || '*',
                'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
                'Access-Control-Allow-Headers': 'Content-Type, X-FolderSpan-WebUi-Session, X-FolderSpan-WebUi-Version' };
            const reply = value => { response.writeHead(200, headers); response.end(JSON.stringify(value)); };
            if (request.method === 'OPTIONS') { response.writeHead(204, headers); response.end(); }
            else if (request.url === '/api/web-ui/bootstrap') reply({ transport: 'websocket', protocolVersion: 1 });
            else if (request.url === '/api/web-ui/logout') reply(true);
            else if (request.url === '/api/web-ui/platform/files/content' && request.method === 'GET') {
                response.writeHead(200, { ...headers, 'Content-Type': 'application/octet-stream' });
                response.end(Buffer.from('fixture file'));
            }
            else if (request.url === '/test/stats') reply({ delayedAuthStarted: runtime.delayedAuthStarted,
                loginSockets: runtime.loginSockets.size });
            else if (request.url === '/api/web-ui/login' && request.method === 'POST') {
                let bytes = '';
                request.on('data', part => { bytes += part; if (bytes.length > 4096) request.destroy(); });
                request.on('end', () => {
                    try {
                        const input = JSON.parse(bytes);
                        if (!/^test-login-/.test(input.secret) || input.protocolVersion !== 1) throw new Error();
                        reply({ sessionToken: 'test-session-' + input.secret,
                            host: { separator: '/', home: '/', cache: '/tmp', app: '/tmp', roots: [] } });
                    } catch { response.writeHead(400, headers); response.end('{}'); }
                });
            } else { response.writeHead(404, headers); response.end('{}'); }
        });
        const server = new ws.WebSocketServer({ server: httpServer, maxPayload: 1024 * 1024 + 32772 });
        const runtime = { server, httpServer, opens: 0, passwordRequests: 0, setups: 0,
            locations: new Map(), delayedAuthStarted: 0, loginSockets: new Set(), url: '' };
        runtimes[name] = runtime;
        server.once('listening', () => {
            runtime.url = 'http://127.0.0.1:' + server.address().port;
            resolve();
        });
        httpServer.listen(0, '127.0.0.1');
        server.on('connection', socket => {
            socket.once('close', () => runtime.loginSockets.delete(socket));
            let authenticated = false;
            const owned = new Map();
            socket.on('message', raw => {
                try {
                    const data = Buffer.from(raw);
                    if (data.length < 5) throw new Error('invalid frame');
                    const length = data.readUInt32BE();
                    if (length < 1 || length > 32768 || length + 4 > data.length) throw new Error('invalid header');
                    const header = JSON.parse(data.subarray(4, 4 + length).toString());
                    if (!authenticated) {
                        if (header.type !== 'auth' || !/^test-session-/.test(header.token)) throw new Error('test authentication required');
                        authenticated = true;
                        const reply = () => send(socket, { type: 'authenticated', status: 200, version: header.version });
                        if (header.token.startsWith('test-session-test-login-')) runtime.loginSockets.add(socket);
                        if (header.token.endsWith('-delay-auth')) {
                            runtime.delayedAuthStarted++;
                            setTimeout(reply, 250);
                        } else reply();
                        return;
                    }
                    if (header.type === 'cancel') return;
                    if (header.type !== 'request' || header.method !== 'POST' || header.path.includes('?')) throw new Error('unexpected command');
                    const input = JSON.parse(data.subarray(4 + length).toString());
                    const response = { type: 'response', id: header.id, status: 200 };
                    const operation = header.path.split('/').pop();
                    if (operation === 'open') {
                        const handle = name + '-context-' + (++runtime.opens);
                        owned.set(handle, { uploads: new Map(), unlocked: new Set(), delayStarted: false });
                        send(socket, response, { id: handle });
                        return;
                    }
                    const context = owned.get(input.handle);
                    if (!context) {
                        send(socket, { ...response, status: 403 }, { error: 'foreign context handle' });
                        return;
                    }
                    const reference = input.config?.extras?.contentEncryption || runtime.locations.get(input.config?.host);
                    if (operation === 'inspect') {
                        send(socket, response, { available: true, writable: true, root: { path: '/' }, reference: reference || null });
                    } else if (operation === 'setup-password' || operation === 'unlock-password') {
                        runtime.passwordRequests++;
                        if (input.password !== 'transport-secret') {
                            send(socket, { ...response, status: 400 }, { error: 'Unable to unlock content location', code: 'storage-content:UnlockFailed' });
                            return;
                        }
                        if (operation === 'setup-password') {
                            runtime.setups++;
                            const created = { formatVersion: 1, enabled: true, root: { path: '/' }, vaultId: name + '-vault-' + runtime.setups };
                            runtime.locations.set(input.config.host, created);
                            context.unlocked.add(created.vaultId);
                            if (input.config.host === 'fixture-drop-response') {
                                socket.close(1011, 'response lost');
                            } else send(socket, response, created);
                        } else {
                            if (!reference) throw new Error('missing location');
                            const reply = () => { context.unlocked.add(reference.vaultId); send(socket, response, true); };
                            if (input.config.host === 'fixture-delay') {
                                context.delayStarted = true;
                                setTimeout(reply, 250);
                            } else reply();
                        }
                    } else if (operation === 'lock') {
                        context.unlocked.delete(reference?.vaultId);
                        send(socket, response, true);
                    } else if (operation === 'status') {
                        if (!input.config) throw new Error('missing connection config');
                        send(socket, response, { scope: 'fixture-' + name, available: true,
                            hasKey: !!reference, enabled: !!reference?.enabled,
                            unlocked: !!reference && context.unlocked.has(reference.vaultId), backupVerified: false,
                            metadataProtectionAvailable: name === 'a' });
                    } else if (operation === 'begin') {
                        if (!input.config || !input.target?.path || !input.entryId ||
                            !/^[0-9a-f-]{36}$/.test(input.taskReference)) throw new Error('invalid begin DTO');
                        context.uploads.set(input.taskReference, {
                            entryId: input.entryId, target: input.target, taskReference: input.taskReference,
                        });
                        send(socket, response, true);
                    } else if (operation === 'upload-encryption') {
                        if (!/^[0-9a-f-]{36}$/.test(input.taskReference) || !input.entryId) throw new Error('invalid upload policy DTO');
                        send(socket, response, !!reference);
                    } else if (operation === 'upload-target') {
                        send(socket, response, input.target);
                    } else if (operation === 'stage') {
                        if (!/^[0-9a-f-]{36}$/.test(input.taskReference)) throw new Error('invalid task reference');
                        send(socket, response, JSON.stringify({
                            handle: input.handle, taskReference: input.taskReference,
                            runtime: name, openCount: runtime.opens, delayStarted: context.delayStarted,
                            passwordRequests: runtime.passwordRequests, setups: runtime.setups,
                            otherRuntime: runtimes[name === 'a' ? 'b' : 'a'].url,
                            begin: context.uploads.get(input.taskReference) || null,
                        }));
                    } else send(socket, { ...response, status: 404 }, { error: 'unsupported fixture command' });
                } catch { socket.close(1008, 'invalid fixture request'); }
            });
        });
    });
}
function stop() {
    for (const { server, httpServer } of Object.values(runtimes)) {
        for (const socket of server.clients) socket.terminate();
        server.close();
        httpServer.close();
    }
}
process.once('SIGINT', stop);
process.once('SIGTERM', stop);
Promise.all([start('a'), start('b')]).then(() => {
    console.log('FOLDERSPAN_STORAGE_CONTENT_TEST_URL=' + runtimes.a.url);
    console.log('Secondary fixture Runtime=' + runtimes.b.url);
}).catch(error => { console.error(error.name); stop(); process.exitCode = 1; });
