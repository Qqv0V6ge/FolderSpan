package app.filemanager.ui.state.main

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.ToolboxPlugin
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewManifest
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext
import app.filemanager.ui.screen.main.pluginwebview.describe
import app.filemanager.ui.screen.main.pluginwebview.parsePluginPermissionRule
import app.filemanager.ui.screen.main.pluginwebview.resolvePluginEntryUrl
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.PathUtils
import app.filemanager.utils.awaitDatabaseReady
import app.filemanager.utils.executeAsListAwait
import app.filemanager.utils.executeAsOneOrNullAwait
import korlibs.io.lang.Charsets
import korlibs.io.compression.zip.ZipFile
import korlibs.io.file.std.localVfs
import korlibs.io.file.std.openAsZip
import korlibs.io.lang.FileNotFoundException
import korlibs.io.stream.openAsync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock

private val toolboxPluginJson = Json {
    ignoreUnknownKeys = true
}

class ToolboxPluginState : KoinComponent {
    private val database by inject<FileManagerDatabase>()
    private val mainScope = MainScope()
    private val promptMutex = Mutex()
    private val promptQueue = ArrayDeque<PluginPermissionPrompt>()
    private val promptDeferreds = linkedMapOf<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()

    private val _plugins = MutableStateFlow<List<ToolboxPlugin>>(emptyList())
    val plugins: StateFlow<List<ToolboxPlugin>> = _plugins.asStateFlow()

    private val _permissionPrompt = MutableStateFlow<PluginPermissionPrompt?>(null)
    val permissionPrompt: StateFlow<PluginPermissionPrompt?> = _permissionPrompt.asStateFlow()

    suspend fun loadAll() {
        _plugins.value = withContext(Dispatchers.Default) {
            database.toolboxPluginQueries.selectAll().executeAsListAwait()
        }
    }

    suspend fun installPlugin(zipFile: FileSimpleInfo): Result<ToolboxPlugin> = withContext(Dispatchers.Default) {
        runCatching {
            require(zipFile.name.endsWith(".zip", ignoreCase = true)) { "请选择 ZIP 插件包" }
            LogKit.i("插件安装开始: source=${zipFile.path} name=${zipFile.name}")
            val zipBytes = FileUtils.readFile(zipFile.path).getOrElse { throwable -> throw throwable }
            val archiveInfo = readPluginArchiveInfo(zipBytes)
            val existing = database.toolboxPluginQueries.selectByPluginId(archiveInfo.manifest.id).executeAsOneOrNullAwait()
            val pluginPath = resolvePluginInstallPath(archiveInfo.manifest.id)
            LogKit.i(
                "插件安装解析完成: pluginId=${archiveInfo.manifest.id} " +
                    "manifest=${archiveInfo.manifestArchivePath} entry=${archiveInfo.manifest.entry} " +
                    "target=$pluginPath"
            )
            val preservedGrantedPermissions = existing
                ?.grantedOptionalPermissions()
                ?.filter { permission -> permission in archiveInfo.manifest.optionalPermissions }
                .orEmpty()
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
                val installedManifestInfo = readInstalledManifestInfo(pluginPath).getOrElse { throwable -> throw throwable }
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
                    installedAt = preservedInstalledAt,
                    updatedAt = nowEpochMillis(),
                ).awaitDatabaseReady()
                LogKit.i("插件安装完成: pluginId=${archiveInfo.manifest.id} path=$pluginPath")
            } catch (throwable: Throwable) {
                LogKit.e("插件安装失败: pluginId=${archiveInfo.manifest.id} path=$pluginPath", throwable)
                runCatching { PathUtils.deleteDirectory(pluginPath) }
                throw throwable
            }

            val stored = database.toolboxPluginQueries.selectByPluginId(archiveInfo.manifest.id).executeAsOneOrNullAwait()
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

    internal suspend fun loadPluginDetails(pluginId: String): Result<ToolboxPluginDetails> = withContext(Dispatchers.Default) {
        runCatching {
            val stored = requirePlugin(pluginId)
            val manifestInfo = readInstalledManifestInfo(stored.pluginPath).getOrElse { throwable -> throw throwable }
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

    internal suspend fun buildLaunchInfo(pluginId: String): Result<ToolboxPluginLaunchInfo> = withContext(Dispatchers.Default) {
        runCatching {
            val stored = requirePlugin(pluginId)
            require(stored.enabled) { "插件已停用" }
            repairInstalledPluginHtmlFiles(stored.pluginPath)
            val manifestInfo = readInstalledManifestInfo(stored.pluginPath).getOrElse { throwable -> throw throwable }
            validateStoredFields(
                stored = stored.toStoredFields(),
                manifestInfo = manifestInfo,
            )
            val entryPath = resolvePluginFilePath(stored.pluginPath, manifestInfo.manifest.entry, required = true)
                ?: throw FileNotFoundException("未找到插件入口文件")
            val resolvedUrl = resolvePluginEntryUrl(entryPath)
            LogKit.i(
                "插件启动校验通过: pluginId=${stored.pluginId} entry=${manifestInfo.manifest.entry} " +
                    "entryPath=$entryPath url=$resolvedUrl hosts=${manifestInfo.manifest.hostPermissions.size} " +
                    "permissions=${manifestInfo.manifest.permissions.size} optional=${manifestInfo.manifest.optionalPermissions.size}"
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

    internal suspend fun requestOptionalPermission(
        context: PluginWebViewSessionContext,
        permission: String,
    ): Boolean {
        if (permission in context.grantedOptionalPermissions) return true

        val key = promptKey(context.pluginId, permission)
        val deferred = promptMutex.withLock {
            promptDeferreds[key]?.let { return@withLock it }

            val created = kotlinx.coroutines.CompletableDeferred<Boolean>()
            promptDeferreds[key] = created
            val prompt = PluginPermissionPrompt(
                key = key,
                pluginId = context.pluginId,
                pluginName = context.pluginName,
                permission = permission,
                description = parsePluginPermissionRule(permission)?.describe() ?: permission,
            )
            if (_permissionPrompt.value == null) {
                _permissionPrompt.value = prompt
            } else {
                promptQueue.addLast(prompt)
            }
            created
        }

        val approved = deferred.await()
        if (approved) {
            context.grantedOptionalPermissions.add(permission)
            LogKit.i("插件可选权限已授予: pluginId=${context.pluginId} permission=$permission")
        } else {
            LogKit.w("插件可选权限被拒绝: pluginId=${context.pluginId} permission=$permission")
        }
        return approved
    }

    suspend fun respondToPermissionPrompt(approved: Boolean) {
        val currentPrompt = _permissionPrompt.value ?: return
        if (approved) {
            grantOptionalPermission(
                pluginId = currentPrompt.pluginId,
                permission = currentPrompt.permission,
            )
        }

        promptMutex.withLock {
            promptDeferreds.remove(currentPrompt.key)?.complete(approved)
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
            val plugin = requirePlugin(pluginId)
            val nextPermissions = (plugin.grantedOptionalPermissions() + permission).distinct().sorted()
            database.toolboxPluginQueries.updateGrantedOptionalPermissions(
                pluginId = pluginId,
                grantedOptionalPermissionsJson = encodeGrantedOptionalPermissions(nextPermissions),
                updatedAt = nowEpochMillis(),
            ).awaitDatabaseReady()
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
    val permission: String,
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
        val normalizedIconRelativePath = manifest.icon?.takeIf { icon -> icon.isNotBlank() }?.let(::normalizeRelativePluginResourcePathOrNull)
        LogKit.d(
            "插件压缩包解析: manifest=$manifestArchivePath prefix=${archivePrefix.ifBlank { "." }} " +
                "pluginId=${manifest.id} entry=${manifest.entry}"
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
        zipIndex.files.values
            .sortedBy { entry -> entry.path }
            .forEach { entry ->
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

private suspend fun readInstalledManifestInfo(pluginPath: String): Result<InstalledManifestInfo> = withContext(Dispatchers.Default) {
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
            normalizedIconRelativePath = manifest.icon?.takeIf { icon -> icon.isNotBlank() }?.let(::normalizeRelativePluginResourcePathOrNull),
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
        require(parsePluginPermissionRule(permission) != null) { "存在非法 permissions 权限: $permission" }
    }
    manifest.hostPermissions.forEach { permission ->
        require(parsePluginPermissionRule(permission) != null) { "存在非法 host_permissions 权限: $permission" }
    }
    manifest.optionalPermissions.forEach { permission ->
        require(parsePluginPermissionRule(permission) != null) { "存在非法 optional_permissions 权限: $permission" }
    }
}

private fun validateStoredFields(
    stored: PluginStoredFields,
    manifestInfo: InstalledManifestInfo,
) {
    require(stored.pluginId == manifestInfo.manifest.id) { "插件 id 与数据库记录不一致" }
    require(stored.name == manifestInfo.manifest.name) { "插件名称与数据库记录不一致" }
    require(stored.version == manifestInfo.manifest.version) { "插件版本与数据库记录不一致" }
    require((stored.iconRelativePath ?: "") == (manifestInfo.normalizedIconRelativePath ?: "")) { "插件图标与数据库记录不一致" }
}

private fun ToolboxPlugin.toStoredFields(): PluginStoredFields {
    return PluginStoredFields(
        pluginId = pluginId,
        name = name,
        version = version,
        iconRelativePath = iconRelativePath,
    )
}

private fun ToolboxPlugin.toSessionContext(
    manifest: PluginWebViewManifest,
): PluginWebViewSessionContext {
    return PluginWebViewSessionContext(
        pluginId = pluginId,
        pluginName = name,
        pluginPath = pluginPath,
        mandatoryPermissions = manifest.permissions,
        hostPermissions = manifest.hostPermissions,
        optionalPermissions = manifest.optionalPermissions,
        grantedOptionalPermissions = grantedOptionalPermissions().toMutableSet(),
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

private fun buildPluginPath(
    basePath: String,
    relativePath: String,
): String {
    val separator = PathUtils.getPathSeparator()
    val normalizedBase = basePath.trimEnd('/', '\\')
    val normalizedRelative = relativePath.replace('/', separator.first()).replace('\\', separator.first())
    return "$normalizedBase$separator$normalizedRelative"
}

private fun buildPluginManifestPath(pluginPath: String): String = buildPluginPath(pluginPath, "manifest.json")

private fun resolvePluginInstallPath(pluginId: String): String {
    return buildPluginPath(resolvePluginDirectory(), pluginId)
}

internal fun resolvePluginDirectory(): String {
    val separator = PathUtils.getPathSeparator()
    val appPath = PathUtils.getAppPath().trimEnd('/', '\\')
    return "$appPath${separator}plugin"
}

private fun findManifestArchivePath(zipFile: ZipFile): String {
    val manifestCandidates = zipFile.files.values
        .filter { entry -> !entry.isDirectory }
        .map { entry -> normalizeArchivePath(entry.path) }
        .filter { path -> path == "manifest.json" || path.endsWith("/manifest.json") }
        .distinct()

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

private suspend fun repairInstalledPluginHtmlFiles(pluginPath: String) {
    val pluginRoot = normalizePluginRoot(pluginPath)
    val htmlFiles = mutableListOf<String>()
    PathUtils.traverse(pluginPath).collect { result ->
        result.getOrNull()
            ?.filter { item -> !item.isDirectory && item.name.endsWith(".html", ignoreCase = true) }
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
            LogKit.i(
                "插件 HTML 资源路径已修正: html=$htmlPath prefix=$relativePrefix " +
                "targets=${matchedTargets.joinToString()}"
            )
        } else {
            LogKit.d("插件 HTML 资源检查通过: html=$htmlPath rootRelativeTargets=${matchedTargets.size}")
        }
    }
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

internal fun stripPluginHtmlCrossorigin(html: String): String =
    html.replace(CROSSORIGIN_ATTRIBUTE_REGEX, "")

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

private fun normalizePluginRoot(path: String): String =
    path.replace('\\', '/').trimEnd('/')

private fun ToolboxPlugin.grantedOptionalPermissions(): List<String> {
    return runCatching {
        toolboxPluginJson.decodeFromString(ListSerializer(String.serializer()), grantedOptionalPermissionsJson)
    }.getOrDefault(emptyList())
}

private fun encodeGrantedOptionalPermissions(permissions: List<String>): String {
    return toolboxPluginJson.encodeToString(ListSerializer(String.serializer()), permissions.sorted())
}

private fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

private fun promptKey(pluginId: String, permission: String): String = "$pluginId::$permission"

private val WINDOWS_PATH_PREFIX = Regex("^[A-Za-z]:/")
private val ROOT_RELATIVE_HTML_RESOURCE_REGEX = Regex("""\b(src|href)\s*=\s*(["'])/([^"']+)""", RegexOption.IGNORE_CASE)
private val CROSSORIGIN_ATTRIBUTE_REGEX = Regex("""\s+crossorigin(?:\s*=\s*(["']).*?\1)?""", RegexOption.IGNORE_CASE)
private val HEAD_OPEN_TAG_REGEX = Regex("""<head[^>]*>""", RegexOption.IGNORE_CASE)
private val BASE_HREF_TAG_REGEX = Regex("""<base\s+href\s*=""", RegexOption.IGNORE_CASE)
