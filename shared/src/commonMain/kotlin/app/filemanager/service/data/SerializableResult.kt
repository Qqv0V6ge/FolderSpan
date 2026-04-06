package app.filemanager.service.data

import app.filemanager.exception.AuthorityException
import app.filemanager.exception.EmptyDataException
import app.filemanager.exception.ParameterErrorException
import app.filemanager.exception.TimeoutException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoNumber
import kotlinx.serialization.protobuf.ProtoBuf

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SerializableResult<T>(
    @ProtoNumber(1) val isSuccess: Boolean,
    @ProtoNumber(2) val data: ByteArray = byteArrayOf(),
    @ProtoNumber(3) val errorMessage: String? = null,
    @ProtoNumber(4) val errorType: String? = null,
    @ProtoNumber(5) val hasData: Boolean = false,
) {
    companion object {
        inline fun <reified T> success(data: T): SerializableResult<T> {
            return SerializableResult(
                isSuccess = true,
                data = ProtoBuf.encodeToByteArray<T>(data),
                hasData = true,
            )
        }

        fun <T> failure(errorMessage: String, errorType: String? = null): SerializableResult<T> {
            return SerializableResult(isSuccess = false, errorMessage = errorMessage, errorType = errorType)
        }

        fun <T> failure(exception: Throwable): SerializableResult<T> {
            return SerializableResult(
                isSuccess = false, 
                errorMessage = exception.message ?: "Unknown error",
                errorType = exception::class.simpleName
            )
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> Result<T>.toSerializableResult(): SerializableResult<T> {
    return if (isSuccess) {
        SerializableResult.success(getOrThrow())
    } else {
        val exception = exceptionOrNull()
        SerializableResult.failure(
            errorMessage = exception?.message ?: "Unknown error",
            errorType = exception?.let { error -> error::class.simpleName }
        )
    }
}

@OptIn(ExperimentalSerializationApi::class)
inline fun <reified T> SerializableResult<T>.toResult(): Result<T> {
    return if (isSuccess) {
        if (!hasData) {
            Result.failure(IllegalStateException("缺少返回数据"))
        } else {
            runCatching { ProtoBuf.decodeFromByteArray<T>(data) }
        }
    } else {
        val exception = recreateException(errorType, errorMessage ?: "Unknown error")
        Result.failure(exception)
    }
}

@PublishedApi
internal fun recreateException(errorType: String?, errorMessage: String): Exception {
    return when (errorType) {
        "EmptyDataException" -> EmptyDataException(errorMessage)
        "AuthorityException" -> AuthorityException(errorMessage)
        "ParameterErrorException" -> ParameterErrorException(errorMessage)
        "TimeoutException" -> TimeoutException(errorMessage)
        else -> Exception(errorMessage)
    }
}
