// Independent Node.js reference for the JVM content format; all keys here are public test values.
const { createCipheriv, createDecipheriv, createHash, pbkdf2Sync } = require('node:crypto');
const { readFileSync, writeFileSync } = require('node:fs');
const assert = require('node:assert/strict');
const path = require('node:path');
const fixture = path.resolve(__dirname, '../../core/src/jvmTest/resources/storage-content-v1-vector.json');
const sequence = (start, count) => Buffer.from(Array.from({ length: count }, (_, i) => start + i));
const i32 = value => { const b = Buffer.alloc(4); b.writeInt32BE(value); return b; };
const i64 = value => { const b = Buffer.alloc(8); b.writeBigInt64BE(BigInt(value)); return b; };
const hash = value => createHash('sha256').update(value, 'utf8').digest();
function encrypt(key, nonce, aad, plain) {
    const cipher = createCipheriv('aes-256-gcm', key, nonce);
    cipher.setAAD(aad);
    return Buffer.concat([cipher.update(plain), cipher.final(), cipher.getAuthTag()]);
}
function decrypt(key, nonce, aad, encrypted) {
    const cipher = createDecipheriv('aes-256-gcm', key, nonce);
    cipher.setAAD(aad);
    cipher.setAuthTag(encrypted.subarray(-16));
    return Buffer.concat([cipher.update(encrypted.subarray(0, -16)), cipher.final()]);
}
const scope = 'reference-runtime/reference-connection/library/folder';
const locationKey = sequence(0, 32), fileKey = sequence(32, 32);
const plain = Buffer.from('FolderSpan v1 vector', 'utf8');
const prefix = Buffer.concat([Buffer.from('FSPANENC'), i32(1), i32(1048576), sequence(16, 16), hash(scope)]);
const wrapNonce = sequence(64, 12);
const header = Buffer.concat([prefix, wrapNonce, encrypt(locationKey, wrapNonce, prefix, fileKey)]);
const nonce = index => Buffer.concat([i32(0), i64(index)]);
const aad = (index, count, total) => Buffer.concat([header, i64(index), i32(count), i64(total)]);
const output = Buffer.concat([header, i32(plain.length), encrypt(fileKey, nonce(0), aad(0, plain.length, 0), plain),
    i32(0), i64(plain.length), i64(1), encrypt(fileKey, nonce(1), aad(1, 0, plain.length), Buffer.alloc(0))]);
assert.deepEqual(decrypt(locationKey, wrapNonce, prefix, header.subarray(76)), fileKey);
assert.deepEqual(decrypt(fileKey, nonce(0), aad(0, plain.length, 0), output.subarray(128, 128 + plain.length + 16)), plain);
const password = 'reference recovery password';
const salt = sequence(96, 32), backupNonce = sequence(128, 12);
const backupPrefix = Buffer.concat([Buffer.from('FSPANKEY'), i32(1), i32(600000), salt, hash(scope)]);
const passwordKey = pbkdf2Sync(password, salt, 600000, 32, 'sha256');
const backup = Buffer.concat([backupPrefix, backupNonce, encrypt(passwordKey, backupNonce, backupPrefix, locationKey)]);
const unicodePassword = '恢复材料安全口令☀pass123';
const unicodePasswordKey = pbkdf2Sync(unicodePassword, salt, 600000, 32, 'sha256');
const unicodeBackup = Buffer.concat([backupPrefix, backupNonce, encrypt(unicodePasswordKey, backupNonce, backupPrefix, locationKey)]);
const vector = { version: 1, scope, locationKeyHex: locationKey.toString('hex'), plaintextHex: plain.toString('hex'),
    ciphertextHex: output.toString('hex'), recoveryPassword: password, recoveryHex: backup.toString('hex'),
    recoveryUnicodePassword: unicodePassword, recoveryUnicodeHex: unicodeBackup.toString('hex') };
if (process.argv.includes('--write')) writeFileSync(fixture, JSON.stringify(vector, null, 2) + '\n');
else assert.deepEqual(JSON.parse(readFileSync(fixture, 'utf8')), vector);
console.log('Content format v1 reference vector passed');
