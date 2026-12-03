package com.reuxs.capsule

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.widget.Toast

/**
 * In-app update: the release APK is downloaded by the system DownloadManager
 * and handed straight to the package installer, so the update happens inside
 * ReuXs instead of sending the user to a browser tab. No token, no secret.
 */
object ApkUpdater {

    private const val TAG = "ReuXsUpdate"
    private const val APK_MIME = "application/vnd.android.package-archive"

    private var receiver: BroadcastReceiver? = null
    private var downloadId: Long = -1L

    /**
     * Downloads [apkUrl] and opens the installer once it is complete. When the
     * release has no `.apk` asset, [fallbackUrl] (the release page) is opened.
     */
    fun install(context: Context, apkUrl: String?, version: String?, fallbackUrl: String) {
        val app = context.applicationContext

        if (apkUrl.isNullOrBlank()) {
            openBrowser(app, fallbackUrl)
            return
        }

        if (!canInstall(app)) {
            Toast.makeText(
                app,
                "Güncellemeyi kurmak için ReuXs'e \"bilinmeyen uygulama kurma\" iznini ver.",
                Toast.LENGTH_LONG
            ).show()
            openInstallPermission(app)
            return
        }

        val manager = app.getSystemService(DownloadManager::class.java)
        if (manager == null) {
            openBrowser(app, apkUrl)
            return
        }

        val label = version?.takeIf { it.isNotBlank() }?.let { "ReuXs v$it" }
            ?: "ReuXs güncellemesi"
        val fileName = "ReuXs-${version?.takeIf { it.isNotBlank() } ?: "latest"}.apk"

        val request = DownloadManager.Request(Uri.parse(apkUrl))
            .setTitle(label)
            .setDescription("İndiriliyor… kurulum hemen ardından açılır.")
            .setMimeType(APK_MIME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, fileName)

        val id = runCatching { manager.enqueue(request) }.getOrElse { error ->
            Log.w(TAG, "Could not enqueue the update download: ${error.message}")
            openBrowser(app, apkUrl)
            return
        }

        downloadId = id
        watch(app, manager)
        Toast.makeText(app, "$label indiriliyor…", Toast.LENGTH_SHORT).show()
    }

    /** Waits for this download only, then starts the installer from the app. */
    private fun watch(app: Context, manager: DownloadManager) {
        stopWatching(app)

        val broadcast = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val finished = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
                if (finished != downloadId) return

                stopWatching(app)
                val uri = runCatching { manager.getUriForDownloadedFile(finished) }.getOrNull()
                if (uri == null) {
                    Toast.makeText(
                        app,
                        "Güncelleme indirilemedi. Sürüm sayfası açılıyor.",
                        Toast.LENGTH_LONG
                    ).show()
                    openBrowser(app, "https://github.com/${
                        app.getString(R.string.reuxs_repo_owner)
                    }/${app.getString(R.string.reuxs_repo_name)}/releases/latest")
                    return
                }
                launchInstaller(app, uri)
            }
        }

        receiver = broadcast
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(broadcast, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(broadcast, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE))
            }
        }.onFailure { error ->
            Log.w(TAG, "Could not watch the update download: ${error.message}")
            receiver = null
        }
    }

    private fun stopWatching(app: Context) {
        val current = receiver ?: return
        receiver = null
        runCatching { app.unregisterReceiver(current) }
    }

    private fun launchInstaller(app: Context, uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }.onFailure { error ->
            Log.w(TAG, "Package installer refused to open: ${error.message}")
            Toast.makeText(app, "Kurulum ekranı açılamadı.", Toast.LENGTH_LONG).show()
        }
    }

    /** Android 8+ only lets the app install packages after the user allows it. */
    private fun canInstall(app: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            app.packageManager.canRequestPackageInstalls()

    private fun openInstallPermission(app: Context) {
        runCatching {
            app.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${app.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun openBrowser(app: Context, url: String) {
        if (url.isBlank()) return
        runCatching {
            app.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
