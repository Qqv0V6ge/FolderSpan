package app.filemanager.exception

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@OptIn(ExperimentalSerializationApi::class)
@Serializable
class TimeoutException(@ProtoNumber(1) override val message: String = "超时错误") : Exception()

@OptIn(ExperimentalSerializationApi::class)
@Serializable
class ParameterErrorException(@ProtoNumber(1) override val message: String = "参数错误") : Exception(message)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AuthorityException(@ProtoNumber(1) override val message: String? = "没有权限") : Exception(message)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
class EmptyDataException(@ProtoNumber(1) override val message: String = "没有数据") : Exception()
