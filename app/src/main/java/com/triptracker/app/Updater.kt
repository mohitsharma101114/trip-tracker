package com.triptracker.app

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases for a new version, downloads it and installs it.
 * No uninstall needed — saved data is kept.
 */
object Updater {

    private var lastCheck = 0L
    private var busy = false

    fun check(act: Activity, manual: Boolean = false) {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isBlank()) {
            if (manual) toast(act, "This build was not made on GitHub, so updates can't be checked")
            return
        }
        if (busy || TripStore.tracking) return
        val now = System.currentTimeMillis()
        if (!manual && now - lastCheck < 15 * 60 * 1000L) return
        lastCheck = now
        busy = true

        Thread {
            try {
                val conn = URL("https://api.github.com/repos/$repo/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "TripTracker")
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val latest = json.optString("tag_name").trimStart('v', 'V').toIntOrNull() ?: 0
                var apkUrl: String? = null
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url"); break
                        }
                    }
                }
                act.runOnUiThread {
                    busy = false
                    if (latest > BuildConfig.VERSION_CODE && apkUrl != null) {
                        askUpdate(act, latest, apkUrl!!)
                    } else if (manual) {
                        toast(act, "You already have the latest version (v${BuildConfig.VERSION_CODE})")
                    }
                }
            } catch (e: Exception) {
                act.runOnUiThread {
                    busy = false
                    if (manual) toast(act, "Could not check for updates. Check your internet connection.")
                }
            }
        }.start()
    }

    private fun askUpdate(act: Activity, ver: Int, url: String) {
        if (act.isFinishing || TripStore.tracking) return
        AlertDialog.Builder(act)
            .setTitle("Update available")
            .setMessage("Version $ver is available (you have v${BuildConfig.VERSION_CODE}).\n" +
                    "Update now? Your saved trips will be kept.")
            .setPositiveButton("Update") { _, _ -> startUpdate(act, url) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun startUpdate(act: Activity, url: String) {
        // "Allow from this source" must be enabled once
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(act)
                .setTitle("One-time permission needed")
                .setMessage("On the next screen, turn ON \"Allow from this source\", then come back and tap Update again. You only need to do this once.")
                .setPositiveButton("OK") { _, _ ->
                    act.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${act.packageName}"))
                    )
                    lastCheck = 0L
                }
                .setNegativeButton("Later", null)
                .show()
            return
        }

        val dlg = AlertDialog.Builder(act)
            .setTitle("Downloading update")
            .setMessage("0%")
            .setCancelable(false)
            .show()
        busy = true

        Thread {
            try {
                val file = File(act.cacheDir, "update.apk")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "TripTracker")
                conn.connectTimeout = 20000
                conn.readTimeout = 30000
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    act.runOnUiThread { dlg.setMessage("$pct%") }
                                }
                            }
                        }
                    }
                }
                act.runOnUiThread { dlg.setMessage("Installing…") }
                install(act, file)
                act.runOnUiThread { if (dlg.isShowing) dlg.dismiss(); busy = false }
            } catch (e: Exception) {
                act.runOnUiThread {
                    if (dlg.isShowing) dlg.dismiss()
                    busy = false
                    toast(act, "Update failed: ${e.message}")
                }
            }
        }.start()
    }

    private fun install(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            // On Android 12+, update without an "Install" tap where possible
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = if (Build.VERSION.SDK_INT >= 31)
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            else PendingIntent.FLAG_UPDATE_CURRENT
            val pi = PendingIntent.getBroadcast(
                c, sessionId, Intent(c, InstallReceiver::class.java), flags
            )
            session.commit(pi.intentSender)
        }
    }

    private fun toast(c: Context, msg: String) =
        Toast.makeText(c, msg, Toast.LENGTH_LONG).show()
}

/** Android sends the install result here. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = confirmIntent(i)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { c.startActivity(confirm) } catch (_: Exception) {}
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { /* app restart ho jayegi */ }
            else -> {
                val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Toast.makeText(c, "Update was not installed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun confirmIntent(i: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        else i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
}
