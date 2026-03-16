package app.filemanager.ui.screen.main.pluginwebview

private const val PLUGIN_DEFAULT_BRIDGE_NAME = "kmpJsBridge"

internal fun buildPluginWebViewBridgeInjectionScript(): String {
    return """
        (function () {
            var BRIDGE_NAME = '$PLUGIN_DEFAULT_BRIDGE_NAME';
            var BRIDGE_PACKET_PREFIX = '$PLUGIN_BRIDGE_ENVELOPE_PREFIX';
            var DEVICE_HANDLER = '${PluginWebViewBridge.PLUGIN_DEVICE_HANDLER}';
            var PATH_HANDLER = '${PluginWebViewBridge.PLUGIN_PATH_UTILS_HANDLER}';
            var FILE_HANDLER = '${PluginWebViewBridge.PLUGIN_FILE_UTILS_HANDLER}';
            var THEME_HANDLER = '${PluginWebViewBridge.PLUGIN_THEME_HANDLER}';
            var PREFERENCES_HANDLER = '${PluginWebViewBridge.PLUGIN_PREFERENCES_HANDLER}';
            var existing = window.fileManager;
            var encoder = typeof TextEncoder === 'function' ? new TextEncoder() : null;
            var decoder = typeof TextDecoder === 'function' ? new TextDecoder() : null;
            var FILE_PROTOCOL_NAMES = ['Local', 'Device', 'Share', 'Network'];
            var SHARE_PROTOCOL_NAMES = ['Remote', 'System'];
            var COLOR_SCHEME_FIELD_NAMES = [
                'primary',
                'onPrimary',
                'primaryContainer',
                'onPrimaryContainer',
                'secondary',
                'onSecondary',
                'secondaryContainer',
                'onSecondaryContainer',
                'tertiary',
                'onTertiary',
                'tertiaryContainer',
                'onTertiaryContainer',
                'error',
                'onError',
                'errorContainer',
                'onErrorContainer',
                'background',
                'onBackground',
                'surface',
                'onSurface',
                'surfaceVariant',
                'onSurfaceVariant',
                'outline',
                'outlineVariant',
                'scrim',
                'inverseSurface',
                'inverseOnSurface',
                'inversePrimary',
                'surfaceDim',
                'surfaceBright',
                'surfaceContainerLowest',
                'surfaceContainerLow',
                'surfaceContainer',
                'surfaceContainerHigh',
                'surfaceContainerHighest'
            ];

            function ensureBridge() {
                var bridge = window[BRIDGE_NAME];
                if (!bridge || typeof bridge.callNative !== 'function') {
                    throw new Error('原生桥接尚未注入，请稍后再试');
                }
                return bridge;
            }

            function requireEncoder() {
                if (!encoder) {
                    throw new Error('当前 WebView 不支持 TextEncoder');
                }
                return encoder;
            }

            function requireDecoder() {
                if (!decoder) {
                    throw new Error('当前 WebView 不支持 TextDecoder');
                }
                return decoder;
            }

            function normalizeInteger(value, fieldName) {
                var number = Number(value);
                if (!isFinite(number) || number < 0) {
                    throw new Error((fieldName || '数值') + ' 必须是非负数字');
                }
                return Math.floor(number);
            }

            function normalizeSafeInteger(value, fieldName) {
                var number = Number(value);
                if (!isFinite(number) || Math.floor(number) !== number) {
                    throw new Error((fieldName || '整数') + ' 必须是整数');
                }
                if (Math.abs(number) > Number.MAX_SAFE_INTEGER) {
                    throw new Error((fieldName || '整数') + ' 超出安全整数范围');
                }
                return number;
            }

            function normalizeFiniteNumber(value, fieldName) {
                var number = Number(value);
                if (!isFinite(number)) {
                    throw new Error((fieldName || '数字') + ' 必须是有限数字');
                }
                return number;
            }

            function toUint8Array(data) {
                if (data instanceof Uint8Array) {
                    return data;
                }
                if (typeof ArrayBuffer !== 'undefined' && data instanceof ArrayBuffer) {
                    return new Uint8Array(data);
                }
                if (typeof ArrayBuffer !== 'undefined' && typeof ArrayBuffer.isView === 'function' && ArrayBuffer.isView(data)) {
                    return new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
                }
                if (Array.isArray(data)) {
                    return Uint8Array.from(data);
                }
                if (typeof data === 'string') {
                    return requireEncoder().encode(data);
                }
                throw new Error('需要 Uint8Array、ArrayBuffer、TypedArray、number[] 或字符串');
            }

            function concatBytes(parts) {
                var normalized = [];
                var total = 0;
                for (var index = 0; index < parts.length; index += 1) {
                    var item = parts[index];
                    if (!item) {
                        continue;
                    }
                    var bytes = toUint8Array(item);
                    normalized.push(bytes);
                    total += bytes.length;
                }
                var merged = new Uint8Array(total);
                var offset = 0;
                for (var i = 0; i < normalized.length; i += 1) {
                    merged.set(normalized[i], offset);
                    offset += normalized[i].length;
                }
                return merged;
            }

            function encodeVarint(value, fieldName) {
                var current = normalizeInteger(value, fieldName);
                var bytes = [];
                while (current > 127) {
                    bytes.push((current % 128) + 128);
                    current = Math.floor(current / 128);
                }
                bytes.push(current);
                return Uint8Array.from(bytes);
            }

            function encodeKey(fieldNumber, wireType) {
                return encodeVarint(fieldNumber * 8 + wireType, 'fieldKey');
            }

            function encodeBytesField(fieldNumber, data) {
                var bytes = toUint8Array(data);
                return concatBytes([
                    encodeKey(fieldNumber, 2),
                    encodeVarint(bytes.length, 'length'),
                    bytes
                ]);
            }

            function encodeStringField(fieldNumber, value) {
                return encodeBytesField(fieldNumber, requireEncoder().encode(String(value)));
            }

            function encodeVarintField(fieldNumber, value) {
                return concatBytes([
                    encodeKey(fieldNumber, 0),
                    encodeVarint(value, 'fieldValue')
                ]);
            }

            function encodeBooleanField(fieldNumber, value) {
                return encodeVarintField(fieldNumber, value ? 1 : 0);
            }

            function createRequestPacket(action, params) {
                var payload = params || {};
                var parts = [encodeStringField(1, action || '')];

                if (typeof payload.path === 'string' && payload.path.length > 0) {
                    parts.push(encodeStringField(2, payload.path));
                }
                if (typeof payload.fileName === 'string' && payload.fileName.length > 0) {
                    parts.push(encodeStringField(3, payload.fileName));
                }
                if (typeof payload.file === 'string' && payload.file.length > 0) {
                    parts.push(encodeStringField(4, payload.file));
                }
                if (typeof payload.oldName === 'string' && payload.oldName.length > 0) {
                    parts.push(encodeStringField(5, payload.oldName));
                }
                if (typeof payload.newName === 'string' && payload.newName.length > 0) {
                    parts.push(encodeStringField(6, payload.newName));
                }
                if (payload.start !== undefined && payload.start !== null) {
                    parts.push(encodeVarintField(7, payload.start));
                }
                if (payload.end !== undefined && payload.end !== null) {
                    parts.push(encodeVarintField(8, payload.end));
                }
                if (payload.chunkSize !== undefined && payload.chunkSize !== null) {
                    parts.push(encodeVarintField(9, payload.chunkSize));
                }
                if (payload.fileSize !== undefined && payload.fileSize !== null) {
                    parts.push(encodeVarintField(10, payload.fileSize));
                }
                if (payload.data !== undefined && payload.data !== null) {
                    parts.push(encodeBytesField(11, payload.data));
                }
                if (payload.offset !== undefined && payload.offset !== null) {
                    parts.push(encodeVarintField(12, payload.offset));
                }
                if (typeof payload.content === 'string') {
                    parts.push(encodeStringField(13, payload.content));
                }
                if (typeof payload.key === 'string' && payload.key.length > 0) {
                    parts.push(encodeStringField(14, payload.key));
                }
                if (typeof payload.prefix === 'string') {
                    parts.push(encodeStringField(15, payload.prefix));
                }
                if (payload.limit !== undefined && payload.limit !== null) {
                    parts.push(encodeVarintField(16, payload.limit));
                }
                if (typeof payload.cursor === 'string' && payload.cursor.length > 0) {
                    parts.push(encodeStringField(17, payload.cursor));
                }
                if (payload.boolValue !== undefined && payload.boolValue !== null) {
                    parts.push(encodeBooleanField(18, payload.boolValue));
                }
                return concatBytes(parts);
            }

            function bytesToBase64(bytes) {
                var normalized = toUint8Array(bytes);
                var binary = '';
                for (var index = 0; index < normalized.length; index += 1) {
                    binary += String.fromCharCode(normalized[index]);
                }
                return btoa(binary);
            }

            function base64ToBytes(base64) {
                var binary = atob(base64 || '');
                var bytes = new Uint8Array(binary.length);
                for (var index = 0; index < binary.length; index += 1) {
                    bytes[index] = binary.charCodeAt(index);
                }
                return bytes;
            }

            function encodeEnvelope(packet) {
                return BRIDGE_PACKET_PREFIX + bytesToBase64(packet);
            }

            function decodeEnvelope(packet) {
                if (typeof packet !== 'string' || packet.indexOf(BRIDGE_PACKET_PREFIX) !== 0) {
                    throw new Error('原生桥接返回了无效的 ProtoBuf 包络');
                }
                return base64ToBytes(packet.slice(BRIDGE_PACKET_PREFIX.length));
            }

            function BinaryReader(bytes) {
                this.bytes = toUint8Array(bytes);
                this.offset = 0;
            }

            BinaryReader.prototype.eof = function () {
                return this.offset >= this.bytes.length;
            };

            BinaryReader.prototype.readVarint = function () {
                var shift = 0;
                var result = 0;
                while (!this.eof()) {
                    var byte = this.bytes[this.offset++];
                    result += (byte & 127) * Math.pow(2, shift);
                    if ((byte & 128) === 0) {
                        return result;
                    }
                    shift += 7;
                    if (shift > 56) {
                        throw new Error('ProtoBuf varint 过长');
                    }
                }
                throw new Error('ProtoBuf varint 意外结束');
            };

            BinaryReader.prototype.readBytes = function (length) {
                var end = this.offset + length;
                if (end > this.bytes.length) {
                    throw new Error('ProtoBuf 长度越界');
                }
                var value = this.bytes.slice(this.offset, end);
                this.offset = end;
                return value;
            };

            BinaryReader.prototype.readLengthDelimited = function () {
                return this.readBytes(this.readVarint());
            };

            BinaryReader.prototype.readString = function () {
                return requireDecoder().decode(this.readLengthDelimited());
            };

            BinaryReader.prototype.skip = function (wireType) {
                switch (wireType) {
                    case 0:
                        this.readVarint();
                        return;
                    case 1:
                        this.offset += 8;
                        return;
                    case 2:
                        this.offset += this.readVarint();
                        return;
                    case 5:
                        this.offset += 4;
                        return;
                    default:
                        throw new Error('不支持的 ProtoBuf wireType: ' + wireType);
                }
            };

            function readNestedMessage(reader, parser) {
                return parser(new BinaryReader(reader.readLengthDelimited()));
            }

            function decodeFileProtocol(value) {
                return FILE_PROTOCOL_NAMES[value] || value;
            }

            function decodeShareProtocol(value) {
                if (value === null || value === undefined) {
                    return null;
                }
                return SHARE_PROTOCOL_NAMES[value] || value;
            }

            function decodeFileSimpleInfo(reader) {
                var result = {
                    description: '',
                    protocol: 'Local',
                    protocolId: '',
                    shareProtocol: null
                };
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    switch (fieldNumber) {
                        case 1:
                            result.name = reader.readString();
                            break;
                        case 2:
                            result.description = reader.readString();
                            break;
                        case 3:
                            result.isDirectory = reader.readVarint() !== 0;
                            break;
                        case 4:
                            result.isHidden = reader.readVarint() !== 0;
                            break;
                        case 5:
                            result.path = reader.readString();
                            break;
                        case 6:
                            result.mineType = reader.readString();
                            break;
                        case 7:
                            result.size = reader.readVarint();
                            break;
                        case 8:
                            result.createdDate = reader.readVarint();
                            break;
                        case 9:
                            result.updatedDate = reader.readVarint();
                            break;
                        case 10:
                            result.protocol = decodeFileProtocol(reader.readVarint());
                            break;
                        case 11:
                            result.protocolId = reader.readString();
                            break;
                        case 12:
                            result.shareProtocol = decodeShareProtocol(reader.readVarint());
                            break;
                        default:
                            reader.skip(wireType);
                            break;
                    }
                }
                return result;
            }

            function decodeFileInfo(reader) {
                var result = {
                    description: '',
                    protocol: 'Local',
                    protocolId: ''
                };
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    switch (fieldNumber) {
                        case 1:
                            result.name = reader.readString();
                            break;
                        case 2:
                            result.description = reader.readString();
                            break;
                        case 3:
                            result.isDirectory = reader.readVarint() !== 0;
                            break;
                        case 4:
                            result.isHidden = reader.readVarint() !== 0;
                            break;
                        case 5:
                            result.path = reader.readString();
                            break;
                        case 6:
                            result.mineType = reader.readString();
                            break;
                        case 7:
                            result.size = reader.readVarint();
                            break;
                        case 8:
                            result.permissions = reader.readVarint();
                            break;
                        case 9:
                            result.user = reader.readString();
                            break;
                        case 10:
                            result.userGroup = reader.readString();
                            break;
                        case 11:
                            result.createdDate = reader.readVarint();
                            break;
                        case 12:
                            result.updatedDate = reader.readVarint();
                            break;
                        case 13:
                            result.protocol = decodeFileProtocol(reader.readVarint());
                            break;
                        case 14:
                            result.protocolId = reader.readString();
                            break;
                        default:
                            reader.skip(wireType);
                            break;
                    }
                }
                return result;
            }

            function decodePathInfo(reader) {
                var result = {};
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    switch (fieldNumber) {
                        case 1:
                            result.path = reader.readString();
                            break;
                        case 2:
                            result.totalSpace = reader.readVarint();
                            break;
                        case 3:
                            result.freeSpace = reader.readVarint();
                            break;
                        default:
                            reader.skip(wireType);
                            break;
                    }
                }
                return result;
            }

            function decodeSocketDevice(reader) {
                var result = {};
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    switch (fieldNumber) {
                        case 1:
                            result.id = reader.readString();
                            break;
                        case 2:
                            result.name = reader.readString();
                            break;
                        case 3:
                            result.pathSeparator = reader.readString();
                            break;
                        case 4:
                            result.host = reader.readString();
                            break;
                        case 5:
                            result.port = reader.readVarint();
                            break;
                        case 6:
                            result.type = reader.readString();
                            break;
                        case 7:
                            result.connectType = reader.readString();
                            break;
                        default:
                            reader.skip(wireType);
                            break;
                    }
                }
                return result;
            }

            function decodeColorScheme(reader) {
                var result = {};
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    if (fieldNumber >= 1 && fieldNumber <= COLOR_SCHEME_FIELD_NAMES.length) {
                        result[COLOR_SCHEME_FIELD_NAMES[fieldNumber - 1]] = reader.readVarint();
                        continue;
                    }
                    reader.skip(wireType);
                }
                return result;
            }

            function decodeFlowItem(reader) {
                var result = { success: false };
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    switch (fieldNumber) {
                        case 1:
                            result.success = reader.readVarint() !== 0;
                            break;
                        case 2:
                            result.error = reader.readString();
                            break;
                        case 3:
                            if (!result.fileSimpleInfoList) {
                                result.fileSimpleInfoList = [];
                            }
                            result.fileSimpleInfoList.push(readNestedMessage(reader, decodeFileSimpleInfo));
                            break;
                        case 4:
                            result.chunkIndex = reader.readVarint();
                            break;
                        case 5:
                            result.chunkBytes = reader.readLengthDelimited();
                            break;
                        default:
                            reader.skip(wireType);
                            break;
                    }
                }
                return result;
            }

            function decodeBridgeResponse(packet) {
                var reader = new BinaryReader(packet);
                var result = { success: false };
                while (!reader.eof()) {
                    var tag = reader.readVarint();
                    var fieldNumber = Math.floor(tag / 8);
                    var wireType = tag % 8;
                    switch (fieldNumber) {
                        case 1:
                            result.success = reader.readVarint() !== 0;
                            break;
                        case 2:
                            result.error = reader.readString();
                            break;
                        case 3:
                            result.stringValue = reader.readString();
                            break;
                        case 4:
                            result.boolValue = reader.readVarint() !== 0;
                            break;
                        case 5:
                            result.longValue = reader.readVarint();
                            break;
                        case 6:
                            result.bytesValue = reader.readLengthDelimited();
                            break;
                        case 7:
                            result.fileSimpleInfo = readNestedMessage(reader, decodeFileSimpleInfo);
                            break;
                        case 8:
                            if (!result.fileSimpleInfoList) {
                                result.fileSimpleInfoList = [];
                            }
                            result.fileSimpleInfoList.push(readNestedMessage(reader, decodeFileSimpleInfo));
                            break;
                        case 9:
                            result.fileInfo = readNestedMessage(reader, decodeFileInfo);
                            break;
                        case 10:
                            if (!result.pathInfoList) {
                                result.pathInfoList = [];
                            }
                            result.pathInfoList.push(readNestedMessage(reader, decodePathInfo));
                            break;
                        case 11:
                            if (!result.stringList) {
                                result.stringList = [];
                            }
                            result.stringList.push(reader.readString());
                            break;
                        case 12:
                            if (!result.flowItems) {
                                result.flowItems = [];
                            }
                            result.flowItems.push(readNestedMessage(reader, decodeFlowItem));
                            break;
                        case 13:
                            result.colorScheme = readNestedMessage(reader, decodeColorScheme);
                            break;
                        case 14:
                            result.socketDevice = readNestedMessage(reader, decodeSocketDevice);
                            break;
                        default:
                            reader.skip(wireType);
                            break;
                    }
                }
                return result;
            }

            function invokePacket(handlerName, packet) {
                return new Promise(function (resolve, reject) {
                    try {
                        var bridge = ensureBridge();
                        bridge.callNative(handlerName, encodeEnvelope(packet), function (raw) {
                            try {
                                resolve(decodeEnvelope(raw));
                            } catch (error) {
                                reject(error);
                            }
                        });
                    } catch (error) {
                        reject(error);
                    }
                });
            }

            function ensureSuccess(response) {
                if (!response || response.success !== true) {
                    throw new Error((response && response.error) || '调用失败');
                }
                return response;
            }

            function invoke(handlerName, action, params) {
                var requestPacket = createRequestPacket(action, params);
                return invokePacket(handlerName, requestPacket).then(function (responsePacket) {
                    return ensureSuccess(decodeBridgeResponse(responsePacket));
                });
            }

            function requireString(response, fieldName) {
                if (typeof response.stringValue !== 'string') {
                    throw new Error((fieldName || '响应') + ' 缺少 stringValue');
                }
                return response.stringValue;
            }

            function textToBase64(text) {
                return bytesToBase64(requireEncoder().encode(text || ''));
            }

            function requireBoolean(response, fieldName) {
                if (typeof response.boolValue !== 'boolean') {
                    throw new Error((fieldName || '响应') + ' 缺少 boolValue');
                }
                return response.boolValue;
            }

            function requireLong(response, fieldName) {
                if (typeof response.longValue !== 'number') {
                    throw new Error((fieldName || '响应') + ' 缺少 longValue');
                }
                return response.longValue;
            }

            function requireBytes(response, fieldName) {
                if (!(response.bytesValue instanceof Uint8Array)) {
                    throw new Error((fieldName || '响应') + ' 缺少 bytesValue');
                }
                return response.bytesValue;
            }

            function requireFileSimpleInfo(response, fieldName) {
                if (!response.fileSimpleInfo) {
                    throw new Error((fieldName || '响应') + ' 缺少 fileSimpleInfo');
                }
                return response.fileSimpleInfo;
            }

            function requireFileInfo(response, fieldName) {
                if (!response.fileInfo) {
                    throw new Error((fieldName || '响应') + ' 缺少 fileInfo');
                }
                return response.fileInfo;
            }

            function requireColorScheme(response, fieldName) {
                if (!response.colorScheme || typeof response.colorScheme.primary !== 'number') {
                    throw new Error((fieldName || '响应') + ' 缺少 colorScheme');
                }
                return response.colorScheme;
            }

            function requireSocketDevice(response, fieldName) {
                if (!response.socketDevice || typeof response.socketDevice.id !== 'string') {
                    throw new Error((fieldName || '响应') + ' 缺少 socketDevice');
                }
                return response.socketDevice;
            }

            function mapTraverseItems(flowItems) {
                return (flowItems || []).map(function (item) {
                    if (item.success) {
                        return {
                            success: true,
                            data: item.fileSimpleInfoList || []
                        };
                    }
                    return {
                        success: false,
                        error: item.error || '调用失败'
                    };
                });
            }

            function mapChunkItems(flowItems) {
                return (flowItems || []).map(function (item) {
                    if (item.success) {
                        var bytes = item.chunkBytes instanceof Uint8Array ? item.chunkBytes : new Uint8Array(0);
                        return {
                            success: true,
                            data: {
                                index: typeof item.chunkIndex === 'number' ? item.chunkIndex : 0,
                                bytes: bytes,
                                size: bytes.length
                            }
                        };
                    }
                    return {
                        success: false,
                        error: item.error || '调用失败'
                    };
                });
            }

            function base64ToText(base64) {
                return requireDecoder().decode(base64ToBytes(base64));
            }

            function createNamespace(handlerName) {
                return {
                    createRequest: function (action, params) {
                        return createRequestPacket(action, params);
                    },
                    decodeResponse: function (packet) {
                        return decodeBridgeResponse(packet);
                    },
                    call: function (packet) {
                        return invokePacket(handlerName, packet);
                    },
                    invoke: function (action, params) {
                        return invoke(handlerName, action, params);
                    }
                };
            }

            var device = createNamespace(DEVICE_HANDLER);
            device.getPlatformType = function () {
                return this.invoke('getPlatformType').then(function (response) {
                    return requireString(response, 'getPlatformType');
                });
            };
            device.getSocketDevice = function () {
                return this.invoke('getSocketDevice').then(function (response) {
                    return requireSocketDevice(response, 'getSocketDevice');
                });
            };

            var path = createNamespace(PATH_HANDLER);
            path.getFileAndFolder = function (path) {
                return this.invoke('getFileAndFolder', { path: path }).then(function (response) {
                    return response.fileSimpleInfoList || [];
                });
            };
            path.getPluginDataPath = function () {
                return this.invoke('getPluginDataPath').then(function (response) {
                    return requireString(response, 'getPluginDataPath');
                });
            };
            path.getPluginCachePath = function () {
                return this.invoke('getPluginCachePath').then(function (response) {
                    return requireString(response, 'getPluginCachePath');
                });
            };
            path.getAppPath = function () {
                return this.invoke('getAppPath').then(function (response) {
                    return requireString(response, 'getAppPath');
                });
            };
            path.getHomePath = function () {
                return this.invoke('getHomePath').then(function (response) {
                    return requireString(response, 'getHomePath');
                });
            };
            path.getCachePath = function () {
                return this.invoke('getCachePath').then(function (response) {
                    return requireString(response, 'getCachePath');
                });
            };
            path.getPathSeparator = function () {
                return this.invoke('getPathSeparator').then(function (response) {
                    return requireString(response, 'getPathSeparator');
                });
            };
            path.getRootPaths = function () {
                return this.invoke('getRootPaths').then(function (response) {
                    return response.pathInfoList || [];
                });
            };
            path.traverse = function (path) {
                return this.invoke('traverse', { path: path }).then(function (response) {
                    return mapTraverseItems(response.flowItems);
                });
            };
            path.exists = function (path) {
                return this.invoke('exists', { path: path }).then(function (response) {
                    return requireBoolean(response, 'exists');
                });
            };
            path.createDirectoryIfNotExists = function (path) {
                return this.invoke('createDirectoryIfNotExists', { path: path }).then(function (response) {
                    return requireBoolean(response, 'createDirectoryIfNotExists');
                });
            };
            path.deleteDirectory = function (path) {
                return this.invoke('deleteDirectory', { path: path }).then(function (response) {
                    return requireBoolean(response, 'deleteDirectory');
                });
            };

            var file = createNamespace(FILE_HANDLER);
            file.getFile = function (path, fileName) {
                var payload = { path: path };
                if (typeof fileName === 'string' && fileName.length > 0) {
                    payload.fileName = fileName;
                }
                return this.invoke('getFile', payload).then(function (response) {
                    return requireFileSimpleInfo(response, 'getFile');
                });
            };
            file.getFileInfo = function (path) {
                return this.invoke('getFileInfo', { path: path }).then(function (response) {
                    return requireFileInfo(response, 'getFileInfo');
                });
            };
            file.openFile = function (path) {
                return this.invoke('openFile', { path: path }).then(function (response) {
                    return requireBoolean(response, 'openFile');
                });
            };
            file.deleteFile = function (path) {
                return this.invoke('deleteFile', { path: path }).then(function (response) {
                    return requireBoolean(response, 'deleteFile');
                });
            };
            file.totalSpace = function (path) {
                return this.invoke('totalSpace', { path: path }).then(function (response) {
                    return requireLong(response, 'totalSpace');
                });
            };
            file.freeSpace = function (path) {
                return this.invoke('freeSpace', { path: path }).then(function (response) {
                    return requireLong(response, 'freeSpace');
                });
            };
            file.createFolder = function (path) {
                return this.invoke('createFolder', { path: path }).then(function (response) {
                    return requireBoolean(response, 'createFolder');
                });
            };
            file.rename = function (path, oldName, newName) {
                return this.invoke('rename', { path: path, oldName: oldName, newName: newName }).then(function (response) {
                    return requireBoolean(response, 'rename');
                });
            };
            file.readFile = function (path) {
                return this.invoke('readFile', { path: path }).then(function (response) {
                    return requireBytes(response, 'readFile');
                });
            };
            file.readFileText = function (path) {
                return this.readFile(path).then(function (bytes) {
                    return requireDecoder().decode(bytes);
                });
            };
            file.readFileRange = function (path, start, end) {
                return this.invoke('readFileRange', { path: path, start: start, end: end }).then(function (response) {
                    return requireBytes(response, 'readFileRange');
                });
            };
            file.readFileChunks = function (path, chunkSize) {
                return this.invoke('readFileChunks', { path: path, chunkSize: chunkSize }).then(function (response) {
                    return mapChunkItems(response.flowItems);
                });
            };
            file.writeBytes = function (path, fileSize, data, offset) {
                return this.invoke('writeBytes', {
                    path: path,
                    fileSize: fileSize,
                    data: toUint8Array(data),
                    offset: offset || 0
                }).then(function (response) {
                    return requireBoolean(response, 'writeBytes');
                });
            };
            file.writeBase64 = function (path, fileSize, dataBase64, offset) {
                return this.writeBytes(path, fileSize, base64ToBytes(dataBase64), offset);
            };
            file.writeText = function (path, text) {
                return this.writeBytes(path, requireEncoder().encode(text || '').length, text || '', 0);
            };
            file.createFile = function (path) {
                return this.invoke('createFile', { path: path }).then(function (response) {
                    return requireBoolean(response, 'createFile');
                });
            };
            file.readFileLines = function (path) {
                return this.invoke('readFileLines', { path: path }).then(function (response) {
                    return response.stringList || [];
                });
            };
            file.appendToFile = function (path, content) {
                return this.invoke('appendToFile', { path: path, content: content }).then(function (response) {
                    return requireBoolean(response, 'appendToFile');
                });
            };
            file.bytesToBase64 = bytesToBase64;
            file.base64ToBytes = base64ToBytes;
            file.encodeTextToBase64 = textToBase64;
            file.decodeBase64ToText = base64ToText;

            var theme = createNamespace(THEME_HANDLER);
            theme.getLightTheme = function () {
                return this.invoke('getLightTheme').then(function (response) {
                    return requireColorScheme(response, 'getLightTheme');
                });
            };
            theme.getDarkTheme = function () {
                return this.invoke('getDarkTheme').then(function (response) {
                    return requireColorScheme(response, 'getDarkTheme');
                });
            };
            theme.getCurrentTheme = function () {
                return this.invoke('getCurrentTheme').then(function (response) {
                    return requireColorScheme(response, 'getCurrentTheme');
                });
            };
            theme.getCurrentThemeMode = function () {
                return this.invoke('getCurrentThemeMode').then(function (response) {
                    var value = requireString(response, 'getCurrentThemeMode');
                    if (value !== 'light' && value !== 'dark') {
                        throw new Error('getCurrentThemeMode 返回了无效主题模式');
                    }
                    return value;
                });
            };

            var preferences = createNamespace(PREFERENCES_HANDLER);
            preferences.getString = function (key, defaultValue) {
                return this.invoke('getString', { key: key }).then(function (response) {
                    if (typeof response.stringValue === 'string') {
                        return response.stringValue;
                    }
                    return defaultValue !== undefined ? defaultValue : null;
                });
            };
            preferences.putString = function (key, value) {
                return this.invoke('putString', { key: key, content: String(value) }).then(function (response) {
                    return requireBoolean(response, 'putString');
                });
            };
            preferences.getBoolean = function (key, defaultValue) {
                return this.invoke('getBoolean', { key: key }).then(function (response) {
                    if (typeof response.boolValue === 'boolean') {
                        return response.boolValue;
                    }
                    return defaultValue !== undefined ? !!defaultValue : null;
                });
            };
            preferences.putBoolean = function (key, value) {
                return this.invoke('putBoolean', { key: key, boolValue: !!value }).then(function (response) {
                    return requireBoolean(response, 'putBoolean');
                });
            };
            preferences.getLong = function (key, defaultValue) {
                return this.invoke('getLong', { key: key }).then(function (response) {
                    if (typeof response.stringValue === 'string') {
                        return normalizeSafeInteger(response.stringValue, 'getLong');
                    }
                    return defaultValue !== undefined ? normalizeSafeInteger(defaultValue, 'defaultValue') : null;
                });
            };
            preferences.putLong = function (key, value) {
                return this.invoke('putLong', {
                    key: key,
                    content: String(normalizeSafeInteger(value, 'value'))
                }).then(function (response) {
                    return requireBoolean(response, 'putLong');
                });
            };
            preferences.getDouble = function (key, defaultValue) {
                return this.invoke('getDouble', { key: key }).then(function (response) {
                    if (typeof response.stringValue === 'string') {
                        return normalizeFiniteNumber(response.stringValue, 'getDouble');
                    }
                    return defaultValue !== undefined ? normalizeFiniteNumber(defaultValue, 'defaultValue') : null;
                });
            };
            preferences.putDouble = function (key, value) {
                return this.invoke('putDouble', {
                    key: key,
                    content: String(normalizeFiniteNumber(value, 'value'))
                }).then(function (response) {
                    return requireBoolean(response, 'putDouble');
                });
            };
            preferences.contains = function (key) {
                return this.invoke('contains', { key: key }).then(function (response) {
                    return requireBoolean(response, 'contains');
                });
            };
            preferences.remove = function (key) {
                return this.invoke('remove', { key: key }).then(function (response) {
                    return requireBoolean(response, 'remove');
                });
            };
            preferences.keys = function (options) {
                var payload = {};
                var normalized = options || {};
                if (typeof normalized.prefix === 'string') {
                    payload.prefix = normalized.prefix;
                }
                if (normalized.limit !== undefined && normalized.limit !== null) {
                    var limit = normalizeInteger(normalized.limit, 'limit');
                    if (limit < 1 || limit > 1000) {
                        throw new Error('limit 必须在 1..1000 之间');
                    }
                    payload.limit = limit;
                }
                if (typeof normalized.cursor === 'string' && normalized.cursor.length > 0) {
                    payload.cursor = normalized.cursor;
                }
                return this.invoke('keys', payload).then(function (response) {
                    return {
                        keys: response.stringList || [],
                        nextCursor: typeof response.stringValue === 'string' ? response.stringValue : null
                    };
                });
            };
            preferences.removeByPrefix = function (prefix) {
                if (typeof prefix !== 'string' || prefix.length === 0) {
                    throw new Error('removeByPrefix 需要非空 prefix');
                }
                return this.invoke('removeByPrefix', { prefix: prefix }).then(function (response) {
                    return requireLong(response, 'removeByPrefix');
                });
            };
            preferences.clear = function () {
                return this.invoke('clear').then(function (response) {
                    return requireLong(response, 'clear');
                });
            };

            var nextFileManager = Object.assign({}, existing || {}, {
                __pluginWebViewInjected: true,
                bridgeName: BRIDGE_NAME,
                envelopePrefix: BRIDGE_PACKET_PREFIX,
                invokePacket: invokePacket,
                decodeBridgeResponse: decodeBridgeResponse,
                createRequestPacket: createRequestPacket,
                bytesToBase64: bytesToBase64,
                base64ToBytes: base64ToBytes,
                device: device,
                path: path,
                file: file,
                theme: theme,
                preferences: preferences
            });
            window.fileManager = nextFileManager;
        })();
    """.trimIndent()
}
