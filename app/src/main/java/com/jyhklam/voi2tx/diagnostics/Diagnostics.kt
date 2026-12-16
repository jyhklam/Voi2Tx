package com.jyhklam.voi2tx.diagnostics

import com.jyhklam.voi2tx.data.StorageRoot
import com.jyhklam.voi2tx.data.StorageRoots
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The optional collection categories (R16). Each has its own folder and switch; all start off. */
enum class DiagCategory(val root: StorageRoot, val folder: String) {
    PERFORMANCE(StorageRoot.PERFORMANCE, "application"),
    LOGGING(StorageRoot.LOGS, "application"),
    USAGE(StorageRoot.ANALYTICS, "local-usage"),
    TECHNICAL(StorageRoot.TELEMETRY, "local-technical"),
}

enum class LogLevel { ERROR, WARN, INFO, DEBUG, VERBOSE }

/** What is switched on. Everything is off unless the person turns it on. */
data class DiagSettings(
    val master: Boolean = false,
    val categories: Set<DiagCategory> = emptySet(),
    val level: LogLevel = LogLevel.WARN,
) {
    fun allows(c: DiagCategory) = master && c in categories
}

/** Where instrumented code reports to. [Off] does nothing at all, so nothing is written while switched off. */
interface DiagnosticsSink {
    fun metric(area: String, name: String, value: Double, unit: String, attrs: Map<String, Any?> = emptyMap())
    fun log(level: LogLevel, area: String, event: String, attrs: Map<String, Any?> = emptyMap())
    fun usage(event: String)
    fun technical(event: String, attrs: Map<String, Any?> = emptyMap())

    object Off : DiagnosticsSink {
        override fun metric(area: String, name: String, value: Double, unit: String, attrs: Map<String, Any?>) {}
        override fun log(level: LogLevel, area: String, event: String, attrs: Map<String, Any?>) {}
        override fun usage(event: String) {}
        override fun technical(event: String, attrs: Map<String, Any?>) {}
    }
}

/** The process-wide sink. Off until the app installs [Diagnostics]; tests can install their own. */
object Monitor : DiagnosticsSink {
    @Volatile
    var sink: DiagnosticsSink = DiagnosticsSink.Off

    override fun metric(area: String, name: String, value: Double, unit: String, attrs: Map<String, Any?>) =
        runCatching { sink.metric(area, name, value, unit, attrs) }.let { }

    override fun log(level: LogLevel, area: String, event: String, attrs: Map<String, Any?>) =
        runCatching { sink.log(level, area, event, attrs) }.let { }

    override fun usage(event: String) = runCatching { sink.usage(event) }.let { }

    override fun technical(event: String, attrs: Map<String, Any?>) = runCatching { sink.technical(event, attrs) }.let { }

    /** Times [block] and reports it as a performance metric in milliseconds. */
    inline fun <T> timed(area: String, name: String, attrs: Map<String, Any?> = emptyMap(), block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            metric(area, name, (System.nanoTime() - start) / 1e6, "ms", attrs)
        }
    }
}

/**
 * Local-only diagnostics (R16, Database spec §6). Writes JSON lines into the category's own folder,
 * only while the master switch and that category are on. Every value passes [Redaction]: only numbers,
 * booleans and short identifier-like tokens are kept, so transcripts, note text, prompts, places and
 * keys cannot be recorded. Folders are capped (logs 20 MB; performance 7 days and 50 MB). Nothing is
 * ever sent anywhere.
 */
class Diagnostics(
    private val roots: StorageRoots,
    private val settings: () -> DiagSettings,
    private val clock: () -> Long = System::currentTimeMillis,
) : DiagnosticsSink {
    private var writes = 0

    override fun metric(area: String, name: String, value: Double, unit: String, attrs: Map<String, Any?>) {
        if (!settings().allows(DiagCategory.PERFORMANCE)) return
        write(DiagCategory.PERFORMANCE, JSONObject().put("area", Redaction.token(area)).put("metric", Redaction.token(name)).put("value", value).put("unit", Redaction.token(unit)), attrs)
    }

    override fun log(level: LogLevel, area: String, event: String, attrs: Map<String, Any?>) {
        val s = settings()
        if (!s.allows(DiagCategory.LOGGING) || level > s.level) return
        write(DiagCategory.LOGGING, JSONObject().put("level", level.name).put("area", Redaction.token(area)).put("event", Redaction.token(event)), attrs)
    }

    override fun usage(event: String) {
        if (!settings().allows(DiagCategory.USAGE)) return
        write(DiagCategory.USAGE, JSONObject().put("event", Redaction.token(event)), emptyMap())
    }

    override fun technical(event: String, attrs: Map<String, Any?>) {
        if (!settings().allows(DiagCategory.TECHNICAL)) return
        write(DiagCategory.TECHNICAL, JSONObject().put("event", Redaction.token(event)), attrs)
    }

    fun dir(c: DiagCategory): File = File(roots.dir(c.root), c.folder)

    /** Benchmarks the person chose to save. Kept apart from collected data, and cleared with it. */
    fun benchmarkDir(): File = File(roots.dir(StorageRoot.PERFORMANCE), "benchmarks")

    /** Bytes held per category. */
    fun sizes(): Map<DiagCategory, Long> = DiagCategory.entries.associateWith { c -> dir(c).walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    /** Deletes what a category (or every category) has collected. Operational records (jobs, history) are not touched. */
    @Synchronized
    fun clear(c: DiagCategory? = null) {
        (if (c == null) DiagCategory.entries else listOf(c)).forEach { dir(it).listFiles().orEmpty().forEach { f -> f.deleteRecursively() } }
        if (c == null || c == DiagCategory.PERFORMANCE) benchmarkDir().deleteRecursively()
    }

    /** The collected lines of the enabled-or-not categories, for the diagnostics report. Already redacted when written. */
    fun lines(c: DiagCategory, limit: Int = 5_000): List<String> =
        dir(c).listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.flatMap { it.readLines() }.takeLast(limit)

    @Synchronized
    private fun write(c: DiagCategory, base: JSONObject, attrs: Map<String, Any?>) {
        val now = clock()
        base.put("t", now)
        if (attrs.isNotEmpty()) base.put("attrs", Redaction.attrs(attrs))
        val folder = dir(c).also { it.mkdirs() }
        val day = DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(now).atOffset(ZoneOffset.UTC))
        File(folder, "$day.jsonl").appendText(base.toString() + "\n")
        if (++writes % ENFORCE_EVERY == 1) enforceCaps(now)
    }

    /** Keeps each folder within its cap by deleting its oldest daily files. */
    @Synchronized
    fun enforceCaps(now: Long = clock()) {
        DiagCategory.entries.forEach { c ->
            val files = dir(c).listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.toMutableList()
            if (c == DiagCategory.PERFORMANCE) {
                val cutoff = DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(now - PERFORMANCE_DAYS * DAY).atOffset(ZoneOffset.UTC))
                files.filter { it.name < cutoff }.forEach { it.delete(); files.remove(it) }
            }
            val cap = if (c == DiagCategory.PERFORMANCE) PERFORMANCE_CAP else LOG_CAP
            var total = files.sumOf { it.length() }
            while (total > cap && files.size > 1) {
                val oldest = files.removeAt(0)
                total -= oldest.length()
                oldest.delete()
            }
            // A single day's file over the cap is cut to its newest half.
            files.singleOrNull()?.takeIf { it.length() > cap }?.let { f ->
                val lines = f.readLines()
                f.writeText(lines.takeLast(lines.size / 2).joinToString("\n", postfix = "\n"))
            }
        }
    }

    companion object {
        const val LOG_CAP = 20L * 1024 * 1024
        const val PERFORMANCE_CAP = 50L * 1024 * 1024
        const val PERFORMANCE_DAYS = 7L
        private const val DAY = 24L * 60 * 60 * 1000
        private const val ENFORCE_EVERY = 200
    }
}

/** Keeps only values that cannot carry personal content. Applied to every value, always. */
object Redaction {
    private val TOKEN = Regex("[A-Za-z0-9_.:@/+-]{1,64}")
    const val REDACTED = "[redacted]"

    /** Identifier-like text (model IDs, error categories, enum names) passes; anything else is replaced. */
    fun token(value: String): String = if (TOKEN.matches(value) && !looksLikeSecret(value)) value else REDACTED

    fun attrs(attrs: Map<String, Any?>): JSONObject {
        val out = JSONObject()
        attrs.forEach { (k, v) ->
            val key = token(k)
            when (v) {
                null -> out.put(key, JSONObject.NULL)
                is Boolean -> out.put(key, v)
                is Int, is Long -> out.put(key, (v as Number).toLong())
                is Float, is Double -> out.put(key, (v as Number).toDouble())
                is Enum<*> -> out.put(key, v.name)
                is String -> out.put(key, token(v))
                else -> out.put(key, REDACTED)
            }
        }
        return out
    }

    /** Long runs of letters and digits look like API keys; they are never kept, even if they fit the token shape. */
    private fun looksLikeSecret(value: String): Boolean =
        value.length >= 24 && value.count { it.isLetterOrDigit() } >= 20 && value.any { it.isDigit() } && value.any { it.isLetter() } && !value.contains('@')
}
