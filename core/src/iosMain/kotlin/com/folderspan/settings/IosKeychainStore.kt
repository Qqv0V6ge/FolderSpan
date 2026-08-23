@file:Suppress("CAST_NEVER_SUCCEEDS")

package com.folderspan.settings

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.NSArray
import platform.Foundation.NSData
import platform.Foundation.NSDictionary
import platform.Foundation.NSMutableDictionary
import platform.Foundation.NSCopyingProtocol
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitAll
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnAttributes
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

private const val KEYCHAIN_SERVICE = "com.folderspan.secure-settings"

@OptIn(ExperimentalForeignApi::class)
internal object IosKeychainStore : StringSecretVault {
    override fun get(key: String): String? {
        val query = baseQuery(key).apply {
            setObject(kCFBooleanTrue, forKey = kSecReturnData as NSCopyingProtocol)
            setObject(kSecMatchLimitOne, forKey = kSecMatchLimit as NSCopyingProtocol)
        }
        return memScoped {
            val result = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query.toCfDictionary(), result.ptr)
            if (status == errSecItemNotFound) return@memScoped null
            require(status == errSecSuccess) { "Keychain read failed: $status" }
            val data = result.value as? NSData ?: return@memScoped null
            data.toByteArray().decodeToString()
        }
    }

    override fun put(key: String, value: String) {
        val payload = value.encodeToByteArray().toNSData()
        SecItemDelete(baseQuery(key).toCfDictionary())
        val attributes = baseQuery(key).apply {
            setObject(payload, forKey = kSecValueData as NSCopyingProtocol)
            setObject(
                kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                forKey = kSecAttrAccessible as NSCopyingProtocol,
            )
        }
        val status = SecItemAdd(attributes.toCfDictionary(), null)
        require(status == errSecSuccess) { "Keychain write failed: $status" }
    }

    override fun remove(key: String) {
        val status = SecItemDelete(baseQuery(key).toCfDictionary())
        require(status == errSecSuccess || status == errSecItemNotFound) {
            "Keychain delete failed: $status"
        }
    }

    override fun contains(key: String): Boolean = get(key) != null

    override fun keys(): Set<String> {
        val query = NSMutableDictionary().apply {
            setObject(kSecClassGenericPassword, forKey = kSecClass as NSCopyingProtocol)
            setObject(KEYCHAIN_SERVICE, forKey = kSecAttrService as NSCopyingProtocol)
            setObject(kCFBooleanTrue, forKey = kSecReturnAttributes as NSCopyingProtocol)
            setObject(kSecMatchLimitAll, forKey = kSecMatchLimit as NSCopyingProtocol)
        }
        return memScoped {
            val result = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query.toCfDictionary(), result.ptr)
            if (status == errSecItemNotFound) return@memScoped emptySet()
            if (status != errSecSuccess) return@memScoped emptySet()
            val items = result.value as? NSArray ?: return@memScoped emptySet()
            buildSet {
                @Suppress("UNCHECKED_CAST")
                (items as List<*>).forEach { raw ->
                    val item = raw as? NSDictionary ?: return@forEach
                    val account = item.objectForKey(kSecAttrAccount) as? String
                    if (!account.isNullOrEmpty()) add(account)
                }
            }
        }
    }

    override fun clear() {
        val query = NSMutableDictionary().apply {
            setObject(kSecClassGenericPassword, forKey = kSecClass as NSCopyingProtocol)
            setObject(KEYCHAIN_SERVICE, forKey = kSecAttrService as NSCopyingProtocol)
        }
        val status = SecItemDelete(query.toCfDictionary())
        require(status == errSecSuccess || status == errSecItemNotFound) {
            "Keychain clear failed: $status"
        }
    }

    private fun baseQuery(account: String): NSMutableDictionary {
        return NSMutableDictionary().apply {
            setObject(kSecClassGenericPassword, forKey = kSecClass as NSCopyingProtocol)
            setObject(KEYCHAIN_SERVICE, forKey = kSecAttrService as NSCopyingProtocol)
            setObject(account, forKey = kSecAttrAccount as NSCopyingProtocol)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSMutableDictionary.toCfDictionary(): CFDictionaryRef = this as CFDictionaryRef

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) {
        return NSData.create(bytes = null, length = 0uL)
            ?: error("Unable to create empty Keychain payload")
    }
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
            ?: error("Unable to create Keychain payload")
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    val source = bytes ?: return ByteArray(0)
    return ByteArray(size).also { destination ->
        destination.usePinned { pinned ->
            memcpy(pinned.addressOf(0), source, length)
        }
    }
}
