#!/usr/bin/env node
// Synthetic Runtime commands only; browser connection and content actual stay real.
const { readdirSync, existsSync } = require('node:fs');
const { join } = require('node:path');
const { homedir } = require('node:os');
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
    const bytes = Buffer.from(JSON.stringify(header));
    const size = Buffer.alloc(4);
    size.writeUInt32BE(bytes.length);
    const body = value === undefined ? Buffer.alloc(0) : Buffer.from(JSON.stringify(value));
    socket.send(Buffer.concat([size, bytes, body]));
}
function start(name) {
    return new Promise(resolve => {
        const server = new ws.WebSocketServer({ host: '127.0.0.1', port: 0, maxPayload: 1024 * 1024 + 32772 });
        const runtime = { server, opens: 0, url: '' };
        runtimes[name] = runtime;
        server.once('listening', () => {
            runtime.url = 'http://127.0.0.1:' + server.address().port;
            resolve();
        });
        server.on('connection', socket => {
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
                        send(socket, { type: 'authenticated', status: 200, version: header.version });
                        return;
                    }
                    if (header.type !== 'request' || header.method !== 'POST') throw new Error('unexpected command');
                    const input = JSON.parse(data.subarray(4 + length).toString());
                    const response = { type: 'response', id: header.id, status: 200 };
                    if (header.path.endsWith('/storage/content/open')) {
                        const handle = name + '-context-' + (++runtime.opens);
                        owned.set(handle, { uploads: new Map() });
                        send(socket, response, { id: handle });
                    } else {
                        const context = owned.get(input.handle);
                        if (!context) {
                            send(socket, { ...response, status: 403 }, { error: 'foreign context handle' });
                            return;
                        }
                        if (header.path.endsWith('/storage/content/status')) {
                            if (!input.config) throw new Error('missing connection config');
                            // Transport fixture only: assert the new capability survives Runtime serialization.
                            send(socket, response, { scope: 'fixture-' + name, available: true,
                                hasKey: false, enabled: false, unlocked: false, backupVerified: false,
                                metadataProtectionAvailable: name === 'a' });
                        } else if (header.path.endsWith('/storage/content/begin')) {
                            if (!input.config || !input.target || !input.target.path || !input.entryId ||
                                !/^[0-9a-f-]{36}$/.test(input.taskReference)) throw new Error('invalid begin DTO');
                            context.uploads.set(input.taskReference, {
                                entryId: input.entryId, target: input.target, taskReference: input.taskReference,
                            });
                            send(socket, response, true);
                        } else if (header.path.endsWith('/storage/content/stage')) {
                            if (!/^[0-9a-f-]{36}$/.test(input.taskReference)) throw new Error('invalid task reference');
                            send(socket, response, JSON.stringify({
                                handle: input.handle, taskReference: input.taskReference,
                                runtime: name, openCount: runtime.opens,
                                otherRuntime: runtimes[name === 'a' ? 'b' : 'a'].url,
                                begin: context.uploads.get(input.taskReference) || null,
                            }));
                        } else send(socket, { ...response, status: 404 }, { error: 'unsupported fixture command' });
                    }
                } catch { socket.close(1008, 'invalid fixture request'); }
            });
        });
    });
}
function stop() {
    for (const { server } of Object.values(runtimes)) {
        for (const socket of server.clients) socket.terminate();
        server.close();
    }
}
process.once('SIGINT', stop);
process.once('SIGTERM', stop);
Promise.all([start('a'), start('b')]).then(() => {
    console.log('FOLDERSPAN_STORAGE_CONTENT_TEST_URL=' + runtimes.a.url);
    console.log('Secondary fixture Runtime=' + runtimes.b.url);
}).catch(error => { console.error(error.name); stop(); process.exitCode = 1; });
