package app.filemanager.service

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.worker.WebWorkerDriver
import app.filemanager.db.FileManagerDatabase
import org.w3c.dom.Worker

actual class DriverFactory {
    actual fun createDriver(): SqlDriver {
        val workerUrl =
            js("""new URL("@cashapp/sqldelight-sqljs-worker/sqljs.worker.js", import.meta.url)""") as String
        val driver = WebWorkerDriver(Worker(workerUrl))
        FileManagerDatabase.Schema.create(driver)
        return driver
    }
}
