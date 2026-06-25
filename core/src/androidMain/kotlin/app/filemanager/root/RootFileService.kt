package app.filemanager.root

import android.content.Intent
import android.os.IBinder
import app.filemanager.shizuku.ShizukuFileService
import com.topjohnwu.superuser.ipc.RootService

class RootFileService : RootService() {
    override fun onBind(intent: Intent): IBinder = ShizukuFileService()
}
