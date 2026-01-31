package app.filemanager.exception

class NetworkUnsupportedException(
    message: String = "当前平台不支持该网络协议"
) : Exception(message)
