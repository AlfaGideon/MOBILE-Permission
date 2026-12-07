package com.mobilepermission.app.updater

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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

    private const val APK_MIME = "application/vnd.android.package-archive"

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

    /**
     * Результат запуска установки.
     * @param ok установщик системы был открыт
     * @param message что произошло — показывается пользователю
     */
    data class InstallResult(val ok: Boolean, val message: String)

    /**
     * Открывает системный установщик на скачанном APK.
     *
     * Раньше здесь был fallback на страницу GitHub: при любой ошибке
     * пользователя выбрасывало в браузер, и установка «не происходила».
     * Теперь ошибку показываем в приложении и пробуем несколько способов
     * открыть установщик, но в браузер не уходим.
     */
    fun installApk(context: Context, apkFile: File): InstallResult {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            return InstallResult(false, "Файл не найден или пуст: ${apkFile.absolutePath}")
        }
        // Без разрешения «Установка неизвестных приложений» система
        // установщик не покажет — сразу ведём в нужный экран настроек.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (e: Exception) {
                // экран настроек недоступен — сообщим об этом в тексте
            }
            return InstallResult(
                false,
                "Нет разрешения «Установка неизвестных приложений». Включите его в открывшемся экране " +
                    "и нажмите «Скачать и установить» ещё раз."
            )
        }

        val uri: Uri = try {
            FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                apkFile
            )
        } catch (e: Exception) {
            return InstallResult(false, "Не удалось подготовить файл для установки: ${e.message}")
        }

        val attempts = listOf(
            Intent(Intent.ACTION_VIEW),
            Intent(Intent.ACTION_INSTALL_PACKAGE)
        )

        var lastError: String? = null
        for (base in attempts) {
            try {
                val intent = Intent(base).apply {
                    setDataAndType(uri, APK_MIME)
                    // ClipData нужен, чтобы право на чтение файла передалось
                    // установщику на всех версиях Android.
                    clipData = ClipData.newRawUri("MOBILE Permission", uri)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
                return InstallResult(true, "Открыт системный установщик")
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        return InstallResult(
            false,
            "Системный установщик не открылся: $lastError. " +
                "Проверьте, что приложению разрешено «Установка неизвестных приложений»."
        )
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
