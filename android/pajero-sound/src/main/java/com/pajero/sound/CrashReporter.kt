package com.pajero.sound

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.pajero.sound.data.TrafficLog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Black box: any uncaught exception is written to app storage and to Download/PajeroSound-crash-*.txt,
 * then shown on the next start (with a "safe mode" that skips the com.syu.ms connection).
 */
object CrashReporter {
    private const val FILE = "last_crash.txt"
    @Volatile private var installed = false

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        TrafficLog.init(app)
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { TrafficLog.error("CRASH", "uncaught exception in thread ${t.name}", e); TrafficLog.flushNow() }
            runCatching { save(app, t, e) }
            prev?.uncaughtException(t, e)
        }
    }

    private fun save(ctx: Context, t: Thread, e: Throwable) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val ms = runCatching { ctx.packageManager.getPackageInfo("com.syu.ms", 0).versionName }.getOrNull()
        val text = buildString {
            append("Pajero Sound ${BuildConfigLite.version(ctx)} crash at ")
            append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.HARDWARE}), Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}\n")
            append("com.syu.ms: $ms\nThread: ${t.name}\n\n")
            append(sw.toString())
        }
        File(ctx.filesDir, FILE).writeText(text)
        runCatching { toDownloads(ctx, text) }
    }

    private fun toDownloads(ctx: Context, text: String) {
        val name = "PajeroSound-crash-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        if (Build.VERSION.SDK_INT >= 29 && runCatching {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)!!
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        }.isSuccess) return
        File(ctx.getExternalFilesDir(null), name).writeText(text)
    }

    fun pending(ctx: Context): String? = File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText()
    fun clear(ctx: Context) { File(ctx.filesDir, FILE).delete() }
}

object BuildConfigLite {
    fun version(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
}
