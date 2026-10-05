package com.folderspan.service.path

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/** Directory locations only; file operations retain their own permission and sensitive-path checks. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceDirectories(
    @ProtoNumber(1) val home: String? = null,
    @ProtoNumber(2) val cache: String? = null,
    @ProtoNumber(3) val app: String? = null,
)
