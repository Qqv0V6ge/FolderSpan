// Independent Node.js HMAC/recovery-v2 reference; every key and password is a public test value.
const { createHmac } = require('node:crypto');
const { readFileSync, writeFileSync } = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const resources = path.resolve(__dirname, '../../core/src/jvmTest/resources');
const old = JSON.parse(readFileSync(path.join(resources, 'storage-content-v1-vector.json'), 'utf8'));
const fixture = path.join(resources, 'storage-content-classification-v2-vector.json');
const key = Buffer.from(old.locationKeyHex, 'hex');
const anchor = '00010203-0405-4607-8809-0a0b0c0d0e0f';
const i32 = number => { const bytes = Buffer.alloc(4); bytes.writeInt32BE(number); return bytes; };
const wrapped = Buffer.from(old.recoveryHex, 'hex');
assert.equal(wrapped.length, 140);
const prefix = Buffer.concat([Buffer.from('FSPANCAT'), i32(2), i32(140), wrapped,
    Buffer.from(anchor.replaceAll('-', ''), 'hex')]);
assert.equal(prefix.length, 172);
const tag = createHmac('sha256', key).update('FolderSpan classification recovery v2\0', 'utf8').update(prefix).digest();
const document = { version: 1, scope: old.scope, anchor, generation: 2, records: [{
    operationId: '01020304-0506-4708-890a-0b0c0d0e0f10', path: '/reference-file', objectId: 'native-object-1',
    ciphertextDigest: 'a'.repeat(64), previousPlaintextDigest: null, committed: true,
}] };
const payload = Buffer.from(JSON.stringify(document), 'utf8');
const authentication = createHmac('sha256', key).update('FolderSpan content classification v1\0', 'utf8').update(payload).digest();
const envelope = JSON.stringify({ version: 1, payload: payload.toString('base64'), authentication: authentication.toString('base64') });
const vector = { scope: old.scope, anchor, locationKeyHex: old.locationKeyHex, recoveryPassword: old.recoveryPassword,
    recoveryV2Hex: Buffer.concat([prefix, tag]).toString('hex'), manifestEnvelope: envelope };
if (process.argv.includes('--write')) writeFileSync(fixture, JSON.stringify(vector, null, 2) + '\n');
else assert.deepEqual(JSON.parse(readFileSync(fixture, 'utf8')), vector);
console.log('Content classification and recovery v2 independent reference passed');
