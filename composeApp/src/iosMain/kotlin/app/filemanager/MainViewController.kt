package app.filemanager

import androidx.compose.ui.window.ComposeUIViewController
import app.filemanager.di.initKoin

fun MainViewController() = run {
    initKoin()
    ComposeUIViewController { App() }
}
