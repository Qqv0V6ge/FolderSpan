package app.filemanager.ui.state.main

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.ToolboxPlugin
import app.filemanager.ui.screen.main.pluginwebview.*
import app.filemanager.ui.state.settings.SettingsState
import app.filemanager.utils.*
import korlibs.io.compression.zip.ZipFile
import korlibs.io.file.std.localVfs
import korlibs.io.file.std.openAsZip
import korlibs.io.lang.Charsets
import korlibs.io.lang.FileNotFoundException
import korlibs.io.stream.openAsync
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock

private val toolboxPluginJson = Json {
    ignoreUnknownKeys = true
}

private const val DEBUG_WIDGET_PERMISSION_STATE_FILE_NAME = "optional-permissions.json"

class ToolboxPluginState : KoinComponent {
    private val database by inject<FileManagerDatabase>()
    private val settingsState by inject<SettingsState>()
    private val mainScope = MainScope()
    private val promptMutex = Mutex()
    private val promptQueue = ArrayDeque<PluginPermissionPrompt>()
    private val promptDeferreds = linkedMapOf<String, CompletableDeferred<Set<String>>>()

    private val _plugins = MutableStateFlow<List<ToolboxPlugin>>(emptyList())
    val plugins: StateFlow<List<ToolboxPlugin>> = _plugins.asStateFlow()

    private val _permissionPrompt = MutableStateFlow<PluginPermissionPrompt?>(null)
    val permissionPrompt: StateFlow<PluginPermissionPrompt?> = _permissionPrompt.asStateFlow()

    suspend fun loadAll() {
        _plugins.value = withContext(Dispatchers.Default) {
            database.toolboxPluginQueries.selectAll().executeAsListAwait()
        }
    }

    internal suspend fun buildDebugWidgetLaunchInfo(): Result<ToolboxPluginLaunchInfo> =
        withContext(Dispatchers.Default) {
            runCatching {
                require(settingsState.debugWidgetEnabled.value) { "开发者模式未开启" }
                val configuredUrl = normalizeDebugWidgetHttpUrl(settingsState.debugWidgetHttpUrl.value)
                    ?: throw IllegalStateException("请先在插件设置中填写有效的 http:// 地址")
                val remoteManifestInfo = loadDebugWidgetRemoteManifestInfo(configuredUrl)
                LogKit.i(
                    "开发者模式清单校验通过: manifest=${remoteManifestInfo.manifestUrl} " +
                        "entry=${remoteManifestInfo.manifest.entry} url=${remoteManifestInfo.entryUrl}"
                )
                val sessionContext = buildDebugWidgetSessionContext(remoteManifestInfo)
                hydrateDebugWidgetOptionalPermissions(sessionContext)
                ToolboxPluginLaunchInfo(
                    title = remoteManifestInfo.manifest.name,
                    url = remoteManifestInfo.entryUrl,
                    sessionContext = sessionContext,
                )
            }
        }

    internal suspend fun updateDebugWidgetHttpUrl(url: String): Result<DebugWidgetUrlUpdateResult> =
        withContext(Dispatchers.Default) {
            runCatching {
                val normalizedUrl = normalizeDebugWidgetHttpUrl(url)
                    ?: throw IllegalArgumentException("仅支持有效的 http:// 地址")
                val currentStoredUrl = settingsState.debugWidgetHttpUrl.value.trim()
                val currentComparableUrl = normalizeDebugWidgetHttpUrl(currentStoredUrl) ?: currentStoredUrl
                val shouldClearPreviousData =
                    currentComparableUrl.isNotBlank() && currentComparableUrl != normalizedUrl
                if (shouldClearPreviousData) {
                    clearDebugWidgetRuntimeDataInternal()
                }
                settingsState.setDebugWidgetHttpUrl(normalizedUrl)
                DebugWidgetUrlUpdateResult(
                    normalizedUrl = normalizedUrl,
                    clearedPreviousData = shouldClearPreviousData,
                )
            }
        }

    suspend fun installPlugin(zipFile: FileSimpleInfo): Result<ToolboxPlugin> = withContext(Dispatchers.Default) {
        runCatching {
            require(zipFile.name.endsWith(".zip", ignoreCase = true)) { "请选择 ZIP 插件包" }
            LogKit.i("插件安装开始: source=${zipFile.path} name=${zipFile.name}")
            val zipBytes = FileUtils.readFile(zipFile.path).getOrElse { throwable -> throw throwable }
            val archiveInfo = readPluginArchiveInfo(zipBytes)
            val existing =
                database.toolboxPluginQueries.selectByPluginId(archiveInfo.manifest.id).executeAsOneOrNullAwait()
            val pluginPath = resolvePluginInstallPath(archiveInfo.manifest.id)
            LogKit.i(
                "插件安装解析完成: pluginId=${archiveInfo.manifest.id} " + "manifest=${archiveInfo.manifestArchivePath} entry=${archiveInfo.manifest.entry} " + "target=$pluginPath"
            )
            val preservedGrantedPermissions = existing?.grantedOptionalPermissions()
                ?.filter { permission ->
                    parsePluginBridgeCapabilityPermission(permission) != null &&
                        permission in archiveInfo.manifest.optionalPermissions
                }.orEmpty()
            val preservedReviewedPermissions = existing?.reviewedOptionalPermissions()
                ?.filter { permission ->
                    parsePluginBridgeCapabilityPermission(permission) != null &&
                        permission in archiveInfo.manifest.optionalPermissions
                }.orEmpty()
            val preservedInstalledAt = existing?.installedAt ?: nowEpochMillis()
            val preservedEnabled = existing?.enabled ?: true

            if (PathUtils.exists(pluginPath)) {
                PathUtils.deleteDirectory(pluginPath)
            }
            PathUtils.createDirectoryIfNotExists(pluginPath)

            try {
                extractArchiveToPluginDirectory(
                    zipBytes = zipBytes,
                    archiveInfo = archiveInfo,
                    destinationPath = pluginPath,
                )
                repairInstalledPluginHtmlFiles(pluginPath)
                writeInstalledFileTreeSnapshot(pluginPath)
                val installedManifestInfo =
                    readInstalledManifestInfo(pluginPath).getOrElse { throwable -> throw throwable }
                validateStoredFields(
                    stored = PluginStoredFields(
                        pluginId = archiveInfo.manifest.id,
                        name = archiveInfo.manifest.name,
                        version = archiveInfo.manifest.version,
                        iconRelativePath = archiveInfo.normalizedIconRelativePath,
                    ),
                    manifestInfo = installedManifestInfo,
                )
                resolvePluginFilePath(pluginPath, installedManifestInfo.manifest.entry, required = true)

                database.toolboxPluginQueries.upsert(
                    pluginId = archiveInfo.manifest.id,
                    name = archiveInfo.manifest.name,
                    version = archiveInfo.manifest.version,
                    iconRelativePath = archiveInfo.normalizedIconRelativePath,
                    pluginPath = pluginPath,
                    enabled = preservedEnabled,
                    grantedOptionalPermissionsJson = encodeGrantedOptionalPermissions(preservedGrantedPermissions),
                    reviewedOptionalPermissionsJson = encodeGrantedOptionalPermissions(
                        (preservedReviewedPermissions + preservedGrantedPermissions).distinct()
                    ),
                    installedAt = preservedInstalledAt,
                    updatedAt = nowEpochMillis(),
                ).awaitDatabaseReady()
                LogKit.i("插件安装完成: pluginId=${archiveInfo.manifest.id} path=$pluginPath")
            } catch (throwable: Throwable) {
                LogKit.e("插件安装失败: pluginId=${archiveInfo.manifest.id} path=$pluginPath", throwable)
                runCatching { PathUtils.deleteDirectory(pluginPath) }
                throw throwable
            }

            val stored =
                database.toolboxPluginQueries.selectByPluginId(archiveInfo.manifest.id).executeAsOneOrNullAwait()
                    ?: throw IllegalStateException("插件安装后未找到数据库记录")
            loadAll()
            stored
        }
    }

    suspend fun setEnabled(pluginId: String, enabled: Boolean): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            database.toolboxPluginQueries.updateEnabled(
                pluginId = pluginId,
                enabled = enabled,
                updatedAt = nowEpochMillis(),
            ).awaitDatabaseReady()
            loadAll()
        }
    }

    suspend fun deletePlugin(pluginId: String): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            val plugin = requirePlugin(pluginId)
            if (PathUtils.exists(plugin.pluginPath)) {
                PathUtils.deleteDirectory(plugin.pluginPath)
            }
            database.toolboxPluginQueries.deleteByPluginId(pluginId).awaitDatabaseReady()
            loadAll()
        }
    }

    internal suspend fun loadPluginDetails(pluginId: String): Result<ToolboxPluginDetails> =
        withContext(Dispatchers.Default) {
            runCatching {
                val stored = requirePlugin(pluginId)
                val manifestInfo =
                    readInstalledManifestInfo(stored.pluginPath).getOrElse { throwable -> throw throwable }
                val entryPath = resolvePluginFilePath(stored.pluginPath, manifestInfo.manifest.entry, required = false)
                ToolboxPluginDetails(
                    plugin = stored,
                    manifest = manifestInfo.manifest,
                    manifestPath = manifestInfo.manifestPath,
                    entryPath = entryPath,
                    iconPath = buildPluginIconPath(stored.pluginPath, manifestInfo.normalizedIconRelativePath),
                )
            }
        }

    internal suspend fun buildLaunchInfo(pluginId: String): Result<ToolboxPluginLaunchInfo> =
        withContext(Dispatchers.Default) {
            runCatching {
                val stored = requirePlugin(pluginId)
                require(stored.enabled) { "插件已停用" }
                val (manifestInfo, entryPath) = runCatching {
                    val repaired = repairInstalledPluginHtmlFiles(stored.pluginPath)
                    ensureInstalledFileTreeSnapshot(stored.pluginPath, forceRewrite = repaired)
                    validateInstalledFileTreeSnapshot(stored.pluginPath)
                    val manifestInfo =
                        readInstalledManifestInfo(stored.pluginPath).getOrElse { throwable -> throw throwable }
                    validateStoredFields(
                        stored = stored.toStoredFields(),
                        manifestInfo = manifestInfo,
                    )
                    val entryPath =
                        resolvePluginFilePath(stored.pluginPath, manifestInfo.manifest.entry, required = true)
                            ?: throw FileNotFoundException("未找到插件入口文件")
                    manifestInfo to entryPath
                }.getOrElse { throwable ->
                    LogKit.e(
                        "插件启动校验失败: pluginId=${stored.pluginId} path=${stored.pluginPath} reason=${throwable.message}",
                        throwable
                    )
                    throw IllegalStateException("插件校验失败，请删除后重新安装")
                }
                val resolvedUrl = resolvePluginEntryUrl(entryPath)
                LogKit.i(
                    "插件启动校验通过: pluginId=${stored.pluginId} entry=${manifestInfo.manifest.entry} " + "entryPath=$entryPath url=$resolvedUrl hosts=${manifestInfo.manifest.hostPermissions.size} " + "permissions=${manifestInfo.manifest.permissions.size} optional=${manifestInfo.manifest.optionalPermissions.size}"
                )
                ToolboxPluginLaunchInfo(
                    title = stored.name,
                    url = resolvedUrl,
                    sessionContext = stored.toSessionContext(
                        manifest = manifestInfo.manifest,
                    ),
                )
            }
        }

    internal fun enqueueOptionalPermissionPrompt(context: PluginWebViewSessionContext, permission: String) {
        mainScope.launch {
            requestOptionalPermission(context, permission)
        }
    }

    internal suspend fun getPluginDataPath(sessionContext: PluginWebViewSessionContext): String =
        withContext(Dispatchers.Default) {
            PathUtils.createDirectoryIfNotExists(sessionContext.pluginDataPath)
            sessionContext.pluginDataPath
        }

    internal suspend fun getPluginCachePath(sessionContext: PluginWebViewSessionContext): String =
        withContext(Dispatchers.Default) {
            PathUtils.createDirectoryIfNotExists(sessionContext.pluginCachePath)
            sessionContext.pluginCachePath
        }

    internal suspend fun ensureManagedStorageQuotaForWrite(
        sessionContext: PluginWebViewSessionContext,
        targetPath: String,
        targetFileSize: Long,
    ) {
        withContext(Dispatchers.Default) {
            if (!sessionContext.isManagedStoragePath(targetPath)) {
                return@withContext
            }

            val currentUsage = calculateManagedStorageUsageBytes(sessionContext)
            val existingSize = currentFileSize(targetPath)
            val projectedUsage = (currentUsage - existingSize + targetFileSize).coerceAtLeast(0L)
            val quotaMb = settingsState.pluginStorageQuotaMb.value.coerceAtLeast(DEFAULT_PLUGIN_STORAGE_QUOTA_MB)
            val quotaBytes = pluginStorageQuotaBytes(quotaMb)
            if (projectedUsage > quotaBytes) {
                throw IllegalStateException(
                    "插件存储空间超过限制: 当前 ${(currentUsage / 1024L)} KB, " + "写入后 ${(projectedUsage / 1024L)} KB, 上限 ${(quotaBytes / 1024L)} KB"
                )
            }
        }
    }

    internal suspend fun requestOptionalPermission(
        context: PluginWebViewSessionContext,
        permission: String,
    ): Boolean {
        if (permission in context.grantedOptionalPermissions) return true
        return requestOptionalPermissions(context, listOf(permission)).contains(permission)
    }

    internal suspend fun requestOptionalPermissions(
        context: PluginWebViewSessionContext,
        permissions: List<String>,
    ): Set<String> {
        val requestedPermissions = permissions
            .map { permission -> permission.trim() }
            .filter { permission -> permission.isNotEmpty() }
            .distinct()
        if (requestedPermissions.isEmpty()) return emptySet()

        val alreadyGrantedPermissions = requestedPermissions
            .filter { permission -> permission in context.grantedOptionalPermissions }
            .toSet()
        val pendingPermissions = requestedPermissions
            .filter { permission -> !context.isOptionalPermissionReviewed(permission) }

        if (pendingPermissions.isEmpty()) return alreadyGrantedPermissions

        val key = promptKey(context.pluginId, pendingPermissions)
        val deferred = promptMutex.withLock {
            promptDeferreds[key]?.let { return@withLock it }

            val created = CompletableDeferred<Set<String>>()
            promptDeferreds[key] = created
            val prompt = PluginPermissionPrompt(
                key = key,
                pluginId = context.pluginId,
                pluginName = context.pluginName,
                permissions = pendingPermissions,
                items = pendingPermissions.map { permission ->
                    buildPluginPermissionPromptEntry(permission)
                },
            )
            if (_permissionPrompt.value == null) {
                _permissionPrompt.value = prompt
            } else {
                promptQueue.addLast(prompt)
            }
            created
        }

        val grantedPendingPermissions = deferred.await()
        val declinedPendingPermissions = pendingPermissions.toSet() - grantedPendingPermissions

        if (grantedPendingPermissions.isNotEmpty()) {
            context.grantedOptionalPermissions.addAll(grantedPendingPermissions)
            LogKit.i(
                "插件可选权限已授予: pluginId=${context.pluginId} permissions=${grantedPendingPermissions.joinToString()}"
            )
        }
        context.reviewedOptionalPermissions.addAll(pendingPermissions)
        if (declinedPendingPermissions.isNotEmpty()) {
            LogKit.w("插件可选权限未授予: pluginId=${context.pluginId} permissions=${declinedPendingPermissions.joinToString()}")
        }
        return alreadyGrantedPermissions + grantedPendingPermissions
    }

    suspend fun respondToPermissionPrompt(approvedPermissions: List<String>) {
        val currentPrompt = _permissionPrompt.value ?: return
        val grantedPermissions = approvedPermissions
            .map { permission -> permission.trim() }
            .filter { permission -> permission in currentPrompt.permissions }
            .distinct()
        if (grantedPermissions.isNotEmpty()) {
            grantedPermissions.forEach { permission ->
                grantOptionalPermission(
                    pluginId = currentPrompt.pluginId,
                    permission = permission,
                )
            }
        }
        if (currentPrompt.pluginId == DEBUG_WIDGET_PLUGIN_ID) {
            persistDebugWidgetOptionalPermissionState(
                reviewedPermissions = currentPrompt.permissions,
                grantedPermissions = grantedPermissions,
            )
        } else {
            markOptionalPermissionsReviewed(
                pluginId = currentPrompt.pluginId,
                permissions = currentPrompt.permissions,
            )
        }

        promptMutex.withLock {
            promptDeferreds.remove(currentPrompt.key)?.complete(grantedPermissions.toSet())
            _permissionPrompt.value = if (promptQueue.isEmpty()) {
                null
            } else {
                promptQueue.removeFirst()
            }
        }
        loadAll()
    }

    private suspend fun grantOptionalPermission(
        pluginId: String,
        permission: String,
    ) {
        withContext(Dispatchers.Default) {
            if (pluginId == DEBUG_WIDGET_PLUGIN_ID) {
                return@withContext
            }
            val plugin = requirePlugin(pluginId)
            val nextPermissions = (plugin.grantedOptionalPermissions() + permission).distinct().sorted()
            database.toolboxPluginQueries.updateGrantedOptionalPermissions(
                pluginId = pluginId,
                grantedOptionalPermissionsJson = encodeGrantedOptionalPermissions(nextPermissions),
                reviewedOptionalPermissionsJson = encodeGrantedOptionalPermissions(
                    (plugin.reviewedOptionalPermissions() + permission).distinct()
                ),
                updatedAt = nowEpochMillis(),
            ).awaitDatabaseReady()
        }
    }

    private suspend fun markOptionalPermissionsReviewed(
        pluginId: String,
        permissions: List<String>,
    ) {
        withContext(Dispatchers.Default) {
            val plugin = requirePlugin(pluginId)
            val nextReviewedPermissions = (plugin.reviewedOptionalPermissions() + permissions).distinct().sorted()
            database.toolboxPluginQueries.updateGrantedOptionalPermissions(
                pluginId = pluginId,
                grantedOptionalPermissionsJson = plugin.grantedOptionalPermissionsJson,
                reviewedOptionalPermissionsJson = encodeGrantedOptionalPermissions(nextReviewedPermissions),
                updatedAt = nowEpochMillis(),
            ).awaitDatabaseReady()
        }
    }

    internal suspend fun updateOptionalPermissionsSelection(
        pluginId: String,
        grantedPermissions: List<String>,
    ): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            val plugin = requirePlugin(pluginId)
            val manifestInfo = readInstalledManifestInfo(plugin.pluginPath).getOrElse { throwable -> throw throwable }
            val allowedOptionalPermissions = manifestInfo.manifest.optionalPermissions.distinct()
            val nextGrantedPermissions = grantedPermissions
                .map { permission -> permission.trim() }
                .filter { permission -> permission in allowedOptionalPermissions }
                .distinct()
                .sorted()
            database.toolboxPluginQueries.updateGrantedOptionalPermissions(
                pluginId = pluginId,
                grantedOptionalPermissionsJson = encodeGrantedOptionalPermissions(nextGrantedPermissions),
                reviewedOptionalPermissionsJson = encodeGrantedOptionalPermissions(allowedOptionalPermissions.sorted()),
                updatedAt = nowEpochMillis(),
            ).awaitDatabaseReady()
            loadAll()
        }
    }

    private suspend fun requirePlugin(pluginId: String): ToolboxPlugin {
        return database.toolboxPluginQueries.selectByPluginId(pluginId).executeAsOneOrNullAwait()
            ?: throw IllegalArgumentException("插件不存在: $pluginId")
    }
}

internal data class ToolboxPluginLaunchInfo(
    val title: String,
    val url: String,
    val sessionContext: PluginWebViewSessionContext,
)

internal data class DebugWidgetUrlUpdateResult(
    val normalizedUrl: String,
    val clearedPreviousData: Boolean,
)

@Serializable
private data class DebugWidgetOptionalPermissionState(
    val granted: List<String> = emptyList(),
    val reviewed: List<String> = emptyList(),
)

internal data class ToolboxPluginDetails(
    val plugin: ToolboxPlugin,
    val manifest: PluginWebViewManifest,
    val manifestPath: String,
    val entryPath: String?,
    val iconPath: String?,
)

data class PluginPermissionPrompt(
    val key: String,
    val pluginId: String,
    val pluginName: String,
    val permissions: List<String>,
    val items: List<PluginPermissionPromptEntry>,
)

data class PluginPermissionPromptEntry(
    val permission: String,
    val title: String,
    val description: String,
)

private data class PluginArchiveInfo(
    val manifest: PluginWebViewManifest,
    val manifestArchivePath: String,
    val archivePrefix: String,
    val normalizedIconRelativePath: String?,
)

private data class InstalledManifestInfo(
    val manifest: PluginWebViewManifest,
    val manifestPath: String,
    val normalizedIconRelativePath: String?,
)

@Serializable
private data class PluginFileTreeSnapshot(
    val generatedAt: String,
    val algorithm: String,
    val note: String,
    val hostManaged: Boolean = true,
    val root: PluginFileTreeNode,
)

@Serializable
private data class PluginFileTreeNode(
    val type: String,
    val path: String,
    val childCount: Int? = null,
    val children: List<PluginFileTreeNode> = emptyList(),
    val size: Long? = null,
    val uniqueValue: String? = null,
)

private data class PluginStoredFields(
    val pluginId: String,
    val name: String,
    val version: String,
    val iconRelativePath: String?,
)

private suspend fun readPluginArchiveInfo(zipBytes: ByteArray): PluginArchiveInfo {
    val zipIndex = ZipFile(zipBytes.openAsync(), caseSensitive = true)
    val manifestArchivePath = findManifestArchivePath(zipIndex)
    val archivePrefix = manifestArchivePath.substringBeforeLast('/', "")
    val zipRoot = zipBytes.openAsync().openAsZip(useNativeDecompression = false)

    try {
        val manifestText = zipRoot[manifestArchivePath].readString()
        val manifest = toolboxPluginJson.decodeFromString(PluginWebViewManifest.serializer(), manifestText)
        validatePluginManifest(manifest)
        val normalizedIconRelativePath =
            manifest.icon?.takeIf { icon -> icon.isNotBlank() }?.let(::normalizeRelativePluginResourcePathOrNull)
        LogKit.d(
            "插件压缩包解析: manifest=$manifestArchivePath prefix=${archivePrefix.ifBlank { "." }} " + "pluginId=${manifest.id} entry=${manifest.entry}"
        )
        return PluginArchiveInfo(
            manifest = manifest,
            manifestArchivePath = manifestArchivePath,
            archivePrefix = archivePrefix,
            normalizedIconRelativePath = normalizedIconRelativePath,
        )
    } finally {
        runCatching { zipRoot.vfs.close() }
    }
}

private suspend fun extractArchiveToPluginDirectory(
    zipBytes: ByteArray,
    archiveInfo: PluginArchiveInfo,
    destinationPath: String,
) {
    val zipIndex = ZipFile(zipBytes.openAsync(), caseSensitive = true)
    val zipRoot = zipBytes.openAsync().openAsZip(useNativeDecompression = false)
    val destinationRoot = localVfs(destinationPath, async = true)

    try {
        var extractedCount = 0
        zipIndex.files.values.sortedBy { entry -> entry.path }.forEach { entry ->
            val normalizedArchivePath = normalizeArchivePath(entry.path)
            if (normalizedArchivePath.isEmpty()) return@forEach
            if (!isArchivePathWithinPrefix(normalizedArchivePath, archiveInfo.archivePrefix)) return@forEach

            val relativeArchivePath = stripArchivePrefix(normalizedArchivePath, archiveInfo.archivePrefix)
            val relativeInstallPath = normalizeRelativePluginResourcePath(relativeArchivePath)
            if (relativeInstallPath.isEmpty()) return@forEach

            val targetFile = destinationRoot[relativeInstallPath]
            if (entry.isDirectory) {
                targetFile.mkdirs()
            } else {
                targetFile.parent.mkdirs()
                zipRoot[normalizedArchivePath].copyTo(targetFile)
                extractedCount++
            }
        }
        LogKit.d("插件文件解压完成: pluginId=${archiveInfo.manifest.id} files=$extractedCount target=$destinationPath")
    } finally {
        runCatching { zipRoot.vfs.close() }
    }
}

private suspend fun readInstalledManifestInfo(pluginPath: String): Result<InstalledManifestInfo> =
    withContext(Dispatchers.Default) {
        runCatching {
            val manifestPath = buildPluginManifestPath(pluginPath)
            require(PathUtils.exists(manifestPath)) { "未找到 manifest.json" }
            val manifestBytes = FileUtils.readFile(manifestPath).getOrElse { throwable -> throw throwable }
            val manifest = toolboxPluginJson.decodeFromString(
                PluginWebViewManifest.serializer(),
                manifestBytes.decodeToString(),
            )
            validatePluginManifest(manifest)
            InstalledManifestInfo(
                manifest = manifest,
                manifestPath = manifestPath,
                normalizedIconRelativePath = manifest.icon?.takeIf { icon -> icon.isNotBlank() }
                    ?.let(::normalizeRelativePluginResourcePathOrNull),
            )
        }
    }

private fun validatePluginManifest(manifest: PluginWebViewManifest) {
    require(manifest.manifestVersion == 1) { "仅支持 manifest_version = 1" }
    require(manifest.id.isNotBlank()) { "插件缺少 id" }
    require(!manifest.id.contains('/') && !manifest.id.contains('\\') && !manifest.id.contains("..")) { "插件 id 非法" }
    require(manifest.name.isNotBlank()) { "插件缺少 name" }
    require(manifest.version.isNotBlank()) { "插件缺少 version" }
    normalizeRelativePluginResourcePath(manifest.entry)

    manifest.permissions.forEach { permission ->
        require(
            parsePluginBridgeCapabilityPermission(permission) != null ||
                parsePluginLocalPermissionRule(permission) != null
        ) { "存在非法 permissions 权限: $permission" }
    }
    manifest.hostPermissions.forEach { permission ->
        require(parsePluginUrlPermissionRule(permission) != null) { "存在非法 host_permissions 权限: $permission" }
    }
    manifest.optionalPermissions.forEach { permission ->
        require(parsePluginBridgeCapabilityPermission(permission) != null) { "存在非法 optional_permissions 权限: $permission" }
    }
}

private fun validateStoredFields(
    stored: PluginStoredFields,
    manifestInfo: InstalledManifestInfo,
) {
    require(stored.pluginId == manifestInfo.manifest.id) { "插件 id 与数据库记录不一致" }
    require(stored.name == manifestInfo.manifest.name) { "插件名称与数据库记录不一致" }
    require(stored.version == manifestInfo.manifest.version) { "插件版本与数据库记录不一致" }
    require(
        (stored.iconRelativePath ?: "") == (manifestInfo.normalizedIconRelativePath ?: "")
    ) { "插件图标与数据库记录不一致" }
}

private fun ToolboxPlugin.toStoredFields(): PluginStoredFields {
    return PluginStoredFields(
        pluginId = pluginId,
        name = name,
        version = version,
        iconRelativePath = iconRelativePath,
    )
}

private suspend fun clearDebugWidgetRuntimeDataInternal() {
    PluginPreferencesStoreManager.discard(DEBUG_WIDGET_PLUGIN_ID)
    val debugWidgetPath = resolveDebugWidgetPluginPath()
    if (PathUtils.exists(debugWidgetPath)) {
        PathUtils.deleteDirectory(debugWidgetPath)
    }
}

private fun ToolboxPlugin.toSessionContext(
    manifest: PluginWebViewManifest,
): PluginWebViewSessionContext {
    return PluginWebViewSessionContext(
        pluginId = pluginId,
        pluginName = name,
        pluginPath = pluginPath,
        permissions = manifest.permissions,
        hostPermissions = manifest.hostPermissions,
        optionalPermissions = manifest.optionalPermissions,
        grantedOptionalPermissions = grantedOptionalPermissions()
            .filter { permission ->
                parsePluginBridgeCapabilityPermission(permission) != null &&
                    permission in manifest.optionalPermissions
            }
            .toMutableSet(),
        reviewedOptionalPermissions = reviewedOptionalPermissions()
            .filter { permission ->
                parsePluginBridgeCapabilityPermission(permission) != null &&
                    permission in manifest.optionalPermissions
            }
            .toMutableSet(),
    )
}

internal fun ToolboxPlugin.iconFilePathOrNull(): String? = buildPluginIconPath(pluginPath, iconRelativePath)

private fun buildPluginIconPath(
    pluginPath: String,
    iconRelativePath: String?,
): String? {
    val relativePath = iconRelativePath?.takeIf { path -> path.isNotBlank() } ?: return null
    val path = buildPluginPath(pluginPath, relativePath)
    return path.takeIf(PathUtils::exists)
}

private fun resolvePluginFilePath(
    pluginPath: String,
    relativePath: String,
    required: Boolean,
): String? {
    val normalizedRelativePath = normalizeRelativePluginResourcePath(relativePath)
    val resolvedPath = buildPluginPath(pluginPath, normalizedRelativePath)
    if (!required) return resolvedPath.takeIf(PathUtils::exists)
    require(PathUtils.exists(resolvedPath)) { "未找到插件文件: $relativePath" }
    return resolvedPath
}

private fun buildPluginManifestPath(pluginPath: String): String = buildPluginPath(pluginPath, "manifest.json")

private fun findManifestArchivePath(zipFile: ZipFile): String {
    val manifestCandidates =
        zipFile.files.values.filter { entry -> !entry.isDirectory }.map { entry -> normalizeArchivePath(entry.path) }
            .filter { path -> path == "manifest.json" || path.endsWith("/manifest.json") }.distinct()

    return when {
        "manifest.json" in manifestCandidates -> "manifest.json"
        manifestCandidates.size == 1 -> manifestCandidates.single()
        manifestCandidates.isEmpty() -> throw IllegalArgumentException("ZIP 中未找到 manifest.json")
        else -> throw IllegalArgumentException("ZIP 中存在多个 manifest.json，无法确定插件根目录")
    }
}

private fun normalizeArchivePath(raw: String): String = raw.replace('\\', '/').trim('/')

private fun isArchivePathWithinPrefix(
    archivePath: String,
    prefix: String,
): Boolean {
    if (prefix.isBlank()) return true
    return archivePath == prefix || archivePath.startsWith("$prefix/")
}

private fun stripArchivePrefix(
    archivePath: String,
    prefix: String,
): String {
    if (prefix.isBlank()) return archivePath
    if (archivePath == prefix) return ""
    return archivePath.removePrefix("$prefix/").trim('/')
}

private fun normalizeRelativePluginResourcePath(relativePath: String): String {
    return normalizeRelativePluginResourcePathOrNull(relativePath)
        ?: throw IllegalArgumentException("插件资源路径非法: $relativePath")
}

private fun normalizeRelativePluginResourcePathOrNull(relativePath: String): String? {
    val trimmed = relativePath.trim().replace('\\', '/')
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("/") || WINDOWS_PATH_PREFIX.matches(trimmed)) return null
    val segments = trimmed.split('/').filter { segment -> segment.isNotBlank() }
    if (segments.isEmpty()) return null
    if (segments.any { segment -> segment == "." || segment == ".." }) return null
    return segments.joinToString("/")
}

private suspend fun repairInstalledPluginHtmlFiles(pluginPath: String): Boolean {
    val pluginRoot = normalizePluginRoot(pluginPath)
    val htmlFiles = mutableListOf<String>()
    var changed = false
    PathUtils.traverse(pluginPath).collect { result ->
        result.getOrNull()?.filter { item -> !item.isDirectory && item.name.endsWith(".html", ignoreCase = true) }
            ?.forEach { item -> htmlFiles.add(item.path) }
    }

    htmlFiles.distinct().forEach { htmlPath ->
        val originalBytes = FileUtils.readFile(htmlPath).getOrElse { throwable -> throw throwable }
        val originalText = originalBytes.decodeToString()
        val relativePrefix = buildHtmlRootRelativePrefix(pluginRoot, htmlPath)
        val matchedTargets = findRootRelativeHtmlResourceTargets(originalText)
        val rewrittenText = ensurePluginHtmlBaseHref(
            stripPluginHtmlCrossorigin(
                rewriteRootRelativeHtmlResourceUrls(originalText, relativePrefix)
            ),
            relativePrefix,
        )
        if (rewrittenText != originalText) {
            localVfs(htmlPath, async = true).writeString(rewrittenText, charset = Charsets.UTF8)
            changed = true
            LogKit.i(
                "插件 HTML 资源路径已修正: html=$htmlPath prefix=$relativePrefix " + "targets=${matchedTargets.joinToString()}"
            )
        } else {
            LogKit.d("插件 HTML 资源检查通过: html=$htmlPath rootRelativeTargets=${matchedTargets.size}")
        }
    }
    return changed
}

internal fun rewriteRootRelativeHtmlResourceUrls(
    html: String,
    relativePrefix: String,
): String {
    return ROOT_RELATIVE_HTML_RESOURCE_REGEX.replace(html) { match ->
        val attribute = match.groupValues[1]
        val quote = match.groupValues[2]
        val target = match.groupValues[3]
        "$attribute=$quote$relativePrefix$target"
    }
}

internal fun findRootRelativeHtmlResourceTargets(html: String): List<String> =
    ROOT_RELATIVE_HTML_RESOURCE_REGEX.findAll(html).map { match -> "/" + match.groupValues[3] }.distinct().toList()

internal fun stripPluginHtmlCrossorigin(html: String): String = html.replace(CROSSORIGIN_ATTRIBUTE_REGEX, "")

internal fun ensurePluginHtmlBaseHref(
    html: String,
    relativePrefix: String,
): String {
    if (BASE_HREF_TAG_REGEX.containsMatchIn(html)) return html
    val match = HEAD_OPEN_TAG_REGEX.find(html) ?: return html
    return buildString(html.length + relativePrefix.length + 24) {
        append(html.substring(0, match.range.last + 1))
        append('\n')
        append("    <base href=\"")
        append(relativePrefix)
        append("\">")
        append(html.substring(match.range.last + 1))
    }
}

private fun buildHtmlRootRelativePrefix(
    pluginRoot: String,
    htmlPath: String,
): String {
    val normalizedRoot = normalizePluginRoot(pluginRoot)
    val normalizedHtml = normalizePluginRoot(htmlPath)
    if (normalizedHtml == normalizedRoot) return "./"

    val relativePath = normalizedHtml.removePrefix("$normalizedRoot/").trimStart('/')
    val folderPath = relativePath.substringBeforeLast('/', "")
    if (folderPath.isEmpty()) return "./"
    val depth = folderPath.split('/').size
    return "../".repeat(depth)
}

private fun normalizePluginRoot(path: String): String = path.replace('\\', '/').trimEnd('/')

private fun ToolboxPlugin.grantedOptionalPermissions(): List<String> {
    return runCatching {
        toolboxPluginJson.decodeFromString(ListSerializer(String.serializer()), grantedOptionalPermissionsJson)
    }.getOrDefault(emptyList())
}

private fun ToolboxPlugin.reviewedOptionalPermissions(): List<String> {
    return runCatching {
        toolboxPluginJson.decodeFromString(ListSerializer(String.serializer()), reviewedOptionalPermissionsJson)
    }.getOrDefault(emptyList())
}

private fun encodeGrantedOptionalPermissions(permissions: List<String>): String {
    return toolboxPluginJson.encodeToString(ListSerializer(String.serializer()), permissions.sorted())
}

private suspend fun hydrateDebugWidgetOptionalPermissions(
    sessionContext: PluginWebViewSessionContext,
) {
    val state = readDebugWidgetOptionalPermissionState()
    sessionContext.grantedOptionalPermissions.addAll(
        state.granted.filter { permission -> permission in sessionContext.optionalPermissions }
    )
    sessionContext.reviewedOptionalPermissions.addAll(
        state.reviewed.filter { permission -> permission in sessionContext.optionalPermissions }
    )
}

private suspend fun persistDebugWidgetOptionalPermissionState(
    reviewedPermissions: List<String>,
    grantedPermissions: List<String>,
) {
    withContext(Dispatchers.Default) {
        val currentState = readDebugWidgetOptionalPermissionState()
        val nextState = DebugWidgetOptionalPermissionState(
            granted = (currentState.granted + grantedPermissions).distinct().sorted(),
            reviewed = (currentState.reviewed + reviewedPermissions).distinct().sorted(),
        )
        val debugWidgetPath = resolveDebugWidgetPluginPath()
        PathUtils.createDirectoryIfNotExists(debugWidgetPath)
        val statePath = buildPluginPath(debugWidgetPath, DEBUG_WIDGET_PERMISSION_STATE_FILE_NAME)
        localVfs(statePath, async = true).writeString(
            toolboxPluginJson.encodeToString(DebugWidgetOptionalPermissionState.serializer(), nextState),
            charset = Charsets.UTF8,
        )
    }
}

private suspend fun readDebugWidgetOptionalPermissionState(): DebugWidgetOptionalPermissionState =
    withContext(Dispatchers.Default) {
        val debugWidgetPath = resolveDebugWidgetPluginPath()
        val statePath = buildPluginPath(debugWidgetPath, DEBUG_WIDGET_PERMISSION_STATE_FILE_NAME)
        if (!PathUtils.exists(statePath)) {
            return@withContext DebugWidgetOptionalPermissionState()
        }
        runCatching {
            val bytes = FileUtils.readFile(statePath).getOrElse { throwable -> throw throwable }
            toolboxPluginJson.decodeFromString(
                DebugWidgetOptionalPermissionState.serializer(),
                bytes.decodeToString(),
            )
        }.getOrDefault(DebugWidgetOptionalPermissionState())
    }

private suspend fun ensureInstalledFileTreeSnapshot(
    pluginPath: String,
    forceRewrite: Boolean,
) {
    val snapshotPath = buildPluginPath(pluginPath, PLUGIN_FILE_TREE_NAME)
    if (!forceRewrite && PathUtils.exists(snapshotPath)) {
        val snapshot = readInstalledFileTreeSnapshot(pluginPath).getOrNull()
        if (snapshot?.hostManaged == true && snapshot.algorithm.equals("sha256", ignoreCase = true)) {
            return
        }
    }
    writeInstalledFileTreeSnapshot(pluginPath)
}

private suspend fun writeInstalledFileTreeSnapshot(pluginPath: String) {
    val snapshot = buildInstalledFileTreeSnapshot(pluginPath)
    val snapshotPath = buildPluginPath(pluginPath, PLUGIN_FILE_TREE_NAME)
    localVfs(snapshotPath, async = true).writeString(
        toolboxPluginJson.encodeToString(PluginFileTreeSnapshot.serializer(), snapshot),
        charset = Charsets.UTF8,
    )
    LogKit.i("插件 file-tree 快照已写入: path=$snapshotPath")
}

private suspend fun readInstalledFileTreeSnapshot(pluginPath: String): Result<PluginFileTreeSnapshot> =
    withContext(Dispatchers.Default) {
        runCatching {
            val snapshotPath = buildPluginPath(pluginPath, PLUGIN_FILE_TREE_NAME)
            require(PathUtils.exists(snapshotPath)) { "未找到 $PLUGIN_FILE_TREE_NAME" }
            val snapshotBytes = FileUtils.readFile(snapshotPath).getOrElse { throwable -> throw throwable }
            toolboxPluginJson.decodeFromString(PluginFileTreeSnapshot.serializer(), snapshotBytes.decodeToString())
        }
    }

private suspend fun validateInstalledFileTreeSnapshot(pluginPath: String) {
    val snapshot = readInstalledFileTreeSnapshot(pluginPath).getOrElse { throwable -> throw throwable }
    require(snapshot.algorithm.equals("sha256", ignoreCase = true)) { "仅支持 sha256 file-tree 校验" }

    val expectedFiles = snapshot.root.collectFileEntries()
    val actualFiles = collectInstalledPluginStaticFiles(pluginPath)

    require(expectedFiles.keys == actualFiles.keys) {
        val missing = expectedFiles.keys - actualFiles.keys
        val unexpected = actualFiles.keys - expectedFiles.keys
        buildString {
            append("插件文件结构已变更")
            if (missing.isNotEmpty()) append(" missing=${missing.sorted()}")
            if (unexpected.isNotEmpty()) append(" unexpected=${unexpected.sorted()}")
        }
    }

    expectedFiles.forEach { (path, expected) ->
        val actual = actualFiles[path] ?: error("插件文件缺失: $path")
        require(expected.size == actual.size) { "插件文件大小已变更: $path expected=${expected.size} actual=${actual.size}" }
        require(expected.uniqueValue == actual.uniqueValue) { "插件文件内容已变更: $path" }
    }
    LogKit.d("插件 file-tree 校验通过: pluginPath=$pluginPath files=${expectedFiles.size}")
}

private suspend fun buildInstalledFileTreeSnapshot(pluginPath: String): PluginFileTreeSnapshot {
    val files = collectInstalledPluginStaticFiles(pluginPath)
    return PluginFileTreeSnapshot(
        generatedAt = Clock.System.now().toString(),
        algorithm = "sha256",
        note = "由宿主写入，已排除 data/cache/$PLUGIN_FILE_TREE_NAME。",
        hostManaged = true,
        root = buildPluginFileTreeNode("/", files),
    )
}

private suspend fun collectInstalledPluginStaticFiles(
    pluginPath: String,
): Map<String, PluginTrackedFile> {
    val files = linkedMapOf<String, PluginTrackedFile>()
    val pluginRoot = normalizePluginRoot(pluginPath)

    PathUtils.traverse(pluginPath).collect { result ->
        result.getOrNull()?.filterNot { item -> item.isDirectory }?.forEach { item ->
            val relativePath = toPluginTrackedRelativePath(pluginRoot, item.path) ?: return@forEach
            val bytes = FileUtils.readFile(item.path).getOrElse { throwable -> throw throwable }
            files[relativePath] = PluginTrackedFile(
                size = item.size.coerceAtLeast(0L),
                uniqueValue = sha256Hex(bytes),
            )
        }
    }

    return files.entries.sortedBy { entry -> entry.key }.associateTo(linkedMapOf()) { entry -> entry.toPair() }
}

internal fun toPluginTrackedRelativePath(
    pluginRoot: String,
    absolutePath: String,
): String? {
    val normalizedRoot = normalizePluginRoot(pluginRoot)
    val normalizedPath = normalizePluginRoot(absolutePath)
    if (normalizedPath == normalizedRoot) return null
    val relative = normalizedPath.removePrefix("$normalizedRoot/").trimStart('/')
    if (relative.isEmpty()) return null
    if (relative == PLUGIN_FILE_TREE_NAME) return null
    if (relative == "data" || relative.startsWith("data/")) return null
    if (relative == "cache" || relative.startsWith("cache/")) return null
    return "/$relative"
}

private fun buildPluginFileTreeNode(
    path: String,
    files: Map<String, PluginTrackedFile>,
): PluginFileTreeNode {
    val directChildren = linkedMapOf<String, MutableList<Pair<String, PluginTrackedFile>>>()
    files.forEach { (filePath, trackedFile) ->
        if (!filePath.startsWith(pathPrefix(path))) return@forEach
        val relative = filePath.removePrefix(pathPrefix(path)).trimStart('/')
        if (relative.isEmpty()) return@forEach
        val firstSegment = relative.substringBefore('/')
        directChildren.getOrPut(firstSegment) { mutableListOf() }.add(filePath to trackedFile)
    }

    val children = directChildren.entries.sortedBy { it.key }.map { (segment, entries) ->
        val childPath = if (path == "/") "/$segment" else "$path/$segment"
        val hasNested = entries.any { (filePath, _) ->
            filePath.removePrefix(pathPrefix(path)).trimStart('/').contains('/')
        }
        if (hasNested) {
            buildPluginFileTreeNode(
                path = childPath,
                files = entries.associate { it.first to it.second },
            )
        } else {
            val file = entries.single()
            PluginFileTreeNode(
                type = "file",
                path = childPath,
                size = file.second.size,
                uniqueValue = file.second.uniqueValue,
            )
        }
    }

    return PluginFileTreeNode(
        type = "directory",
        path = path,
        childCount = children.size,
        children = children,
    )
}

private fun PluginFileTreeNode.collectFileEntries(): Map<String, PluginTrackedFile> {
    return if (type == "file") {
        mapOf(
            path to PluginTrackedFile(
                size = size ?: 0L,
                uniqueValue = uniqueValue.orEmpty(),
            )
        )
    } else {
        children.flatMap { child -> child.collectFileEntries().entries }.associate { it.toPair() }
    }
}

private fun pathPrefix(path: String): String = if (path == "/") "/" else "$path/"

private data class PluginTrackedFile(
    val size: Long,
    val uniqueValue: String,
)

private fun sha256Hex(input: ByteArray): String {
    val h = intArrayOf(
        0x6a09e667,
        0xbb67ae85.toInt(),
        0x3c6ef372,
        0xa54ff53a.toInt(),
        0x510e527f,
        0x9b05688c.toInt(),
        0x1f83d9ab,
        0x5be0cd19
    )

    val padded = padSha256(input)
    val w = IntArray(64)
    var offset = 0
    while (offset < padded.size) {
        for (i in 0 until 16) {
            val j = offset + i * 4
            w[i] =
                ((padded[j].toInt() and 0xff) shl 24) or ((padded[j + 1].toInt() and 0xff) shl 16) or ((padded[j + 2].toInt() and 0xff) shl 8) or (padded[j + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val s0 = rotr(w[i - 15], 7) xor rotr(w[i - 15], 18) xor (w[i - 15] ushr 3)
            val s1 = rotr(w[i - 2], 17) xor rotr(w[i - 2], 19) xor (w[i - 2] ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }

        var a = h[0]
        var b = h[1]
        var c = h[2]
        var d = h[3]
        var e = h[4]
        var f = h[5]
        var g = h[6]
        var hh = h[7]

        for (i in 0 until 64) {
            val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = (e and f) xor (e.inv() and g)
            val temp1 = hh + s1 + ch + SHA_256_K[i] + w[i]
            val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val temp2 = s0 + maj

            hh = g
            g = f
            f = e
            e = d + temp1
            d = c
            c = b
            b = a
            a = temp1 + temp2
        }

        h[0] += a
        h[1] += b
        h[2] += c
        h[3] += d
        h[4] += e
        h[5] += f
        h[6] += g
        h[7] += hh

        offset += 64
    }

    return buildString(64) {
        h.forEach { value ->
            append((value ushr 28 and 0xf).toString(16))
            append((value ushr 24 and 0xf).toString(16))
            append((value ushr 20 and 0xf).toString(16))
            append((value ushr 16 and 0xf).toString(16))
            append((value ushr 12 and 0xf).toString(16))
            append((value ushr 8 and 0xf).toString(16))
            append((value ushr 4 and 0xf).toString(16))
            append((value and 0xf).toString(16))
        }
    }
}

private fun padSha256(input: ByteArray): ByteArray {
    val bitLength = input.size.toLong() * 8L
    val paddingLength = ((56 - (input.size + 1) % 64) + 64) % 64
    val output = ByteArray(input.size + 1 + paddingLength + 8)
    input.copyInto(output)
    output[input.size] = 0x80.toByte()
    for (i in 0 until 8) {
        output[output.lastIndex - i] = ((bitLength ushr (i * 8)) and 0xff).toByte()
    }
    return output
}

private fun rotr(value: Int, bits: Int): Int = (value ushr bits) or (value shl (32 - bits))

private suspend fun calculateManagedStorageUsageBytes(
    sessionContext: PluginWebViewSessionContext,
): Long {
    return listOf(sessionContext.pluginDataPath, sessionContext.pluginCachePath).distinct()
        .sumOf { directory -> calculateDirectoryUsageBytes(directory) }
}

private suspend fun calculateDirectoryUsageBytes(directory: String): Long {
    if (!PathUtils.exists(directory)) return 0L

    var total = 0L
    PathUtils.traverse(directory).collect { result ->
        result.getOrNull()?.filterNot { item -> item.isDirectory }
            ?.forEach { item -> total += item.size.coerceAtLeast(0L) }
    }
    return total
}

private fun currentFileSize(path: String): Long {
    return FileUtils.getFile(path).getOrNull()?.takeIf { item -> !item.isDirectory }?.size?.coerceAtLeast(0L) ?: 0L
}

private fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

private fun promptKey(pluginId: String, permissions: List<String>): String =
    permissions.sorted().joinToString(prefix = "$pluginId::", separator = ",")

internal fun buildPluginPermissionPromptEntry(permission: String): PluginPermissionPromptEntry {
    val capability = parsePluginBridgeCapabilityPermission(permission)
    if (capability != null) {
        return PluginPermissionPromptEntry(
            permission = capability.permissionId,
            title = capability.title(),
            description = capability.detailDescription(),
        )
    }
    return PluginPermissionPromptEntry(
        permission = permission,
        title = permission,
        description = describePluginPermission(permission),
    )
}

private val WINDOWS_PATH_PREFIX = Regex("^[A-Za-z]:/")
private const val PLUGIN_FILE_TREE_NAME = "file-tree.json"
private val ROOT_RELATIVE_HTML_RESOURCE_REGEX = Regex("""\b(src|href)\s*=\s*(["'])/([^"']+)""", RegexOption.IGNORE_CASE)
private val CROSSORIGIN_ATTRIBUTE_REGEX = Regex("""\s+crossorigin(?:\s*=\s*(["']).*?\1)?""", RegexOption.IGNORE_CASE)
private val HEAD_OPEN_TAG_REGEX = Regex("""<head[^>]*>""", RegexOption.IGNORE_CASE)
private val BASE_HREF_TAG_REGEX = Regex("""<base\s+href\s*=""", RegexOption.IGNORE_CASE)
private val SHA_256_K = intArrayOf(
    0x428a2f98,
    0x71374491,
    0xb5c0fbcf.toInt(),
    0xe9b5dba5.toInt(),
    0x3956c25b,
    0x59f111f1,
    0x923f82a4.toInt(),
    0xab1c5ed5.toInt(),
    0xd807aa98.toInt(),
    0x12835b01,
    0x243185be,
    0x550c7dc3,
    0x72be5d74,
    0x80deb1fe.toInt(),
    0x9bdc06a7.toInt(),
    0xc19bf174.toInt(),
    0xe49b69c1.toInt(),
    0xefbe4786.toInt(),
    0x0fc19dc6,
    0x240ca1cc,
    0x2de92c6f,
    0x4a7484aa,
    0x5cb0a9dc,
    0x76f988da,
    0x983e5152.toInt(),
    0xa831c66d.toInt(),
    0xb00327c8.toInt(),
    0xbf597fc7.toInt(),
    0xc6e00bf3.toInt(),
    0xd5a79147.toInt(),
    0x06ca6351,
    0x14292967,
    0x27b70a85,
    0x2e1b2138,
    0x4d2c6dfc,
    0x53380d13,
    0x650a7354,
    0x766a0abb,
    0x81c2c92e.toInt(),
    0x92722c85.toInt(),
    0xa2bfe8a1.toInt(),
    0xa81a664b.toInt(),
    0xc24b8b70.toInt(),
    0xc76c51a3.toInt(),
    0xd192e819.toInt(),
    0xd6990624.toInt(),
    0xf40e3585.toInt(),
    0x106aa070,
    0x19a4c116,
    0x1e376c08,
    0x2748774c,
    0x34b0bcb5,
    0x391c0cb3,
    0x4ed8aa4a,
    0x5b9cca4f,
    0x682e6ff3,
    0x748f82ee,
    0x78a5636f,
    0x84c87814.toInt(),
    0x8cc70208.toInt(),
    0x90befffa.toInt(),
    0xa4506ceb.toInt(),
    0xbef9a3f7.toInt(),
    0xc67178f2.toInt()
)
