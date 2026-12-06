package app.calorietracker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.calorietracker.core.ReleaseView
import app.calorietracker.core.offUserAgent
import app.calorietracker.core.readLatestRelease
import app.calorietracker.core.updateCheckUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from GitHub Releases. Only contacts GitHub, only if a repository is configured
 * (android/version.properties) and the user hasn't turned the check off. Android's installer asks the
 * user to confirm every install; the APK has the same signature, so the data stays.
 */
object Updater {
    /** The GitHub API URL to check, or null when this build has no update source. */
    val checkUrl: String? = updateCheckUrl(BuildConfig.UPDATE_REPO)

    val currentVersion: String = BuildConfig.VERSION_NAME

    /** The newer release, or null if this is the latest. Throws [NetException] or a core error. */
    suspend fun check(): ReleaseView? {
        val url = checkUrl ?: return null
        return readLatestRelease(httpGet(url), currentVersion)
    }

    /** Downloads the APK into the app's cache, reporting progress 0..1. Throws [NetException]. */
    suspend fun download(
        context: Context,
        release: ReleaseView,
        onProgress: (Float) -> Unit,
    ): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() } // old downloads
            val file = File(dir, "calorie-tracker-${release.version}.apk")
            val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", offUserAgent())
                if (conn.responseCode !in 200..299) throw NetException(offline = false)
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize.toLong()
                conn.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
                file
            } catch (e: IOException) {
                file.delete()
                throw NetException(offline = true)
            } finally {
                conn.disconnect()
            }
        }

    /** Android 8+ needs a one-time "allow installing from this app" switch in the system settings. */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Opens Android's installer for the downloaded APK. */
    fun install(
        context: Context,
        apk: File,
    ) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
