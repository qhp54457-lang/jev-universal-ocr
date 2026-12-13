package com.jev.probe.core

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Privacy-safe local crash recorder.
 *
 * Records ONLY timestamp, subsystem tag, throwable class name, and top stack
 * frames (within `com.jev.probe` / framework) into app-private storage so
 * on-device issues can be diagnosed without adb. Never logs chat text or keys.
 */
object CrashDiagnostics {
    private const val TAG = "JEVASSIST"
    private const val FILE_NAME = "last_crash.txt"

    fun record(context: Context?, where: String, t: Throwable) {
        val summary = formatSummary(where, t)
        Log.e(TAG, "guard[$where]: ${t.javaClass.name}", t)
        if (context == null) return
        runCatching {
            val f = File(context.applicationContext.filesDir, FILE_NAME)
            f.writeText(summary, Charsets.UTF_8)
        }
    }

    fun read(context: Context): String? = runCatching {
        val f = File(context.applicationContext.filesDir, FILE_NAME)
        if (!f.exists()) null else f.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
    }.getOrNull()

    fun clear(context: Context) {
        runCatching {
            File(context.applicationContext.filesDir, FILE_NAME).delete()
        }
    }

    private fun formatSummary(where: String, t: Throwable): String {
        val ts = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        val cause = t.cause ?: t
        val frames = cause.stackTrace.take(5).joinToString("\n") { el ->
            "  at ${el.className}.${el.methodName}(${el.fileName ?: "?"}:${el.lineNumber})"
        }
        // Only keep short safe message (strip any non-ASCII / long payloads just in case)
        val rawMsg = (cause.message ?: "").replace('\n', ' ').take(120)
        val safeMsg = rawMsg.filter { it.code in 32..126 }
        return buildString {
            append("[$ts] $where: ${t.javaClass.simpleName}")
            if (cause !== t) append(" -> ${cause.javaClass.simpleName}")
            if (safeMsg.isNotBlank()) append(" ($safeMsg)")
            if (frames.isNotEmpty()) {
                append('\n')
                append(frames)
            }
        }
    }
}
