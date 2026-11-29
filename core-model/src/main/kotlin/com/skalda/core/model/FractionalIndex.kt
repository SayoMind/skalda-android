package com.skalda.core.model

/**
 * Lexicographic fractional-index key generator matching Skalda Windows (`Skalda.Core/Ordering/`).
 * Allows inserting or moving blocks by updating a single row's `sort_key`.
 */
object FractionalIndex {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val BASE = ALPHABET.length
    private const val MID_CHAR = ALPHABET[BASE / 2]

    fun between(before: String?, after: String?): String {
        val a = before.orEmpty()
        val b = after.orEmpty()
        if (a.isEmpty() && b.isEmpty()) return MID_CHAR.toString()
        if (b.isNotEmpty() && a >= b && a.isNotEmpty()) {
            return a + MID_CHAR
        }
        val sb = StringBuilder()
        var i = 0
        while (true) {
            val ca = if (i < a.length) ALPHABET.indexOf(a[i]).coerceAtLeast(0) else 0
            val cb = if (i < b.length) ALPHABET.indexOf(b[i]).coerceAtLeast(0) else BASE
            if (cb - ca > 1) {
                val mid = (ca + cb) / 2
                sb.append(ALPHABET[mid])
                return sb.toString()
            }
            sb.append(ALPHABET[ca])
            i++
            if (i > 64) {
                sb.append(MID_CHAR)
                return sb.toString()
            }
        }
    }
}
