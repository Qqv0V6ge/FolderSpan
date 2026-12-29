package com.folderspan.di

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.Local
import com.folderspan.data.main.share.ShareProtocol
import com.folderspan.plugin.*
import com.folderspan.service.mcp.file.FileEndpointPermissions
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.ui.state.main.NetworkState
import com.folderspan.utils.BookmarkManager
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileSensitivity
import com.folderspan.utils.PathUtils

internal fun pluginEndpointSources(deviceState: DeviceState, networkState: NetworkState): PluginEndpointSources {
    val local = Local()
    val devices = (deviceState.devices.toList() + deviceState.socketDevices.toList()
        .mapNotNull { deviceState.resolveConnectedDevice(it.id) }).distinctBy { it.id }
    return PluginEndpointSources(
        local = PluginLocalEndpointSource(
            PluginEndpointInfo(FileEndpointRef(FileProtocol.Local), local.name, local.pathSeparator, FileEndpointPermissions.from(local.menuPermission)),
            roots = { PathUtils.getRootPaths(FileAccessPermission.Allowed).getOrThrow().map { PluginEndpointRoot(it.path, it.path, true) } },
            directory = { kind -> when (kind) { "home" -> PathUtils.getHomePath(); "cache" -> PathUtils.getCachePath(); else -> PathUtils.getAppPath() } },
            bookmarks = { BookmarkManager.getBookmarks() },
        ),
        devices = devices.map { device ->
            PluginDeviceEndpointSource(
                PluginEndpointInfo(FileEndpointRef(FileProtocol.Device, device.id), device.name, device.pathSeparator, FileEndpointPermissions.from(device.menuPermission)),
                roots = { device.paths.getRootPaths().getOrThrow().map { PluginEndpointRoot(it.path, it.path, true) } },
                directories = { device.paths.getDirectories().getOrThrow() },
                bookmarks = { device.bookmarks.get().getOrThrow() },
            )
        },
        networks = networkState.connectedNetworks.map { network ->
            PluginNetworkEndpointSource(
                PluginEndpointInfo(FileEndpointRef(FileProtocol.Network, pluginSourceId(FileProtocol.Network, network.protocolId)),
                    network.name, network.pathSeparator, FileEndpointPermissions.from(network.menuPermission)),
                roots = { network.getRootPaths().map { PluginEndpointRoot(it.path, it.path, true) } },
            )
        },
        shares = deviceState.shares.toList().filter { it.protocol == ShareProtocol.Remote && it.session?.isActive == true }.map { share ->
            PluginShareEndpointSource(
                PluginEndpointInfo(FileEndpointRef(FileProtocol.Share, share.id), share.name, share.pathSeparator.ifBlank { "/" }, FileEndpointPermissions.from(share.menuPermission)),
                entries = {
                    share.getRootList().getOrThrow().filter { !it.isSymbolicLink && it.sensitivity == FileSensitivity.None }
                        .map { PluginEndpointRoot(it.name, it.path, it.isDirectory) }
                },
            )
        },
    )
}
