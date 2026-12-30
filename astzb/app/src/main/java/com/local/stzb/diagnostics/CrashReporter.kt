package com.local.stzb.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.myapplication.BuildConfig
import com.local.stzb.StzbApplication
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Phone-side diagnostics.
 *
 * A capture crash is invisible from the outside: there is no adb, no logcat, no terminal on the
 * phone, and a native abort leaves no Java stack at all. Two small habits fix that:
 *
 *  * [mark] appends one line to a journal that is flushed before each risky step, so after a hard
 *    abort the last line still says how far we got;
 *  * [install] persists uncaught-exception traces instead of letting them vanish.
 *
 * [flush] uploads whatever is pending on the next start. The server keeps one text file per upload
 * (see stzb_server.clientlog), so no database work is involved on either side.
 */
object CrashReporter {
    private const val TAG = "StzbDiag"
    private const val DIR_NAME = "diag"
    private const val JOURNAL_LIMIT_BYTES = 96 * 1024

    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /** Persist uncaught exceptions, then let the default handler kill the process as usual. */
    @JvmStatic
    fun install(context: Context) {
        val application = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { writeCrash(application, thread, error) }
                .onFailure { Log.w(TAG, "记录崩溃失败：${it.message}") }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Record that we are about to do something that might kill the process. */
    @JvmStatic
    fun mark(context: Context, step: String) {
        val application = context.applicationContext
        append(application, "step $step")
    }

    /** Upload pending diagnostics. Safe to call on a background thread; no-op when offline. */
    @JvmStatic
    fun flush(context: Context) {
        val application = context.applicationContext as? StzbApplication ?: return
        val token = application.deviceTokenOrEmpty()
        if (token.isEmpty()) {
            Log.i(TAG, "flush: 无设备令牌，暂不上报")
            return
        }
        val directory = dir(application)
        val journalFile = File(directory, "journal.log")
        if (journalFile.exists() && journalFile.length() > 0) {
            val text = journalFile.readText()
            if (upload(application, token, "journal", text)) {
                journalFile.writeText("")
            }
        }
        directory.listFiles { file -> file.name.startsWith("crash-") }
            .orEmpty()
            .forEach { file ->
                val text = runCatching { file.readText() }.getOrNull()
                if (text != null && upload(application, token, "crash", text)) {
                    file.delete()
                }
            }
    }

    /** Upload an arbitrary diagnostics text (capture digest, migration report, ...). */
    @JvmStatic
    fun uploadText(context: Context, kind: String, text: String): Boolean {
        val application = context.applicationContext as? StzbApplication ?: return false
        val token = application.deviceTokenOrEmpty()
        if (token.isEmpty() || text.isBlank()) {
            Log.i(TAG, "uploadText: 跳过 kind=$kind (token=${token.isNotEmpty()}, bytes=${text.length})")
            return false
        }
        return upload(application, token, kind, text)
    }

    private fun upload(application: Context, token: String, kind: String, text: String): Boolean {
        val payload = buildString {
            append("{\"kind\":\"").append(kind).append("\",\"appVersion\":\"")
            append(BuildConfig.VERSION_NAME).append("\",\"device\":\"")
            append(escape(Build.MODEL)).append("\",\"body\":\"")
            append(escape(text)).append("\"}")
        }
        val request = Request.Builder()
            .url(StzbApplication.SERVER_BASE_URL + "/v1/client/log")
            .header("Authorization", "Bearer $token")
            .header("X-STZB-Device", Build.MODEL.orEmpty())
            .post(payload.toRequestBody(JSON))
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Log.i(TAG, "上报成功 kind=$kind bytes=${text.length}")
                    true
                } else {
                    Log.w(TAG, "上报被拒 kind=$kind status=${response.code}")
                    false
                }
            }
        }.onFailure { Log.w(TAG, "上报失败 kind=$kind ${it.message}") }
            .getOrDefault(false)
    }

    private fun writeCrash(application: Context, thread: Thread, error: Throwable) {
        val stack = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val text = buildString {
            append("time: ").append(timestamp()).append('\n')
            append("thread: ").append(thread.name).append('\n')
            append("device: ").append(Build.MODEL).append(" / Android ").append(Build.VERSION.RELEASE)
            append(" / ").append(Build.SUPPORTED_ABIS.joinToString(",")).append('\n')
            append("app: ").append(BuildConfig.VERSION_NAME).append('\n')
            append("-".repeat(60)).append('\n')
            append(stack)
        }
        val file = File(dir(application), "crash-${System.currentTimeMillis()}.txt")
        file.writeText(text, Charsets.UTF_8)
        append(application, "CRASH ${error.javaClass.name}: ${error.message}")
    }

    private fun append(application: Context, line: String) {
        val file = File(dir(application), "journal.log")
        synchronized(this) {
            runCatching {
                if (file.exists() && file.length() > JOURNAL_LIMIT_BYTES) {
                    // Keep the tail: the newest steps are the interesting ones.
                    val kept = file.readText().takeLast(JOURNAL_LIMIT_BYTES / 2)
                    file.writeText(kept, Charsets.UTF_8)
                }
                file.appendText("${timestamp()} $line\n", Charsets.UTF_8)
            }.onFailure { Log.w(TAG, "写日志失败：${it.message}") }
        }
    }

    private fun dir(application: Context): File =
        File(application.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun timestamp(): String = timeFormat.format(Date())

    private fun escape(text: String): String {
        val out = StringBuilder(text.length + 16)
        for (char in text) {
            when (char) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char < ' ') out.append(' ') else out.append(char)
            }
        }
        return out.toString()
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}
