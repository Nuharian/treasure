package com.arian.treasure

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Over-the-air updates for an APK that is not on the Play Store.
 *
 * The app reads a small JSON manifest from a URL the player sets once, and
 * compares its `versionCode` with this build's. If the manifest is newer the
 * app says so, and one tap downloads the APK through [DownloadManager] and
 * hands it to the system installer. There is no background worker: the
 * check happens when the app is opened, and that is enough for this one.
 *
 * The manifest looks like this, and can live anywhere that serves plain
 * HTTPS — a GitHub release asset, a Gist, a static host:
 *
 * ```json
 * {
 *   "versionCode": 2,
 *   "versionName": "1.1",
 *   "notes": "Pink butterflies.",
 *   "apkUrl": "https://example.com/treasure/app-debug.apk"
 * }
 * ```
 *
 * `notes` is optional. Nothing here runs until a URL is set, and a bad URL,
 * a timeout or malformed JSON is reported rather than thrown: an update
 * check must never be able to stop someone reading their letter.
 */
object Updater {

    const val CHANNEL_UPDATE = "treasure_update"
    private const val PREFS = "treasure_update"

    /**
     * Where this build looks unless told otherwise. Set it to "" to ship a
     * build that checks nothing until someone enters a URL by hand.
     */
    const val DEFAULT_MANIFEST =
        "https://treasure-updates.vercel.app/update.json"

    private const val K_URL = "manifestUrl"
    private const val K_URL_SET = "manifestUrlSet"
    private const val K_AUTO = "autoCheck"
    private const val K_STATUS = "status"
    private const val K_MESSAGE = "message"
    private const val K_CHECKED = "checkedAt"
    private const val K_CODE = "foundCode"
    private const val K_NAME = "foundName"
    private const val K_NOTES = "foundNotes"
    private const val K_APK = "foundApk"
    private const val K_DOWNLOAD = "downloadId"
    private const val K_SEEN = "seenCode"

    /** idle, checking, current, available, downloading, ready, error. */
    private const val IDLE = "idle"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // --- what the UI reads ---------------------------------------------------

    /**
     * The default stands until someone changes it. An explicitly saved empty
     * string means "off", which is why the two cases are told apart rather
     * than falling back whenever the stored value is blank.
     */
    fun manifestUrl(ctx: Context): String {
        val p = prefs(ctx)
        if (!p.getBoolean(K_URL_SET, false)) return DEFAULT_MANIFEST
        return p.getString(K_URL, "") ?: ""
    }

    fun autoCheck(ctx: Context): Boolean = prefs(ctx).getBoolean(K_AUTO, true)

    fun versionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) {
        "?"
    }

    @Suppress("DEPRECATION")
    fun versionCode(ctx: Context): Long = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()
    } catch (_: Throwable) {
        0L
    }

    /** Everything the settings panel needs, as one JSON object. */
    /**
     * True when the build running now is newer than the one last acknowledged
     * — i.e. the player has just come back from an update and has not yet been
     * shown what changed. A first-ever install is not an update, so it records
     * the current build silently and shows nothing.
     */
    fun justUpdated(ctx: Context): Boolean {
        val p = prefs(ctx)
        val seen = p.getLong(K_SEEN, -1L)
        val now = versionCode(ctx)
        if (seen < 0L) {
            p.edit().putLong(K_SEEN, now).apply()
            return false
        }
        return now > seen
    }

    /** Called once the "what's new" card has been shown. */
    fun ackVersion(ctx: Context) {
        prefs(ctx).edit().putLong(K_SEEN, versionCode(ctx)).apply()
    }

    fun toJson(ctx: Context): String {
        val p = prefs(ctx)
        val o = JSONObject()
        o.put("versionName", versionName(ctx))
        o.put("versionCode", versionCode(ctx))
        o.put("url", manifestUrl(ctx))
        o.put("auto", autoCheck(ctx))
        o.put("status", p.getString(K_STATUS, IDLE))
        o.put("message", p.getString(K_MESSAGE, ""))
        o.put("checkedAt", p.getLong(K_CHECKED, 0L))
        o.put("newVersion", p.getString(K_NAME, ""))
        o.put("newCode", p.getLong(K_CODE, 0L))
        o.put("notes", p.getString(K_NOTES, ""))
        o.put("canInstall", canInstall(ctx))
        o.put("justUpdated", justUpdated(ctx))
        return o.toString()
    }

    private fun setStatus(ctx: Context, status: String, message: String = "") {
        prefs(ctx).edit().putString(K_STATUS, status).putString(K_MESSAGE, message).apply()
    }

    // --- settings ------------------------------------------------------------

    fun setManifestUrl(ctx: Context, raw: String) {
        val url = raw.trim()
        prefs(ctx).edit()
            .putString(K_URL, url)
            .putBoolean(K_URL_SET, true)
            // A new source invalidates whatever the last one said.
            .remove(K_CODE).remove(K_NAME).remove(K_NOTES).remove(K_APK)
            .putString(K_STATUS, IDLE).putString(K_MESSAGE, "")
            .apply()
    }

    fun setAutoCheck(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(K_AUTO, on).apply()
    }

    // --- the check -----------------------------------------------------------

    /**
     * Fetch the manifest and record what it says. Blocking: call it from a
     * worker or a background thread, never from the UI thread or from a
     * JavaScript bridge call the renderer is waiting on.
     *
     * @return true if the manifest advertises a newer build than this one.
     */
    fun checkNow(ctx: Context): Boolean {
        val url = manifestUrl(ctx)
        if (url.isEmpty()) {
            setStatus(ctx, "error", "No update source set.")
            return false
        }
        setStatus(ctx, "checking")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                // No name, no device: an update check is not a reason to tell
                // a server who is asking.
                setRequestProperty("User-Agent", "Bloom-Updater")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) {
                setStatus(ctx, "error", "Server said ${conn.responseCode}.")
                return false
            }
            // A manifest is a few hundred bytes. Anything huge is not one.
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            if (body.length > 64_000) {
                setStatus(ctx, "error", "That does not look like a manifest.")
                return false
            }
            val o = JSONObject(body)
            val code = o.optLong("versionCode", -1L)
            val name = o.optString("versionName", "")
            val apk = o.optString("apkUrl", "")
            if (code <= 0L || apk.isEmpty()) {
                setStatus(ctx, "error", "Manifest is missing versionCode or apkUrl.")
                return false
            }
            if (!apk.startsWith("https://")) {
                setStatus(ctx, "error", "The APK link must be https.")
                return false
            }
            prefs(ctx).edit()
                .putLong(K_CODE, code)
                .putString(K_NAME, if (name.isEmpty()) code.toString() else name)
                .putString(K_NOTES, o.optString("notes", "").take(400))
                .putString(K_APK, apk)
                .putLong(K_CHECKED, System.currentTimeMillis())
                .apply()
            val newer = code > versionCode(ctx)
            setStatus(ctx, if (newer) "available" else "current")
            return newer
        } catch (e: Throwable) {
            setStatus(ctx, "error", e.message?.take(120) ?: "Could not reach the server.")
            return false
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) { }
        }
    }

    /** Kick [checkNow] off on its own thread; the UI polls [toJson]. */
    fun checkInBackground(ctx: Context) {
        val app = ctx.applicationContext
        setStatus(app, "checking")
        Thread { checkNow(app) }.start()
    }

    // --- download and install ------------------------------------------------

    /**
     * On Android 8 and up an app may only install packages if the player has
     * allowed it specifically. There is no way to grant that silently, and
     * there should not be.
     */
    fun canInstall(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ctx.packageManager.canRequestPackageInstalls()
        else true

    /** Send the player to the one settings screen that can grant it. */
    fun requestInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
        }
    }

    /**
     * Queue the APK. DownloadManager shows its own progress in the shade and
     * survives the app being backgrounded, which a hand-rolled download would
     * not. Returns false if there was nothing to download.
     */
    fun startDownload(ctx: Context): Boolean {
        val apk = prefs(ctx).getString(K_APK, "") ?: ""
        val version = prefs(ctx).getString(K_NAME, "") ?: ""
        if (apk.isEmpty()) {
            setStatus(ctx, "error", "Check for an update first.")
            return false
        }
        return try {
            val dm = ctx.getSystemService(DownloadManager::class.java)
            // Clear any earlier attempt so the folder does not fill up.
            prefs(ctx).getLong(K_DOWNLOAD, -1L).let { if (it >= 0) dm.remove(it) }
            val req = DownloadManager.Request(Uri.parse(apk))
                .setTitle("Bloom $version")
                .setDescription("Downloading the update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                .setDestinationInExternalFilesDir(
                    ctx, Environment.DIRECTORY_DOWNLOADS, "bloom-update.apk"
                )
            val id = dm.enqueue(req)
            prefs(ctx).edit().putLong(K_DOWNLOAD, id).apply()
            setStatus(ctx, "downloading")
            true
        } catch (e: Throwable) {
            setStatus(ctx, "error", e.message?.take(120) ?: "Download failed.")
            false
        }
    }

    /** The id [startDownload] queued, or -1. */
    fun downloadId(ctx: Context): Long = prefs(ctx).getLong(K_DOWNLOAD, -1L)

    /**
     * Hand the finished download to the system installer. The URI comes from
     * DownloadManager, which gives a `content://` one on every version we
     * support, so no FileProvider is needed.
     */
    fun install(ctx: Context): Boolean {
        val id = downloadId(ctx)
        if (id < 0) return false
        if (!canInstall(ctx)) {
            requestInstallPermission(ctx)
            return false
        }
        return try {
            val dm = ctx.getSystemService(DownloadManager::class.java)
            val uri = dm.getUriForDownloadedFile(id) ?: run {
                setStatus(ctx, "error", "The download is not finished.")
                return false
            }
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: Throwable) {
            setStatus(ctx, "error", e.message?.take(120) ?: "Could not open the installer.")
            false
        }
    }

    /** Called when DownloadManager reports our download has landed. */
    fun onDownloadComplete(ctx: Context, id: Long) {
        if (id != downloadId(ctx)) return
        setStatus(ctx, "ready")
        notifyUpdate(
            ctx,
            "Update ready to install",
            "Bloom ${prefs(ctx).getString(K_NAME, "")} has downloaded. Tap to install."
        )
    }

    // --- the daily check -----------------------------------------------------

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = ctx.getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_UPDATE) != null) return
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATE, "Updates", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Tells you when a new version of Bloom is out." }
        )
    }

    fun notifyUpdate(ctx: Context, title: String, body: String) {
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 7, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_UPDATE)
            .setSmallIcon(R.drawable.ic_stat_treasure)
            .setColor(0xFFFF8FC0.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(7001, n)
        } catch (_: SecurityException) {
            // Notifications are not granted. The panel still shows the update.
        }
    }
}

/** Looks for a new version once a day and says so if it finds one. */
