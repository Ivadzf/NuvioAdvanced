package com.nuvio.app.core.logging

import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal actual fun currentInAppLogTimestamp(): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

internal actual fun inAppLogPlatformLabel(): String =
    "Desktop ${System.getProperty("os.name").orEmpty()} ${System.getProperty("os.version").orEmpty()}".trim()

private const val MAX_LOG_FILE_BYTES = 1_000_000L
private const val FLUSH_EVERY_LINES = 50

/** Arquivo do log em ~/.nuvio-advanced/logs, teto ~1 MB + rotacao. */
internal actual object InAppLogPersistence {
    private val logDir: File by lazy {
        File(System.getProperty("user.home").orEmpty(), ".nuvio-advanced/logs").apply { mkdirs() }
    }
    private var writer: BufferedWriter? = null
    private var linesSinceFlush = 0
    private var bytesSinceRotationCheck = 0L

    @Synchronized
    actual fun loadPreviousLines(): List<String> = runCatching {
        val lines = mutableListOf<String>()
        File(logDir, "app.log.1").takeIf { it.isFile }?.let { lines += it.readLines() }
        File(logDir, "app.log").takeIf { it.isFile }?.let { lines += it.readLines() }
        lines
    }.getOrDefault(emptyList())

    @Synchronized
    actual fun append(line: String, flush: Boolean) {
        runCatching {
            val current = writer ?: openWriter().also { writer = it }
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
                rotateIfNeeded()
            }
        }
    }

    @Synchronized
    actual fun clear() {
        runCatching {
            writer?.close()
            writer = null
            linesSinceFlush = 0
            File(logDir, "app.log").delete()
            File(logDir, "app.log.1").delete()
        }
    }

    private fun openWriter(): BufferedWriter {
        val current = File(logDir, "app.log")
        if (current.isFile && current.length() >= MAX_LOG_FILE_BYTES) {
            val previous = File(logDir, "app.log.1")
            previous.delete()
            current.renameTo(previous)
        }
        return BufferedWriter(FileWriter(current, true))
    }

    private fun rotateIfNeeded() {
        val current = File(logDir, "app.log")
        if (!current.isFile || current.length() < MAX_LOG_FILE_BYTES) return
        writer?.flush()
        writer?.close()
        writer = null
        val previous = File(logDir, "app.log.1")
        previous.delete()
        current.renameTo(previous)
    }
}

private var crashHandlerInstalled = false

internal actual fun installInAppCrashHandler() {
    if (crashHandlerInstalled) return
    crashHandlerInstalled = true
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching { InAppLogger.logCrash(thread.name, throwable) }
        previous?.uncaughtException(thread, throwable)
    }
}
