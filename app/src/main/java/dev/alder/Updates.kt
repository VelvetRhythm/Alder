package dev.alder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.net.URL

/**
 * Updates from the GitHub releases, as Plume does: a release tagged `v1.2` with an .apk attached is offered to every TV
 * on an older version, and Android's package installer puts it in place (same signing key, so data stays).
 */
object Updates {
    private const val LATEST = "https://api.github.com/repos/VelvetRhythm/Alder/releases/latest"
    private const val CHECK_INTERVAL = 4 * 3600_000L // 4 hours instead of once a day

    class Release(val version: String, val apk: String)

    fun mine(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty()

    /** The newest release, or null if the check failed or it has no .apk. Blocks: run it off the main thread. */
    fun latest(c: Context): Release? = runCatching {
        val json = JSONObject(Http.get(LATEST, timeoutMs = 10_000))
        // No release published yet: GitHub answers "Not Found", so nothing is newer than this version.
        val release = if (json.optString("message") == "Not Found") Release(mine(c), "") else {
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url") ?: return null
            Release(json.getString("tag_name").removePrefix("v"), apk)
        }
        release.also {
            val editor = prefs(c).edit().putLong("checked", System.currentTimeMillis())
            if (newerVersion(it.version, mine(c))) {
                editor.putString("available_version", it.version).putString("available_apk", it.apk)
            } else {
                editor.remove("available_version").remove("available_apk")
            }
            editor.apply()
        }
    }.onFailure { android.util.Log.w("Alder", "update check failed: $it") }.getOrNull()

    /** 4 hours since the last check: Home checks in the background; Settings checks whenever opened. */
    fun due(c: Context) = System.currentTimeMillis() - prefs(c).getLong("checked", 0) > CHECK_INTERVAL

    /** The cached available newer release, or null if up-to-date or none found yet. Synchronous. */
    fun available(c: Context): Release? {
        val ver = prefs(c).getString("available_version", null) ?: return null
        val apk = prefs(c).getString("available_apk", null) ?: return null
        return if (newerVersion(ver, mine(c))) Release(ver, apk) else null
    }

    /** True when a newer release is waiting to be installed. Synchronous. */
    fun hasUpdate(c: Context): Boolean = available(c) != null

    /** Home offers each new version once; Settings always shows it. */
    fun offerOnce(c: Context, version: String): Boolean {
        if (prefs(c).getString("offered", null) == version) return false
        prefs(c).edit().putString("offered", version).apply()
        return true
    }

    fun canInstall(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) c.packageManager.canRequestPackageInstalls()
        else try {
            @Suppress("DEPRECATION")
            android.provider.Settings.Secure.getInt(c.contentResolver, android.provider.Settings.Secure.INSTALL_NON_MARKET_APPS) == 1
        } catch (_: Exception) { true }

    /**
     * Opens Android's page for letting Alder install apps. False when this TV has no such page (some Fire TV models
     * keep it under Developer options instead): starting it there crashed Alder.
     */
    fun askToInstall(c: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= 26) {
            c.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            c.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        true
    } catch (e: RuntimeException) { // ActivityNotFoundException, or a SecurityException from a locked-down settings app
        android.util.Log.w("Alder", "no install permission page: $e")
        false
    }

    /** Downloads [release] into an install session and hands it to Android. Blocks: run it off the main thread. */
    fun install(c: Context, release: Release) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        // Android 12+ can skip the confirm box when Alder installed itself last time; otherwise Android asks.
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                // Timeouts: a stalled download used to wait forever with no word. A short file (a dropped connection)
                // is refused here, before Android's installer calls it a package it can't parse.
                // Only Alder's own GitHub releases, over https; Android's same-key check is the second guard.
                if (!release.apk.startsWith("https://github.com/")) throw java.io.IOException("not a GitHub download")
                val c = URL(release.apk).openConnection() as java.net.HttpURLConnection
                c.useCaches = false // 30 MB that would push pictures out of the response cache
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
                val expected = if (Build.VERSION.SDK_INT >= 24) c.contentLengthLong else c.contentLength.toLong()
                val written = c.inputStream.use { input ->
                    session.openWrite("Alder.apk", 0, -1).use { out -> input.copyTo(out).also { session.fsync(out) } }
                }
                if (expected > 0 && written != expected) throw java.io.IOException("download cut short: $written of $expected bytes")
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
            val done = PendingIntent.getBroadcast(c, 0, Intent(c, Status::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(done.intentSender)
        }
    }

    /** The install session reports here: show Android's confirm box, or say why it failed. */
    class Status : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                else -> {
                    android.util.Log.w("Alder", "update install failed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    Toast.makeText(c, "Couldn't install the update", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)
}

/** True when version [a] is newer than [b] ("1.10" > "1.9"; missing parts count as 0). */
internal fun newerVersion(a: String, b: String): Boolean {
    val x = a.split('.').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}
