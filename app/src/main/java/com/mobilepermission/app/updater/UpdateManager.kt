package com.mobilepermission.app.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.mobilepermission.app.BuildConfig
import com.mobilepermission.app.data.OtaRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * OTA-обновление по воздуху с GitHub Releases.
 * С момента первой версии (1.0.0) приложение при запуске проверяет
 * https://api.github.com/repos/AlfaGideon/MOBILE-Permission/releases/latest
 * и предлагает скачать APK прямо в приложении.
 */
object UpdateManager {

    private const val RELEASES_LATEST_URL =
        "https://api.github.com/repos/AlfaGideon/MOBILE-Permission/releases/latest"
    private const val RELEASES_PAGE_URL =
        "https://github.com/AlfaGideon/MOBILE-Permission/releases"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()

    suspend fun checkForUpdate(): OtaRelease? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(RELEASES_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MOBILE-Permission-OTA")
                .build()
            val response = client.newCall(request).execute()
            if (!response.isSuccessful) return@withContext null
            val body = response.body?.string() ?: return@withContext null
            val json: JsonObject = gson.fromJson(body, JsonObject::class.java)
            val tag = json.get("tag_name")?.asString ?: ""
            val name = json.get("name")?.asString ?: tag
            val releaseBody = json.get("body")?.asString ?: ""
            val publishedAt = json.get("published_at")?.asString ?: ""
            var apkUrl: String? = null
            val assets = json.getAsJsonArray("assets")
            if (assets != null) {
                for (asset in assets) {
                    val a = asset.asJsonObject
                    val assetName = a.get("name")?.asString ?: ""
                    if (assetName.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.get("browser_download_url")?.asString
                        break
                    }
                }
            }
            if (apkUrl == null) return@withContext null
            val latestVersion = tag.removePrefix("v").trim()
            val currentVersion = BuildConfig.VERSION_NAME
            if (isNewer(latestVersion, currentVersion)) {
                OtaRelease(tag, name, releaseBody, apkUrl, publishedAt)
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    fun isNewer(latest: String, current: String): Boolean {
        val l = latest.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val c = current.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        for (i in 0 until maxOf(l.size, c.size)) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv > cv) return true
            if (lv < cv) return false
        }
        return false
    }

    suspend fun downloadApk(context: Context, url: String, onProgress: (Int) -> Unit): File? =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url).build()
                val response = client.newCall(request).execute()
                if (!response.isSuccessful) return@withContext null
                val body = response.body ?: return@withContext null
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                val fileName = "MOBILE-Permission-update.apk"
                val outFile = File(dir, fileName)
                val total = body.contentLength()
                var downloaded = 0L
                body.byteStream().use { input ->
                    outFile.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (total > 0) {
                                onProgress(((downloaded * 100) / total).toInt())
                            }
                        }
                    }
                }
                outFile
            } catch (e: Exception) {
                null
            }
        }

    fun installApk(context: Context, apkFile: File) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            // fallback: открыть страницу релизов
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE_URL)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun openReleasesPage(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun canRequestInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
    }
}
