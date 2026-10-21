package com.folderspan.pro.data.remote.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

data class PluginProjectLease(val token: String, val generation: Long)

data class PluginDeveloperListQuery(
    val page: Int? = null,
    val pageSize: Int? = null,
    val state: String? = null,
)

@Serializable
data class CreatePluginProjectRequest(val requestId: String, val name: String, val state: String? = null)

@Serializable
data class RenamePluginProjectRequest(val baseRevision: Long, val requestId: String, val name: String)

@Serializable
data class PluginProjectRevisionRequest(val baseRevision: Long, val requestId: String)

@Serializable
data class PluginProjectUploadRequest(
    val baseRevision: Long,
    val baseSyncedAt: Long,
    val requestId: String,
    val name: String,
    val manifest: JsonObject,
)

data class PluginArtifactUploadQuery(
    val projectId: String,
    val projectRevision: Long,
    val requestId: String,
    val kind: String,
)

@Serializable
data class StartPluginSessionRequest(val projectId: String, val artifactId: String)

@Serializable
data class PublishPluginBuildRequest(val sessionId: String, val epoch: String, val artifactId: String)

@Serializable
data class PluginSessionRequest(val sessionId: String, val epoch: String)

@Serializable
data class PluginSessionBuildRequest(val sessionId: String, val epoch: String, val buildRevision: Long)

@Serializable
data class RevokePluginDeviceRequest(val sessionId: String, val epoch: String, val deviceId: String)

@Serializable
data class PluginPublicationSnapshot(
    val name: String,
    val summary: String,
    val description: String,
    val changelog: String,
    val customText: String,
    val free: Boolean,
    val priceMinor: Long,
    val currency: String,
    val platforms: List<String>,
    val minHostVersion: String,
    val maxHostVersion: String,
    val iconId: String,
    val screenshots: List<String>,
)

@Serializable
data class SubmitPluginRequest(val artifactId: String, val requestId: String, val snapshot: PluginPublicationSnapshot)

@Serializable
data class UnpublishPluginRequest(val publishedSnapshotId: String, val reason: String, val requestId: String)
