import CryptoKit
import Foundation
import Security

final class PluginLicenseKeychain {
    static let shared = PluginLicenseKeychain()
    private let lock = NSLock()
    private let service = "com.folderspan.plugin-license.ed25519.v1"

    func publicKey(scope: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return try? key(scope: scope, create: true).publicKey.rawRepresentation.base64EncodedString()
    }

    func signature(scope: String, message: String) -> String? {
        guard let bytes = Data(base64Encoded: message), !bytes.isEmpty, bytes.count <= 4096 else { return nil }
        lock.lock()
        defer { lock.unlock() }
        return try? key(scope: scope, create: false).signature(for: bytes).base64EncodedString()
    }

    private func key(scope: String, create: Bool) throws -> Curve25519.Signing.PrivateKey {
        guard scope.count == 64, scope.allSatisfy({ "0123456789abcdef".contains($0) }) else { throw KeyError.unavailable }
        let identity: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: scope
        ]
        func read() throws -> Curve25519.Signing.PrivateKey? {
            var query = identity
            query[kSecReturnData as String] = true
            query[kSecMatchLimit as String] = kSecMatchLimitOne
            var result: CFTypeRef?
            let status = SecItemCopyMatching(query as CFDictionary, &result)
            if status == errSecItemNotFound { return nil }
            guard status == errSecSuccess, let data = result as? Data, data.count == 32 else { throw KeyError.unavailable }
            return try Curve25519.Signing.PrivateKey(rawRepresentation: data)
        }
        if let existing = try read() { return existing }
        guard create else { throw KeyError.unavailable }
        let candidate = Curve25519.Signing.PrivateKey()
        var attributes = identity
        attributes[kSecValueData as String] = candidate.rawRepresentation
        attributes[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(attributes as CFDictionary, nil)
        guard status == errSecSuccess || status == errSecDuplicateItem, let stored = try read() else { throw KeyError.unavailable }
        return stored
    }

    private enum KeyError: Error { case unavailable }
}
