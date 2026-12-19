package com.jyhklam.voi2tx.diagnostics

import java.io.File

/** One crash: the error types and the code lines it went through, newest first. Never the error's message. */
data class CrashRecord(val at: Long, val lines: List<String>)

/**
 * Keeps the last few crashes on the phone so the cause can be found. Android records that the app
 * crashed but not where. Only code locations are kept (class, method, file, line): error messages
 * can hold what the person said or typed, so they are never written.
 */
class CrashLog(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    fun record(error: Throwable) {
        runCatching {
            dir.mkdirs()
            File(dir, "${clock()}.txt").writeText((listOf(clock().toString()) + describe(error)).joinToString("\n"))
            dir.listFiles().orEmpty().filter { it.name.endsWith(".txt") }.sortedByDescending { it.nameWithoutExtension.toLongOrNull() ?: 0L }
                .drop(KEEP).forEach { it.delete() }
        }
    }

    fun recent(): List<CrashRecord> = dir.listFiles().orEmpty().filter { it.name.endsWith(".txt") }
        .mapNotNull { f -> runCatching { f.readLines() }.getOrNull()?.let { l -> l.firstOrNull()?.toLongOrNull()?.let { CrashRecord(it, l.drop(1)) } } }
        .sortedByDescending { it.at }.take(KEEP)

    /** Records the crash, then hands it on so Android closes the app as usual. */
    fun handler(next: Thread.UncaughtExceptionHandler?) = Thread.UncaughtExceptionHandler { thread, error ->
        record(error)
        next?.uncaughtException(thread, error)
    }

    fun install() { Thread.setDefaultUncaughtExceptionHandler(handler(Thread.getDefaultUncaughtExceptionHandler())) }

    companion object {
        private const val KEEP = 3
        private const val FRAMES = 25
        private val LINE = Regex("(caused by )?[A-Za-z0-9_.$]{1,200}|at [A-Za-z0-9_.$<>-]{1,250}\\([A-Za-z0-9_. ]{0,80}(:\\d+)?\\)")

        fun describe(error: Throwable): List<String> {
            val out = mutableListOf<String>()
            var e: Throwable? = error
            var depth = 0
            while (e != null && depth < 5) {
                out += (if (depth == 0) "" else "caused by ") + e.javaClass.name
                e.stackTrace.take(FRAMES).forEach { f -> out += "at ${f.className}.${f.methodName}(${f.fileName ?: "Unknown Source"}${if (f.lineNumber >= 0) ":${f.lineNumber}" else ""})" }
                e = e.cause.takeIf { it !== e }
                depth++
            }
            return out
        }

        /** In the report, a line that is not an error type or a code location is replaced. */
        fun clean(line: String): String = if (LINE.matches(line)) line else Redaction.REDACTED
    }
}
