package com.nuvio.app.core.logging

import android.content.Context
import android.os.Build
import android.os.Process
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal actual fun currentInAppLogTimestamp(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

internal actual fun inAppLogPlatformLabel(): String =
    "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) " +
        "${Build.MANUFACTURER} ${Build.MODEL}".trim()

private const val MAX_LOG_FILE_BYTES = 1_000_000L
private const val FLUSH_EVERY_LINES = 50

/**
 * Arquivo do log: filesDir/logs/app.log (+ app.log.1 na rotacao), teto
 * de ~1 MB por arquivo. Append agrupado; warn/error/crash gravam na
 * hora. Fica no aparelho — nada sobe sozinho.
 */
internal actual object InAppLogPersistence {
    @Volatile
    private var logDir: File? = null
    private var writer: BufferedWriter? = null
    private var linesSinceFlush = 0
    private var bytesSinceRotationCheck = 0L

    fun initialize(context: Context) {
        if (logDir != null) return
        logDir = File(context.filesDir, "logs").apply { mkdirs() }
    }

    @Synchronized
    actual fun loadPreviousLines(): List<String> {
        val dir = logDir ?: return emptyList()
        return runCatching {
            val lines = mutableListOf<String>()
            File(dir, "app.log.1").takeIf { it.isFile }?.let { lines += it.readLines() }
            File(dir, "app.log").takeIf { it.isFile }?.let { lines += it.readLines() }
            lines
        }.getOrDefault(emptyList())
    }

    @Synchronized
    actual fun append(line: String, flush: Boolean) {
        val dir = logDir ?: return
        runCatching {
            val current = writer ?: openWriter(dir).also { writer = it }
            current.append(line)
            current.newLine()
            linesSinceFlush++
            bytesSinceRotationCheck += line.length + 1L
            if (flush || linesSinceFlush >= FLUSH_EVERY_LINES) {
                current.flush()
                linesSinceFlush = 0
            }
            if (bytesSinceRotationCheck >= MAX_LOG_FILE_BYTES / 4) {
                bytesSinceRotationCheck = 0
                rotateIfNeeded(dir)
            }
        }
    }

    @Synchronized
    actual fun clear() {
        val dir = logDir ?: return
        runCatching {
            writer?.close()
            writer = null
            linesSinceFlush = 0
            File(dir, "app.log").delete()
            File(dir, "app.log.1").delete()
        }
    }

    private fun openWriter(dir: File): BufferedWriter {
        val current = File(dir, "app.log")
        if (current.isFile && current.length() >= MAX_LOG_FILE_BYTES) {
            val previous = File(dir, "app.log.1")
            previous.delete()
            current.renameTo(previous)
        }
        return BufferedWriter(FileWriter(current, true))
    }

    private fun rotateIfNeeded(dir: File) {
        val current = File(dir, "app.log")
        if (!current.isFile || current.length() < MAX_LOG_FILE_BYTES) return
        writer?.flush()
        writer?.close()
        writer = null
        val previous = File(dir, "app.log.1")
        previous.delete()
        current.renameTo(previous)
        // writer fica null: o proximo append reabre o arquivo novo.
    }
}

private var crashHandlerInstalled = false

internal actual fun installInAppCrashHandler() {
    if (crashHandlerInstalled) return
    crashHandlerInstalled = true
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        // Grava o crash (stack completo, flush imediato: nivel Error)
        // numa thread separada com teto de espera: se o lock do log
        // estiver preso por outra thread, o processo ainda morre pelo
        // handler original em vez de ficar pendurado sem log nem fim.
        val writer = Thread {
            runCatching { InAppLogger.logCrash(thread.name, throwable) }
        }
        writer.start()
        runCatching { writer.join(3_000) }
        // O handler original (sistema/Sentry) continua encerrando o processo.
        if (previous != null) {
            previous.uncaughtException(thread, throwable)
        } else {
            Process.killProcess(Process.myPid())
        }
    }
}

/** Entrada cedo no Android: Application.onCreate, antes de qualquer tela. */
object InAppLogPlatform {
    fun initialize(context: Context) {
        InAppLogPersistence.initialize(context.applicationContext)
        InAppLogger.initializeSession()
    }
}
