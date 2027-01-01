package com.skalda.core.rust

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

@Serializable
data class RustAuraPalette(
    val a: List<Int> = listOf(62, 108, 146),
    val b: List<Int> = listOf(104, 150, 184),
    val c: List<Int> = listOf(76, 104, 128)
)

@Serializable
data class RustR3Summary(
    val valid: Boolean = false,
    val total_pages: Int = 0,
    val active_pages: Int = 0,
    val deleted_pages: Int = 0,
    val trackers: Int = 0,
    val accent: Int = 0,
    val dark: Boolean = false,
    val error: String? = null
)

@Serializable
data class RustSearchDocument(
    val id: String,
    val title: String,
    val body: String,
    val deleted: Boolean = false
)

@Serializable
data class RustSearchResult(
    val id: String,
    val score: Int,
    val snippet: String
)

@Serializable
data class RustCrdtMergeResult(
    val ok: Boolean = false,
    val text: String = "",
    val update_base64: String = "",
    val error: String? = null
)

/**
 * JNI bridge to the native Rust core (`libskalda_core.so`, 16 KB page-size aligned),
 * ported from Skalda Windows R3. Provides safe pure-Kotlin fallbacks when running JVM unit tests.
 */
object SkaldaRustBridge {
    private val json = Json { ignoreUnknownKeys = true }

    val isNativeLoaded: Boolean by lazy {
        try {
            System.loadLibrary("skalda_core")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    @JvmStatic
    private external fun nativeEngineVersion(): String

    @JvmStatic
    private external fun nativeEvalFormula(expr: String, fieldsJson: String): String

    @JvmStatic
    private external fun nativeEvalFormulasBatch(formulasJson: String, fieldsJson: String): String

    @JvmStatic
    private external fun nativeSearchPages(docsJson: String, query: String, includeDeleted: Boolean): String

    @JvmStatic
    private external fun nativeMergeCrdtUpdates(baseB64: String, remoteB64: String): String

    @JvmStatic
    private external fun nativeParseR3Workspace(workspaceJson: String): String

    @JvmStatic
    private external fun nativeResolveAuraPalette(mode: String, coverSpec: String, accentHex: String): String

    fun engineVersion(): String = if (isNativeLoaded) {
        runCatching { nativeEngineVersion() }.getOrElse { "Skalda Rust Core v1.0.0-beta.1" }
    } else {
        "Skalda Core v1.0.0-beta.1 (JVM fallback)"
    }

    fun evalFormula(expr: String, fields: Map<String, String>): String = if (isNativeLoaded) {
        runCatching {
            nativeEvalFormula(expr, json.encodeToString(fields))
        }.getOrElse { fallbackEvalFormula(expr, fields) }
    } else {
        fallbackEvalFormula(expr, fields)
    }

    fun evalFormulasBatch(
        formulas: Map<String, String>,
        fields: Map<String, String>
    ): Map<String, String> = if (isNativeLoaded) {
        runCatching {
            val out = nativeEvalFormulasBatch(json.encodeToString(formulas), json.encodeToString(fields))
            json.decodeFromString<Map<String, String>>(out)
        }.getOrElse { fallbackEvalBatch(formulas, fields) }
    } else {
        fallbackEvalBatch(formulas, fields)
    }

    fun searchPages(
        docs: List<RustSearchDocument>,
        query: String,
        includeDeleted: Boolean = false
    ): List<RustSearchResult> = if (isNativeLoaded) {
        runCatching {
            val out = nativeSearchPages(json.encodeToString(docs), query, includeDeleted)
            json.decodeFromString<List<RustSearchResult>>(out)
        }.getOrDefault(emptyList())
    } else {
        emptyList()
    }

    fun mergeCrdtUpdates(baseB64: String, remoteB64: String): RustCrdtMergeResult = if (isNativeLoaded) {
        runCatching {
            json.decodeFromString<RustCrdtMergeResult>(nativeMergeCrdtUpdates(baseB64, remoteB64))
        }.getOrElse { RustCrdtMergeResult(ok = false, error = it.message) }
    } else {
        RustCrdtMergeResult(ok = false, error = "native library not loaded in JVM")
    }

    fun parseR3Workspace(workspaceJson: String): RustR3Summary = if (isNativeLoaded) {
        runCatching {
            json.decodeFromString<RustR3Summary>(nativeParseR3Workspace(workspaceJson))
        }.getOrElse { RustR3Summary(valid = false, error = it.message) }
    } else {
        RustR3Summary(valid = false, error = "native library not loaded in JVM")
    }

    fun resolveAuraPalette(mode: String, coverSpec: String, accentHex: String): RustAuraPalette =
        if (isNativeLoaded) {
            runCatching {
                json.decodeFromString<RustAuraPalette>(
                    nativeResolveAuraPalette(mode, coverSpec, accentHex)
                )
            }.getOrElse { fallbackResolveAura(mode, coverSpec, accentHex) }
        } else {
            fallbackResolveAura(mode, coverSpec, accentHex)
        }

    // --- Pure Kotlin fallbacks for JVM unit tests (identical semantics to Rust crate) ---

    private fun fallbackResolveAura(mode: String, coverSpec: String, accentHex: String): RustAuraPalette {
        val m = mode.trim().lowercase()
        if (m == "neutral") {
            return RustAuraPalette(listOf(0, 0, 0), listOf(0, 0, 0), listOf(0, 0, 0))
        }
        if (m == "cover") {
            val slug = coverSpec.removePrefix("cover:")
            val hit = when (slug) {
                "fjord-mist", "misty-peaks", "ladoga-dusk", "night-slate", "ridge" ->
                    RustAuraPalette(listOf(62, 108, 146), listOf(104, 150, 184), listOf(76, 104, 128))
                "aurora-whisper", "pine-ridge", "pine-canopy", "tundra-moss", "sage-meadow", "aurora" ->
                    RustAuraPalette(listOf(52, 124, 112), listOf(94, 168, 146), listOf(48, 98, 94))
                "karelia-autumn", "ochre-dunes", "rowan-ember", "cedar-bark", "arch-terracotta", "dunes" ->
                    RustAuraPalette(listOf(172, 106, 68), listOf(204, 148, 98), listOf(132, 76, 54))
                "cranberry-sunset", "rosehip-tea", "damson-twilight" ->
                    RustAuraPalette(listOf(176, 102, 114), listOf(198, 134, 142), listOf(132, 74, 86))
                "nordic-paper", "cotton-linen", "parchment-light", "oat-ceramic", "sand-horizon" ->
                    RustAuraPalette(listOf(158, 140, 118), listOf(186, 170, 148), listOf(128, 112, 96))
                "espresso-velvet", "white-nights", "limestone-arch" ->
                    RustAuraPalette(listOf(104, 96, 88), listOf(134, 126, 118), listOf(82, 76, 70))
                else -> null
            }
            if (hit != null) return hit
        }
        val clean = accentHex.trim().removePrefix("#")
        val base = if (clean.length == 6) {
            listOf(
                clean.substring(0, 2).toIntOrNull(16) ?: 66,
                clean.substring(2, 4).toIntOrNull(16) ?: 120,
                clean.substring(4, 6).toIntOrNull(16) ?: 178
            )
        } else {
            listOf(66, 120, 178)
        }
        fun shift(f: Double) = base.map { (it * f).toInt().coerceIn(0, 255) }
        return RustAuraPalette(a = base, b = shift(1.18), c = shift(0.80))
    }

    private fun fallbackEvalBatch(
        formulas: Map<String, String>,
        fields: Map<String, String>
    ): Map<String, String> {
        val result = fields.toMutableMap()
        for (k in formulas.keys) result.remove(k)
        val pending = formulas.keys.toMutableSet()
        repeat(40) {
            val before = pending.size
            val iter = pending.iterator()
            while (iter.hasNext()) {
                val name = iter.next()
                val v = fallbackEvalNumber(formulas[name].orEmpty(), result)
                if (v != null) {
                    result[name] = formatNum(v)
                    iter.remove()
                }
            }
            if (pending.isEmpty() || pending.size == before) return@repeat
        }
        for (name in pending) result[name] = "#ERROR"
        return result
    }

    private fun fallbackEvalFormula(expr: String, fields: Map<String, String>): String {
        val v = fallbackEvalNumber(expr, fields) ?: return "#ERROR"
        return formatNum(v)
    }

    private fun formatNum(v: Double): String =
        if (v % 1.0 == 0.0 && abs(v) < 1e15) v.toLong().toString() else v.toString()

    private fun fallbackEvalNumber(expr: String, fields: Map<String, String>): Double? {
        if (expr.length > 4096) return null
        val p = object {
            var rest = expr
            fun eat(tok: String): Boolean {
                rest = rest.trimStart()
                return if (rest.startsWith(tok)) {
                    rest = rest.substring(tok.length)
                    true
                } else false
            }

            fun parse(min: Int, depth: Int): Double? {
                if (depth > 40) return null
                var v = when {
                    eat("-") -> -(parse(3, depth + 1) ?: return null)
                    eat("(") -> {
                        val a = parse(0, depth + 1) ?: return null
                        if (!eat(")")) return null
                        a
                    }
                    eat("prop") -> {
                        if (!eat("(") || !eat("\"")) return null
                        val end = rest.indexOf('"')
                        if (end < 0) return null
                        val key = rest.substring(0, end)
                        rest = rest.substring(end + 1)
                        if (!eat(")")) return null
                        val s = fields[key]?.trim() ?: return null
                        when (s) {
                            "true" -> 1.0
                            "false" -> 0.0
                            else -> s.replace(',', '.').toDoubleOrNull() ?: return null
                        }
                    }
                    rest.trimStart().firstOrNull()?.isLetter() == true -> {
                        rest = rest.trimStart()
                        val idx = rest.indexOf('(')
                        if (idx < 0) return null
                        val fn = rest.substring(0, idx).trim()
                        rest = rest.substring(idx + 1)
                        val a = parse(0, depth + 1) ?: return null
                        val b = if (eat(",")) parse(0, depth + 1) ?: return null else null
                        if (!eat(")")) return null
                        when {
                            fn == "round" && b == null -> round(a)
                            fn == "floor" && b == null -> floor(a)
                            fn == "ceil" && b == null -> ceil(a)
                            fn == "abs" && b == null -> abs(a)
                            fn == "min" && b != null -> minOf(a, b)
                            fn == "max" && b != null -> maxOf(a, b)
                            else -> return null
                        }
                    }
                    else -> {
                        rest = rest.trimStart()
                        val n = rest.takeWhile { it.isDigit() || it == '.' }.length
                        if (n == 0) return null
                        val num = rest.substring(0, n).toDoubleOrNull() ?: return null
                        rest = rest.substring(n)
                        num
                    }
                }
                while (true) {
                    rest = rest.trimStart()
                    val op = rest.firstOrNull() ?: break
                    val prec = when (op) {
                        '+', '-' -> 1
                        '*', '/', '%' -> 2
                        else -> break
                    }
                    if (prec < min) break
                    rest = rest.substring(1)
                    val b = parse(prec + 1, depth + 1) ?: return null
                    v = when (op) {
                        '+' -> v + b
                        '-' -> v - b
                        '*' -> v * b
                        '/' -> v / b
                        else -> v % b
                    }
                }
                return v.takeIf { it.isFinite() }
            }
        }
        val out = p.parse(0, 0) ?: return null
        return out.takeIf { p.rest.trim().isEmpty() }
    }
}
