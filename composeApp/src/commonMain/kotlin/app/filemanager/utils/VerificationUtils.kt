package app.filemanager.utils

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.db.FileFilter

object VerificationUtils {
    fun folder(text: String, fileInfos: List<FileSimpleInfo>, ignoreName: List<String> = emptyList()): Pair<Boolean, String> {
        val nameRegex = "[\\\\/:*?\"<>|]".toRegex()
        val filter = fileInfos.filter { item ->  if (ignoreName.contains(item.name)) false else item.name == text }
        return if (filter.isNotEmpty()) {
            Pair(true, "“$text”，已存在了。换个名称试试吧！")
        } else if (nameRegex.find(text) != null) {
            Pair(true, "名字不能包含有“\\\\/:*?\"<>|”这些符号。")
        } else {
            Pair(false, "")
        }
    }

    fun file(text: String, fileInfos: List<FileSimpleInfo>, ignoreName: List<String> = emptyList()): Pair<Boolean, String> {
        val nameRegex = "[\\\\/:*?\"<>|]".toRegex()
        val filter = fileInfos.filter { item ->  if (ignoreName.contains(item.name)) false else item.name == text }
        return if (text.isEmpty()) {
            Pair(true, "名称不能为空")
        } else if (filter.isNotEmpty()) {
            Pair(true, "“$text”，已存在了。换个名称试试吧！")
        } else if (nameRegex.find(text) != null) {
            Pair(true, "名字不能包含有“\\\\/:*?\"<>|”这些符号。")
        } else {
            Pair(false, "")
        }
    }

    fun filterType(text: String, filterFileTypes: List<FileFilter>): Pair<Boolean, String> {
        val filter = filterFileTypes.filter { item ->  item.name == text }
        return if (filter.isNotEmpty()) {
            Pair(true, "“$text”，已存在了。换个名称试试吧！")
        } else {
            Pair(false, "")
        }
    }

    fun filterExtensions(text: String, extensions: List<String>): Pair<Boolean, String> {
        val filter = extensions.filter { item ->  item.replaceFirst(".", "") == text.replaceFirst(".", "") }
        return if (filter.isNotEmpty()) {
            Pair(true, "“$text”，已存在了。换个名称试试吧！")
        } else {
            Pair(false, "")
        }
    }
}