@file:OptIn(ExperimentalEncodingApi::class, ExperimentalWasmJsInterop::class)

package app.filemanager.utils

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsModule

@JsModule("crypto-js")
private external val cryptoJsModule: JsAny

@JsFun(
    """
    (cryptoJs, key, ivSize, dataBase64) => {
      const bytesToBase64 = (bytes) => {
        if (!bytes || bytes.length === 0) return "";
        let binary = "";
        const chunkSize = 0x8000;
        for (let i = 0; i < bytes.length; i += chunkSize) {
          const chunk = bytes.subarray(i, i + chunkSize);
          binary += String.fromCharCode.apply(null, chunk);
        }
        return btoa(binary);
      };

      const base64ToBytes = (base64) => {
        if (!base64) return new Uint8Array(0);
        const binary = atob(base64);
        const bytes = new Uint8Array(binary.length);
        for (let i = 0; i < binary.length; i += 1) {
          bytes[i] = binary.charCodeAt(i);
        }
        return bytes;
      };

      const bytesToWordArray = (bytes) => {
        const words = [];
        for (let i = 0; i < bytes.length; i += 1) {
          const index = i >>> 2;
          words[index] = (words[index] || 0) | (bytes[i] << (24 - (i % 4) * 8));
        }
        return cryptoJs.lib.WordArray.create(words, bytes.length);
      };

      const wordArrayToBytes = (wordArray) => {
        const sigBytes = wordArray.sigBytes;
        const words = wordArray.words;
        const out = new Uint8Array(sigBytes);
        for (let i = 0; i < sigBytes; i += 1) {
          out[i] = (words[i >>> 2] >>> (24 - (i % 4) * 8)) & 0xff;
        }
        return out;
      };

      const resolvedIvSize = Math.max(1, Number(ivSize) || 16);
      const utf8Key = cryptoJs.enc.Utf8.parse(String(key ?? ""));
      const hashed = cryptoJs.SHA256(utf8Key);
      const wordCount = Math.ceil(resolvedIvSize / 4);
      const truncatedWords = hashed.words.slice(0, wordCount);
      const secretKey = cryptoJs.lib.WordArray.create(truncatedWords, resolvedIvSize);

      const ivBytes = new Uint8Array(resolvedIvSize);
      if (typeof globalThis !== "undefined" && globalThis.crypto && globalThis.crypto.getRandomValues) {
        globalThis.crypto.getRandomValues(ivBytes);
      } else {
        for (let i = 0; i < ivBytes.length; i += 1) {
          ivBytes[i] = Math.floor(Math.random() * 256);
        }
      }

      const ivWordArray = bytesToWordArray(ivBytes);
      const dataBytes = base64ToBytes(String(dataBase64 ?? ""));
      const dataWordArray = bytesToWordArray(dataBytes);

      const encrypted = cryptoJs.AES.encrypt(dataWordArray, secretKey, {
        iv: ivWordArray,
        mode: cryptoJs.mode.CBC,
        padding: cryptoJs.pad.Pkcs7
      });

      const cipherBytes = wordArrayToBytes(encrypted.ciphertext);
      const merged = new Uint8Array(ivBytes.length + cipherBytes.length);
      merged.set(ivBytes, 0);
      merged.set(cipherBytes, ivBytes.length);
      return bytesToBase64(merged);
    }
    """
)
private external fun aesEncryptBase64(
    cryptoJs: JsAny,
    key: String,
    ivSize: Int,
    dataBase64: String
): String

@JsFun(
    """
    (cryptoJs, key, ivSize, encryptedBase64) => {
      const bytesToBase64 = (bytes) => {
        if (!bytes || bytes.length === 0) return "";
        let binary = "";
        const chunkSize = 0x8000;
        for (let i = 0; i < bytes.length; i += chunkSize) {
          const chunk = bytes.subarray(i, i + chunkSize);
          binary += String.fromCharCode.apply(null, chunk);
        }
        return btoa(binary);
      };

      const base64ToBytes = (base64) => {
        if (!base64) return new Uint8Array(0);
        const binary = atob(base64);
        const bytes = new Uint8Array(binary.length);
        for (let i = 0; i < binary.length; i += 1) {
          bytes[i] = binary.charCodeAt(i);
        }
        return bytes;
      };

      const bytesToWordArray = (bytes) => {
        const words = [];
        for (let i = 0; i < bytes.length; i += 1) {
          const index = i >>> 2;
          words[index] = (words[index] || 0) | (bytes[i] << (24 - (i % 4) * 8));
        }
        return cryptoJs.lib.WordArray.create(words, bytes.length);
      };

      const wordArrayToBytes = (wordArray) => {
        const sigBytes = wordArray.sigBytes;
        const words = wordArray.words;
        const out = new Uint8Array(sigBytes);
        for (let i = 0; i < sigBytes; i += 1) {
          out[i] = (words[i >>> 2] >>> (24 - (i % 4) * 8)) & 0xff;
        }
        return out;
      };

      const resolvedIvSize = Math.max(1, Number(ivSize) || 16);
      const payloadBytes = base64ToBytes(String(encryptedBase64 ?? ""));
      if (payloadBytes.length <= resolvedIvSize) {
        throw new Error("Encrypted payload too short");
      }

      const ivBytes = payloadBytes.slice(0, resolvedIvSize);
      const cipherBytes = payloadBytes.slice(resolvedIvSize);

      const utf8Key = cryptoJs.enc.Utf8.parse(String(key ?? ""));
      const hashed = cryptoJs.SHA256(utf8Key);
      const wordCount = Math.ceil(resolvedIvSize / 4);
      const truncatedWords = hashed.words.slice(0, wordCount);
      const secretKey = cryptoJs.lib.WordArray.create(truncatedWords, resolvedIvSize);

      const ivWordArray = bytesToWordArray(ivBytes);
      const cipherWordArray = bytesToWordArray(cipherBytes);

      const decrypted = cryptoJs.AES.decrypt(
        { ciphertext: cipherWordArray },
        secretKey,
        {
          iv: ivWordArray,
          mode: cryptoJs.mode.CBC,
          padding: cryptoJs.pad.Pkcs7
        }
      );

      const plainBytes = wordArrayToBytes(decrypted);
      return bytesToBase64(plainBytes);
    }
    """
)
private external fun aesDecryptBase64(
    cryptoJs: JsAny,
    key: String,
    ivSize: Int,
    encryptedBase64: String
): String

actual object SymmetricCrypto : SymmetricCryptoInterface {
    actual override fun encrypt(text: String): String {
        return Base64.encode(encrypt(text.encodeToByteArray()))
    }

    actual override fun decrypt(text: String): String {
        val data = Base64.decode(text)
        return decrypt(data).decodeToString()
    }

    actual override fun encrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val encoded = Base64.encode(data)
        val encrypted = aesEncryptBase64(
            cryptoJs = cryptoJsModule,
            key = CryptoParameters.key,
            ivSize = CryptoParameters.ivSize,
            dataBase64 = encoded
        )
        return Base64.decode(encrypted)
    }

    actual override fun decrypt(data: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        val encoded = Base64.encode(data)
        val decrypted = aesDecryptBase64(
            cryptoJs = cryptoJsModule,
            key = CryptoParameters.key,
            ivSize = CryptoParameters.ivSize,
            encryptedBase64 = encoded
        )
        return Base64.decode(decrypted)
    }
}
