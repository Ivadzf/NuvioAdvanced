package com.nuvio.app.core.logging

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSLocale
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.UIKit.UIDevice

internal actual fun currentInAppLogTimestamp(): String {
    val formatter = NSDateFormatter()
    formatter.locale = NSLocale(localeIdentifier = "en_US_POSIX")
    formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
    return formatter.stringFromDate(NSDate())
}

internal actual fun inAppLogPlatformLabel(): String {
    val device = UIDevice.currentDevice
    return "${device.systemName} ${device.systemVersion} ${device.model}".trim()
}

private const val MAX_LOG_CHARS = 1_000_000
private const val TRIM_TO_CHARS = 500_000
private const val FLUSH_EVERY_LINES = 50

/**
 * Arquivo do log em Library/Application Support, teto ~1 MB (corta a
 * cauda antiga). Escrita agrupada; warn/error gravam na hora.
 */
@OptIn(ExperimentalForeignApi::class)
internal actual object InAppLogPersistence {
    private val logDir = "${NSHomeDirectory()}/Library/Application Support/NuvioAdvanced/logs"
    private val logPath = "$logDir/app.log"
    private var buffer: StringBuilder? = null
    private var linesSinceFlush = 0

    actual fun loadPreviousLines(): List<String> =
        ensureBuffer().toString().lines()

    actual fun append(line: String, flush: Boolean) {
        runCatching {
            val current = ensureBuffer()
            current.append(line)
            current.append('\n')
            if (current.length > MAX_LOG_CHARS) {
                val tail = current.substring(current.length - TRIM_TO_CHARS)
                val trimmed = tail.substringAfter('\n', tail)
                buffer = StringBuilder(trimmed)
            }
            linesSinceFlush++
            if (flush || linesSinceFlush >= FLUSH_EVERY_LINES) {
                writeBuffer()
                linesSinceFlush = 0
            }
        }
    }

    actual fun clear() {
        runCatching {
            buffer = StringBuilder()
            linesSinceFlush = 0
            NSFileManager.defaultManager.removeItemAtPath(logPath, null)
        }
    }

    private fun ensureBuffer(): StringBuilder {
        buffer?.let { return it }
        val existing = runCatching {
            NSString.stringWithContentsOfFile(logPath, NSUTF8StringEncoding, null)
        }.getOrNull().orEmpty()
        return StringBuilder(existing).also { buffer = it }
    }

    private fun writeBuffer() {
        val content = buffer?.toString() ?: return
        NSFileManager.defaultManager.createDirectoryAtPath(logDir, true, null, null)
        NSString.create(string = content).writeToFile(logPath, true, NSUTF8StringEncoding, null)
    }
}

/**
 * Sem handler de crash proprio no iOS (NSSetUncaughtExceptionHandler nao
 * captura excecao Kotlin com seguranca); warn/error com flush e a sessao
 * anterior no arquivo cobrem o diagnostico.
 */
internal actual fun installInAppCrashHandler() = Unit
