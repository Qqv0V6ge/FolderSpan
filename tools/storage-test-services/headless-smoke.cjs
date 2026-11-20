#!/usr/bin/env node
// 在两个 Podman Runtime 上验证浏览器管理协议；配置文件含临时密钥，必须仅允许当前用户读取。
const assert = require("node:assert/strict");
const fs = require("node:fs");
const crypto = require("node:crypto");
const { createRequire } = require("node:module");
const requireBuild = createRequire(process.cwd() + "/build/js/package.json");
const WebSocket = requireBuild("ws");
const config = JSON.parse(fs.readFileSync(process.argv[2], "utf8"));
const base = "/api/web-ui/platform";
const clients = [];

function packet(header, body = Buffer.alloc(0)) {
    const json = Buffer.from(JSON.stringify(header));
    const length = Buffer.alloc(4);
    length.writeUInt32BE(json.length);
    return Buffer.concat([length, json, body]);
}
async function connect(target) {
    const response = await fetch(target.url + "/api/web-ui/login", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ secret: target.secret, protocolVersion: 1 }),
        signal: AbortSignal.timeout(15000),
    });
    assert.equal(response.status, 200, "Runtime login");
    const { sessionToken } = await response.json();
    assert.ok(sessionToken);
    const ws = new WebSocket(target.url.replace("http:", "ws:") + "/api/web-ui/socket", { origin: target.url });
    const pending = new Map();
    let next = 0;
    let accept, reject;
    const ready = new Promise((resolve, fail) => { accept = resolve; reject = fail; });
    ws.on("open", () => ws.send(packet({ type: "auth", token: sessionToken, version: 1 })));
    ws.on("error", reject);
    ws.on("message", data => {
        const length = data.readUInt32BE(0);
        const header = JSON.parse(data.subarray(4, length + 4));
        const body = data.subarray(length + 4);
        if (header.type === "authenticated") { accept(); return; }
        if (header.type === "response") {
            const item = pending.get(header.id);
            if (item) { pending.delete(header.id); item({ status: header.status, body }); }
        }
    });
    await Promise.race([ready, new Promise((_, fail) => {
        const timer = setTimeout(() => fail(new Error("Runtime socket authentication timed out")), 15000);
        timer.unref();
    })]);
    const client = {
        async request(method, path, value, success = true) {
            const id = ++next;
            let timer;
            const reply = new Promise((resolve, fail) => {
                timer = setTimeout(() => { pending.delete(id); fail(new Error("Runtime command timed out: " + path)); }, 20000);
                pending.set(id, resolve);
            });
            ws.send(packet({ type: "request", id, method, path: base + path, contentType: "application/json" },
                value === undefined ? Buffer.alloc(0) : Buffer.from(JSON.stringify(value))));
            const result = await reply.finally(() => clearTimeout(timer));
            if (!success) return result.status;
            assert.ok(result.status >= 200 && result.status < 300, method + " " + path + " returned " + result.status);
            return result.body.length ? JSON.parse(result.body) : null;
        },
        async bytes(method, path, body) {
            const response = await fetch(target.url + base + path, {
                method, body,
                headers: { "X-FolderSpan-WebUi-Session": sessionToken, "X-FolderSpan-WebUi-Version": "1" },
                signal: AbortSignal.timeout(20000),
            });
            assert.equal(response.status, 200, "Runtime transfer");
            return { response, bytes: Buffer.from(await response.arrayBuffer()) };
        },
        close() { ws.close(); },
    };
    clients.push(client);
    return client;
}
async function list(client, handle, path) {
    const cursor = await client.request("POST", "/networks/directories", { handle, path });
    const entries = [];
    for (let page = 0; page < 100; page++) {
        const result = await client.request("GET", "/networks/directories?handle=" + cursor.id);
        entries.push(...result.entries);
        if (result.finished) return entries;
    }
    throw new Error("Unbounded directory pagination");
}
async function release(client, id) {
    await client.request("DELETE", "/resources?handle=" + id);
}
async function exercise(client, protocol, account, libraryId = "") {
    const { id: handle } = await client.request("POST", "/networks", {
        callbackId: "smoke",
        config: { protocol, host: account.server, username: "", password: "", pathSeparator: "/",
            extras: { cloud: { accountId: account.id, libraryId } } },
    });
    const directory = "/smoke-" + protocol.toLowerCase();
    const source = directory + "/中文 file.bin";
    const renamed = directory + "/renamed.bin";
    const payload = Buffer.alloc(1024 * 1024 + 17, 0x5a);
    console.log("STEP", protocol, "stream upload");
    await client.request("POST", "/networks/mkdir", { handle, path: directory });
    const upload = await client.request("POST", "/networks/upload", { handle, path: source, size: payload.length });
    for (let offset = 0; offset < payload.length; offset += 64 * 1024) {
        await client.bytes("PUT", "/networks/uploads?handle=" + upload.id, payload.subarray(offset, offset + 64 * 1024));
    }
    assert.equal(await client.request("POST", "/networks/uploads?handle=" + upload.id), true);
    await release(client, upload.id);
    console.log("STEP", protocol, "list and stream download");
    const entries = await list(client, handle, directory);
    assert.equal(entries.length, 1);
    assert.equal(entries[0].name, "中文 file.bin");
    const download = await client.request("POST", "/networks/download", { handle, path: source, size: payload.length });
    const parts = [];
    let finished = false, total = 0;
    for (let part = 0; part < 4096; part++) {
        const result = await client.bytes("GET", "/networks/downloads?handle=" + download.id);
        if (result.response.headers.get("x-folderspan-end") === "true") { finished = true; break; }
        assert.ok(result.bytes.length > 0, "Empty intermediate download chunk");
        total += result.bytes.length;
        assert.ok(total <= payload.length, "Download exceeds expected size");
        parts.push(result.bytes);
    }
    assert.equal(finished, true, "Download did not finish");
    const received = Buffer.concat(parts);
    assert.equal(received.length, payload.length, "Downloaded byte count");
    assert.equal(crypto.createHash("sha256").update(received).digest("hex"),
        crypto.createHash("sha256").update(payload).digest("hex"), "Downloaded content hash");
    await release(client, download.id);
    await client.request("POST", "/networks/rename", { handle, path: source, newPath: renamed });
    await client.request("POST", "/networks/delete", { handle, path: renamed, isDirectory: false });
    await client.request("POST", "/networks/delete", { handle, path: directory, isDirectory: true });
    await release(client, handle);
    console.log("PASS", protocol, "Runtime streaming CRUD and Unicode");
}
async function main() {
    const a = await connect(config.find(item => item.name === "a"));
    const otherSession = await connect(config.find(item => item.name === "a"));
    const b = await connect(config.find(item => item.name === "b"));
    const fixture = config.find(item => item.name === "fixture");
    assert.deepEqual(await b.request("GET", "/storage/accounts"), []);
    for (const account of await a.request("GET", "/storage/accounts")) await a.request("POST", "/storage/remove", { id: account.id });
    const start = await a.request("POST", "/storage/start", { protocol: "Nextcloud", server: "http://cloud-fixture:8081/nextcloud" });
    assert.ok(await otherSession.request("POST", "/storage/poll", { handle: start.handle }, false) >= 400);
    const login = new URL(start.loginUrl);
    const approve = await fetch(fixture.url + login.pathname, {
        headers: { Host: login.host }, signal: AbortSignal.timeout(15000),
    });
    assert.equal(approve.status, 200);
    const polled = await a.request("POST", "/storage/poll", { handle: start.handle });
    assert.equal(polled.status, "authorized");
    const account = polled.account;
    assert.ok(account.id);
    const metadata = JSON.stringify(await a.request("GET", "/storage/accounts"));
    assert.ok(!/accessToken|appPassword|brokerGrant|refreshToken|fixture-(?:account-token|repo-token|[a-f0-9]{32})/.test(metadata), "Credential leaked to Web");
    assert.deepEqual(await b.request("GET", "/storage/accounts"), []);
    console.log("PASS Runtime account and session isolation; metadata excludes credentials");
    await exercise(a, "Nextcloud", account);
    const seafile = await a.request("POST", "/storage/seafile", {
        server: "http://cloud-fixture:8081/seafile", token: "fixture-account-token",
    });
    const libraries = await a.request("POST", "/storage/libraries", { id: seafile.id });
    assert.equal(libraries.length, 1);
    await exercise(a, "Seafile", seafile, libraries[0].id);
    await a.request("POST", "/storage/remove", { id: account.id });
    await a.request("POST", "/storage/remove", { id: seafile.id });
    assert.deepEqual(await a.request("GET", "/storage/accounts"), []);
    assert.deepEqual(await b.request("GET", "/storage/accounts"), []);
    console.log("PASS Runtime account removal");
}
main().catch(error => { console.error("FAIL", error.message); process.exitCode = 1; })
    .finally(() => clients.forEach(client => client.close()));
