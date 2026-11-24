package com.proviewer.app.library.scan

/**
 * Natural ("human") ordering, a port of the engine's `natural_cmp` (core/src/natsort.rs).
 * ASCII digit runs compare by value, other runs case-insensitively; ties are broken by fewer
 * leading zeros and then by raw code points, so the order is total (0 only for identical strings).
 */
object NaturalOrder : Comparator<String> {
    private fun isDigit(c: Char) = c in '0'..'9'

    /** End index of the run starting at [start] whose digit-ness matches the first char. */
    private fun runEnd(s: String, start: Int): Int {
        val digits = isDigit(s[start])
        var i = start + 1
        while (i < s.length && isDigit(s[i]) == digits) i++
        return i
    }

    private fun stripZeros(s: String, from: Int, to: Int): Int {
        var i = from
        while (i < to && s[i] == '0') i++
        return i
    }

    private fun compareCodePoints(a: IntArray, b: IntArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return a.size.compareTo(b.size)
    }

    /** Per-char lowercasing (like Rust's `flat_map(char::to_lowercase)`), as code points. */
    private fun lowered(s: String, from: Int, to: Int): IntArray {
        val out = ArrayList<Int>(to - from)
        var i = from
        while (i < to) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            String(Character.toChars(cp)).lowercase().codePoints().forEach { out.add(it) }
        }
        return out.toIntArray()
    }

    private fun compareRaw(a: String, b: String): Int =
        compareCodePoints(a.codePoints().toArray(), b.codePoints().toArray())

    override fun compare(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        while (ia < a.length && ib < b.length) {
            val ea = runEnd(a, ia)
            val eb = runEnd(b, ib)
            val da = isDigit(a[ia])
            val db = isDigit(b[ib])
            val c = when {
                da && db -> {
                    val sa = stripZeros(a, ia, ea)
                    val sb = stripZeros(b, ib, eb)
                    val byLen = (ea - sa).compareTo(eb - sb)
                    if (byLen != 0) byLen else a.substring(sa, ea).compareTo(b.substring(sb, eb))
                }
                !da && !db -> compareCodePoints(lowered(a, ia, ea), lowered(b, ib, eb))
                da -> -1
                else -> 1
            }
            if (c != 0) return c
            ia = ea
            ib = eb
        }
        // The shorter chunk sequence is smaller.
        val aDone = ia >= a.length
        val bDone = ib >= b.length
        if (aDone && !bDone) return -1
        if (!aDone && bDone) return 1

        // Same chunk sequence: fewer leading zeros first.
        ia = 0
        ib = 0
        while (ia < a.length) {
            val ea = runEnd(a, ia)
            val eb = runEnd(b, ib)
            if (isDigit(a[ia])) {
                val za = stripZeros(a, ia, ea) - ia
                val zb = stripZeros(b, ib, eb) - ib
                if (za != zb) return za.compareTo(zb)
            }
            ia = ea
            ib = eb
        }
        return compareRaw(a, b)
    }
}
