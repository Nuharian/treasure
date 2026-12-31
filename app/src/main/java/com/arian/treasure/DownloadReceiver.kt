package com.arian.treasure

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * DownloadManager tells us when the update APK has landed. Declared in the
 * manifest rather than registered at runtime, so it still fires if the player
 * left the app while the download was running.
 */
class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (id < 0) return
        Updater.onDownloadComplete(ctx.applicationContext, id)
    }
}
