package com.adriano.lumemusic.platform

import android.content.Context
import android.os.Build
import com.adriano.lumemusic.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registro do último erro fatal: grava data, versão, aparelho e stack trace em filesDir/last_crash.txt
 * e entrega o erro ao tratador padrão (o app fecha como sempre, mas o relatório fica guardado para os Ajustes).
 */
object CrashReporter {
    private const val FILE_NAME = "last_crash.txt"
    private const val MAX_CHARS = 20_000
    @Volatile private var dir: File? = null

    fun install(ctx: Context) {
        dir = ctx.applicationContext.filesDir
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { write(thread, error) } catch (_: Throwable) {}
            if (previous != null) previous.uncaughtException(thread, error)
            else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
    }

    private fun file(): File? = dir?.let { File(it, FILE_NAME) }

    fun report(thread: Thread, error: Throwable): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val head = buildString {
            appendLine("Lume Music ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Data: $date")
            appendLine("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name}")
            appendLine()
        }
        return (head + sw.toString()).take(MAX_CHARS)
    }

    private fun write(thread: Thread, error: Throwable) {
        file()?.writeText(report(thread, error))
    }

    /** Texto do último erro, ou null se não houver. */
    fun lastCrash(ctx: Context): String? = try {
        File(ctx.applicationContext.filesDir, FILE_NAME).takeIf { it.exists() && it.length() > 0 }?.readText()
    } catch (_: Throwable) { null }

    fun clear(ctx: Context) {
        try { File(ctx.applicationContext.filesDir, FILE_NAME).delete() } catch (_: Throwable) {}
    }
}
