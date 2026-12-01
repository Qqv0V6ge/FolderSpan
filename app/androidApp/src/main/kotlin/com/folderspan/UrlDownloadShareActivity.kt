package com.folderspan

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.folderspan.ui.screen.main.parseDownloadShareLink

internal const val ACTION_OPEN_URL_DOWNLOAD = "com.folderspan.intent.OPEN_URL_DOWNLOAD"
internal const val EXTRA_URL_DOWNLOAD_LINK = "com.folderspan.extra.URL_DOWNLOAD_LINK"

class UrlDownloadShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent?.action == Intent.ACTION_SEND) {
            val link = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(::parseDownloadShareLink)
            if (link != null) {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    action = ACTION_OPEN_URL_DOWNLOAD
                    putExtra(EXTRA_URL_DOWNLOAD_LINK, link)
                })
            }
        }
        finish()
    }
}
