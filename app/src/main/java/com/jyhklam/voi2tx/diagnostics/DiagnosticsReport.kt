package com.jyhklam.voi2tx.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream

/** Facts about the phone that say nothing about the person: Android level and processor type. */
data class DeviceFacts(val sdk: Int, val abis: List<String>, val appVersion: String)

/**
 * The diagnostics report the person can save and share (R16). It holds only what the switched-on
 * categories collected, the current settings, folder sizes and saved benchmarks. Every collected line
 * is parsed and sanitised again before it goes in, so a line that is not clean JSON is left out.
 */
class DiagnosticsReport(
    private val diagnostics: Diagnostics,
    private val settings: () -> DiagSettings,
    private val device: DeviceFacts,
    private val clock: () -> Long = System::currentTimeMillis,
    private val exits: () -> List<LastExit> = { emptyList() },
    private val crashes: () -> List<CrashRecord> = { emptyList() },
) {
    /** The last few crashes the app saved itself, newest first. */
    fun crashes(): List<CrashRecord> = runCatching(crashes).getOrDefault(emptyList())

    /** The last few times Android closed the app, newest first; empty when the phone keeps no record. */
    fun lastExits(): List<LastExit> = runCatching(exits).getOrDefault(emptyList())

    fun write(out: OutputStream, benchmarks: List<BenchResult> = emptyList()) {
        val s = settings()
        val json = JSONObject()
            .put("format", "voi2tx-diagnostics").put("formatVersion", 1)
            .put("createdAt", clock())
            .put("appVersion", Redaction.token(device.appVersion))
            .put("androidSdk", device.sdk)
            .put("abis", JSONArray(device.abis.map(Redaction::token)))
            .put("settings", JSONObject().put("master", s.master).put("categories", JSONArray(s.categories.map { it.name })).put("level", s.level.name))
            .put("sizes", JSONObject().apply { diagnostics.sizes().forEach { (c, b) -> put(c.name, b) } })
            .put("benchmarks", JSONArray(benchmarks.map { it.toJson() }))
            .put("savedBenchmarks", JSONArray(savedBenchmarks()))
            .put("lastExits", JSONArray(lastExits().map(::exitJson)))
            .put("crashes", JSONArray(crashes().map { c -> JSONObject().put("at", c.at).put("lines", JSONArray(c.lines.map(CrashLog::clean))) }))
        val categories = JSONObject()
        DiagCategory.entries.forEach { c -> categories.put(c.name, JSONArray(diagnostics.lines(c).mapNotNull(::sanitize))) }
        json.put("collected", categories)
        out.write(json.toString(2).toByteArray())
    }

    private fun exitJson(e: LastExit) = JSONObject()
        .put("cause", e.cause.name).put("at", e.at).put("place", e.place.name)
        .put("memoryMb", e.memoryMb ?: JSONObject.NULL).put("detail", e.detail?.let(LastExits::cleanDetail) ?: JSONObject.NULL)

    private fun savedBenchmarks(): List<JSONObject> = diagnostics.benchmarkDir().listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".json") }.sortedBy { it.name }.takeLast(20)
        .mapNotNull { f -> runCatching { JSONObject(f.readText()) }.getOrNull()?.let { resanitize(it) } }

    companion object {
        /** Re-checks one collected line: known fields only, every text value through [Redaction]. */
        fun sanitize(line: String): JSONObject? {
            val o = runCatching { JSONObject(line) }.getOrNull() ?: return null
            return resanitize(o)
        }

        private fun resanitize(o: JSONObject): JSONObject {
            val out = JSONObject()
            o.keys().forEach { k ->
                val key = Redaction.token(k)
                when (val v = o.get(k)) {
                    is JSONObject -> out.put(key, resanitize(v))
                    is JSONArray -> out.put(key, JSONArray((0 until v.length()).map { i -> v.get(i).let { e -> if (e is JSONObject) resanitize(e) else clean(e) } }))
                    else -> out.put(key, clean(v))
                }
            }
            return out
        }

        private fun clean(v: Any?): Any? = when (v) {
            null, JSONObject.NULL -> JSONObject.NULL
            is Boolean, is Number -> v
            is String -> Redaction.token(v)
            else -> Redaction.REDACTED
        }
    }
}

