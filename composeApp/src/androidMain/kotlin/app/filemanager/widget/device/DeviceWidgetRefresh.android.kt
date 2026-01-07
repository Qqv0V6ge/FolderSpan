package app.filemanager.widget

import androidx.glance.appwidget.updateAll
import app.filemanager.androidContext

actual suspend fun requestDeviceWidgetRefresh() {
    DeviceGlanceWidget().updateAll(androidContext())
}
