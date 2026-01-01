package app.filemanager.extensions

import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator

/**
 * 安全地push一个页面，如果当前页面已经是目标页面则不重复push
 */
fun Navigator.pushSafe(screen: Screen) {
    if (lastItem::class != screen::class) {
        push(screen)
    }
}