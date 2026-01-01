package app.filemanager.ui.state.main

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.component.KoinComponent

class DrawerState : KoinComponent {
    private val _isExpandBookmark: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val isExpandBookmark: StateFlow<Boolean> = _isExpandBookmark
    fun updateExpandBookmark(value: Boolean) {
        _isExpandBookmark.value = value
    }

    private val _isExpandDevice: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val isExpandDevice: StateFlow<Boolean> = _isExpandDevice
    fun updateExpandDevice(value: Boolean) {
        _isExpandDevice.value = value
    }

    private val _isExpandShare: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val isExpandShare: StateFlow<Boolean> = _isExpandShare
    fun updateExpandShare(value: Boolean) {
        _isExpandShare.value = value
    }

    private val _isExpandNetwork: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val isExpandNetwork: StateFlow<Boolean> = _isExpandNetwork
    fun updateExpandNetwork(value: Boolean) {
        _isExpandNetwork.value = value
    }
}