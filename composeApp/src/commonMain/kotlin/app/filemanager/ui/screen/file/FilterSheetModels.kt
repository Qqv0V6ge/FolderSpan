package app.filemanager.ui.screen.file

import app.filemanager.data.file.FileProtocol

internal enum class EntryTypeFilter {
    All,
    FileOnly,
    FolderOnly
}

internal enum class RecentTimeFilter {
    All,
    Today,
    Last7Days,
    Last30Days
}

internal enum class FavoritePinFilter {
    All,
    Pinned,
    Unpinned
}

internal fun EntryTypeFilter.label(): String = when (this) {
    EntryTypeFilter.All -> "全部类型"
    EntryTypeFilter.FileOnly -> "仅文件"
    EntryTypeFilter.FolderOnly -> "仅文件夹"
}

internal fun RecentTimeFilter.label(): String = when (this) {
    RecentTimeFilter.All -> "全部时间"
    RecentTimeFilter.Today -> "今天"
    RecentTimeFilter.Last7Days -> "近7天"
    RecentTimeFilter.Last30Days -> "近30天"
}

internal fun FavoritePinFilter.label(): String = when (this) {
    FavoritePinFilter.All -> "全部"
    FavoritePinFilter.Pinned -> "仅置顶"
    FavoritePinFilter.Unpinned -> "仅非置顶"
}

internal fun FileProtocol.filterLabel(): String = when (this) {
    FileProtocol.Local -> "本地"
    FileProtocol.Device -> "设备"
    FileProtocol.Share -> "分享"
    FileProtocol.SystemShare -> "系统分享"
    FileProtocol.Network -> "网络"
}

internal val supportedFilterProtocols = listOf(
    FileProtocol.Local,
    FileProtocol.Device,
    FileProtocol.Network,
)
