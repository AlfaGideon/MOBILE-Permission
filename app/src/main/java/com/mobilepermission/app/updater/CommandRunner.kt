package com.mobilepermission.app.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Исполнение команд, меняющих разрешения.
 *
 * Три источника привилегий:
 *  1. **Shizuku** — shell-доступ (uid 2000) БЕЗ root. Банковские приложения
 *     не считают это root-доступом, поэтому приложение остаётся «чистым».
 *  2. **root** (`su`) — если устройство рутовано.
 *  3. Ничего — тогда показываем готовую команду для ручного ввода через ADB.
 */
object CommandRunner {

    private const val TAG = "MOBILE-Permission"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** Код запроса разрешения Shizuku — по нему приходит результат. */
    const val REQUEST_CODE_SHIZUKU = 4210

    data class Result(
        val ok: Boolean,
        val output: String,
        val source: String
    )

    /** Shizuku установлен как обычное приложение. */
    fun isShizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null
    } catch (e: Throwable) {
        false
    }

    /** Сервер Shizuku запущен (binder получен). */
    fun isShizukuRunning(): Boolean = try {
        rikka.shizuku.Shizuku.pingBinder()
    } catch (e: Throwable) {
        false
    }

    /** Shizuku запущен, и наше приложение получило от него разрешение. */
    fun shizukuReady(): Boolean = try {
        rikka.shizuku.Shizuku.pingBinder() &&
            rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    /**
     * UID, под которым выполняются команды Shizuku.
     * 2000 — обычный shell (как у ADB), 0 — root.
     */
    fun shizukuUid(): Int = try {
        if (rikka.shizuku.Shizuku.pingBinder()) rikka.shizuku.Shizuku.getUid() else -1
    } catch (e: Throwable) {
        -1
    }

    fun isRootAvailable(): Boolean = try {
        val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
        process.waitFor(5, TimeUnit.SECONDS)
        process.exitValue() == 0
    } catch (e: Throwable) {
        false
    }

    private var permissionListener: rikka.shizuku.Shizuku.OnRequestPermissionResultListener? = null

    /**
     * Официальный запрос разрешения Shizuku.
     * Диалог показывает сам Shizuku, результат приходит в callback (main-поток).
     */
    fun requestShizukuPermission(onResult: (Boolean) -> Unit) {
        if (!isShizukuRunning()) {
            onResult(false)
            return
        }
        try {
            permissionListener?.let {
                rikka.shizuku.Shizuku.removeRequestPermissionResultListener(it)
            }
            val listener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { requestCode, result ->
                if (requestCode == REQUEST_CODE_SHIZUKU) {
                    permissionListener?.let {
                        rikka.shizuku.Shizuku.removeRequestPermissionResultListener(it)
                    }
                    permissionListener = null
                    onResult(result == PackageManager.PERMISSION_GRANTED)
                }
            }
            permissionListener = listener
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(listener)
            rikka.shizuku.Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        } catch (e: Throwable) {
            Log.w(TAG, "Не удалось запросить разрешение Shizuku", e)
            permissionListener = null
            onResult(false)
        }
    }

    /** Открывает приложение Shizuku. */
    fun openShizuku(context: Context): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                ?: Intent("rikka.shizuku.manager.action.launch")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Выполняет команду там, где это возможно.
     * Сначала пробуем Shizuku, затем root. Если оба недоступны — возвращаем
     * понятный ответ с командой для ручного выполнения через ADB.
     */
    suspend fun run(context: Context, command: String): Result = withContext(Dispatchers.IO) {
        if (shizukuReady()) {
            val res = runViaShizuku(command)
            if (res != null) return@withContext res.copy(source = "Shizuku")
        }
        if (isRootAvailable()) {
            val res = runViaRoot(command)
            if (res != null) return@withContext res.copy(source = "root")
        }
        Result(
            ok = false,
            output = "Нет привилегий для выполнения команды.\n" +
                "Включите Shizuku (без root) или выполните вручную через ADB:\n$command",
            source = "нет привилегий"
        )
    }

    private fun runViaShizuku(command: String): Result? {
        return try {
            val binder = rikka.shizuku.Shizuku.getBinder()
                ?: return null
            val service = moe.shizuku.server.IShizukuService.Stub.asInterface(binder)
            val remoteProcess = service.newProcess(arrayOf("sh", "-c", command), null, null)

            val out = StringBuilder()
            val err = StringBuilder()
            // В IRemoteProcess getInputStream() — это stdout процесса,
            // getErrorStream() — stderr (так же, как в java.lang.Process).
            val outThread = Thread {
                try {
                    remoteProcess.getInputStream().use { pfd ->
                        BufferedReader(InputStreamReader(ParcelFileDescriptor.AutoCloseInputStream(pfd)))
                            .forEachLine { out.append(it).append('\n') }
                    }
                } catch (e: Throwable) {
                    /* поток закрыт */
                }
            }
            val errThread = Thread {
                try {
                    remoteProcess.getErrorStream().use { pfd ->
                        BufferedReader(InputStreamReader(ParcelFileDescriptor.AutoCloseInputStream(pfd)))
                            .forEachLine { err.append(it).append('\n') }
                    }
                } catch (e: Throwable) {
                    /* поток закрыт */
                }
            }
            outThread.isDaemon = true
            errThread.isDaemon = true
            outThread.start()
            errThread.start()

            val finished = remoteProcess.waitForTimeout(15, "SECONDS")
            val exitCode = if (finished) remoteProcess.exitValue() else -1
            outThread.join(1500)
            errThread.join(1500)

            val text = (out.toString() + err.toString()).trim()
            Result(
                ok = exitCode == 0,
                output = if (text.isEmpty()) "Код возврата: $exitCode" else text,
                source = "Shizuku"
            )
        } catch (e: Throwable) {
            Log.w(TAG, "Shizuku не выполнил команду", e)
            null
        }
    }

    private fun runViaRoot(command: String): Result? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val out = process.inputStream.bufferedReader().use { it.readText() }
            val err = process.errorStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            val text = (out + err).trim()
            Result(
                ok = exitCode == 0,
                output = if (text.isEmpty()) "Код возврата: $exitCode" else text,
                source = "root"
            )
        } catch (e: Throwable) {
            Log.w(TAG, "root не выполнил команду", e)
            null
        }
    }
}
