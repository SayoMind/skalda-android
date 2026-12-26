package com.skalda.core.model

import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Lightweight, thread-safe ring-buffer diagnostic logger with bounded local file rotation.
 * Records only non-PII technical telemetry (`SkaldaP2P`, `SkaldaInk`, ML Kit model lifecycle,
 * DataStore recovery, and error summaries) — never note text, passwords, PINs, or private keys.
 */
object SkaldaDiagnosticsLog {
    private const val MAX_IN_MEMORY_LINES = 1_200
    private const val MAX_FILE_BYTES = 256 * 1024
    private const val TRIM_TARGET_BYTES = 128 * 1024

    private val timeFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC)
    private val gate = Any()
    private val ring = ArrayDeque<String>(MAX_IN_MEMORY_LINES)

    @Volatile
    private var logFile: File? = null

    fun configureFile(file: File) {
        synchronized(gate) {
            logFile = file
            runCatching {
                file.parentFile?.mkdirs()
                if (file.exists() && file.isFile) {
                    val existing = file.readLines(Charsets.UTF_8)
                    val tail = if (existing.size > MAX_IN_MEMORY_LINES) {
                        existing.takeLast(MAX_IN_MEMORY_LINES)
                    } else {
                        existing
                    }
                    if (ring.isEmpty()) {
                        tail.forEach { ring.addLast(it) }
                    }
                }
            }
        }
    }

    fun i(tag: String, message: String) = append("I", tag, message, null)

    fun w(tag: String, message: String, error: Throwable? = null) = append("W", tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = append("E", tag, message, error)

    private fun append(level: String, tag: String, message: String, error: Throwable?) {
        val ts = timeFmt.format(Instant.now())
        val safeMsg = sanitize(message)
        val errPart = if (error != null) {
            val errMsg = sanitize(error.message.orEmpty())
            if (errMsg.isNotEmpty()) " [${error.javaClass.simpleName}: $errMsg]"
            else " [${error.javaClass.simpleName}]"
        } else {
            ""
        }
        val line = "$ts $level/$tag: $safeMsg$errPart"
        synchronized(gate) {
            while (ring.size >= MAX_IN_MEMORY_LINES) {
                ring.removeFirst()
            }
            ring.addLast(line)
            val file = logFile
            if (file != null) {
                runCatching {
                    file.parentFile?.mkdirs()
                    file.appendText(line + "\n", Charsets.UTF_8)
                    if (file.length() > MAX_FILE_BYTES) {
                        trimFileLocked(file)
                    }
                }
            }
        }
    }

    private fun trimFileLocked(file: File) {
        val allBytes = file.readBytes()
        if (allBytes.size <= TRIM_TARGET_BYTES) return
        var start = allBytes.size - TRIM_TARGET_BYTES
        while (start < allBytes.size && allBytes[start] != '\n'.code.toByte()) {
            start++
        }
        if (start < allBytes.size) start++
        val slice = if (start < allBytes.size) allBytes.copyOfRange(start, allBytes.size) else ByteArray(0)
        file.writeBytes(slice)
    }

    fun recentLines(): List<String> = synchronized(gate) { ring.toList() }

    fun exportReport(appVersion: String, androidVersion: String = ""): String {
        val snapshot = recentLines()
        val sb = StringBuilder(snapshot.size * 96 + 256)
        sb.appendLine("# Skalda Diagnostics Log (no personal note content or secrets)")
        sb.appendLine("Generated UTC: ${Instant.now()}")
        if (appVersion.isNotBlank()) sb.appendLine("App Version: $appVersion")
        if (androidVersion.isNotBlank()) sb.appendLine("Platform: $androidVersion")
        sb.appendLine("Entries: ${snapshot.size}")
        sb.appendLine("---")
        for (line in snapshot) {
            sb.appendLine(line)
        }
        return sb.toString()
    }

    internal fun sanitize(raw: String): String {
        return raw
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""), "<redacted-email>")
            .replace(Regex("""(?i)(password|passwd|secret|token|pinHash|privateSeed)\s*[:=]\s*\S+"""), "$1=<redacted>")
            .take(400)
    }

    fun clearForTests() {
        synchronized(gate) {
            ring.clear()
            logFile = null
        }
    }
}
