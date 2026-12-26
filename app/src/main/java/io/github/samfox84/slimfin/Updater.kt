package io.github.samfox84.slimfin

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the repository's "apk" branch for a newer SlimFin and installs it. */
object Updater {
    private const val VERSION_URL = "https://raw.githubusercontent.com/Samfox84/SlimFin/apk/version.json"
    const val ACTION_STATUS = "io.github.samfox84.slimfin.INSTALL_STATUS"

    data class Update(val code: Int, val name: String, val url: String)

    /** The newer build, or null. Network: call off the main thread. */
    fun check(): Update? {
        val c = URL("$VERSION_URL?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000; c.useCaches = false
        val o = try {
            if (c.responseCode != 200) return null
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
        val u = Update(o.getInt("versionCode"), o.getString("versionName"), o.getString("apk"))
        return u.takeIf { it.code > BuildConfig.VERSION_CODE }
    }

    /** False if the user must first allow SlimFin to install apps (settings opened). */
    fun canInstall(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()) return true
        for (i in listOf(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")),
                         Intent(Settings.ACTION_SECURITY_SETTINGS))) {
            try { activity.startActivity(i); break } catch (_: Exception) {}
        }
        return false
    }

    /** Downloads and hands the APK to the installer. Off the main thread. */
    fun install(context: Context, update: Update, progress: (Int) -> Unit) {
        val file = File(context.cacheDir, "update.apk")
        val c = URL(update.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        try {
            val total = c.contentLength.toLong()
            c.inputStream.use { input -> file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            } }
        } finally { c.disconnect() }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }; s.fsync(out)
            }
            val intent = Intent(context, MainActivity::class.java).setAction(ACTION_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getActivity(context, id, intent, flags).intentSender)
        }
    }

    /** The installer's answer, delivered to MainActivity. */
    fun onStatus(activity: Activity, intent: Intent): String? {
        return when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                (intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.let {
                    activity.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                null
            }
            PackageInstaller.STATUS_SUCCESS -> null
            else -> "Update failed: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error")
        }
    }
}
