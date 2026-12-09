package com.llamatik.core.provenance

/**
 * Dependency-free DEFLATE compressor (RFC 1951): greedy LZ77 with hash chains and a single
 * dynamic-Huffman block. It runs identically on every Kotlin target, so PNG output does not need
 * a platform zlib. Compression is modest compared with zlib -9 but far better than stored blocks.
 */
internal object Deflate {
    private const val WINDOW = 32768
    private const val MIN_MATCH = 3
    private const val MAX_MATCH = 258
    private const val HASH_BITS = 15
    private const val MAX_CHAIN = 24

    private val LEN_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LEN_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
    private val CL_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    /** Raw DEFLATE stream (no zlib header or checksum) of [data]. */
    fun compress(data: ByteArray): ByteArray {
        // ---- LZ77 -> tokens (tokLen == 0: literal in tokVal; else match length / distance) ----
        val n = data.size
        val tokLen = IntArray(n + 1)
        val tokVal = IntArray(n + 1)
        var tokens = 0
        val head = IntArray(1 shl HASH_BITS) { -1 }
        val prev = IntArray(maxOf(n, 1))

        fun hash(i: Int): Int {
            val v = (data.u8(i) shl 16) or (data.u8(i + 1) shl 8) or data.u8(i + 2)
            return (v * -1640531535) ushr (32 - HASH_BITS)
        }

        fun insert(i: Int) {
            if (i + 2 < n) { val h = hash(i); prev[i] = head[h]; head[h] = i }
        }

        var i = 0
        while (i < n) {
            var bestLen = 0
            var bestDist = 0
            if (i + 2 < n) {
                var cand = head[hash(i)]
                var chain = 0
                val maxLen = minOf(MAX_MATCH, n - i)
                while (cand >= 0 && i - cand <= WINDOW && chain < MAX_CHAIN) {
                    var l = 0
                    while (l < maxLen && data[cand + l] == data[i + l]) l++
                    if (l > bestLen) { bestLen = l; bestDist = i - cand; if (l == maxLen) break }
                    cand = prev[cand]
                    chain++
                }
            }
            if (bestLen >= MIN_MATCH) {
                tokLen[tokens] = bestLen; tokVal[tokens] = bestDist; tokens++
                for (k in 0 until bestLen) insert(i + k)
                i += bestLen
            } else {
                tokLen[tokens] = 0; tokVal[tokens] = data.u8(i); tokens++
                insert(i)
                i++
            }
        }

        // ---- symbol frequencies ----
        val freqLL = IntArray(286)
        val freqD = IntArray(30)
        for (t in 0 until tokens) {
            if (tokLen[t] == 0) freqLL[tokVal[t]]++
            else { freqLL[257 + lenCode(tokLen[t])]++; freqD[distCode(tokVal[t])]++ }
        }
        freqLL[256] = 1
        ensureAtLeastTwo(freqD)
        ensureAtLeastTwo(freqLL)

        val llLens = codeLengths(freqLL, 15)
        val dLens = codeLengths(freqD, 15)
        var numLL = 286
        while (numLL > 257 && llLens[numLL - 1] == 0) numLL--
        var numD = 30
        while (numD > 1 && dLens[numD - 1] == 0) numD--

        // ---- code-length alphabet (run-length encoded) ----
        val seq = IntArray(numLL + numD)
        llLens.copyInto(seq, 0, 0, numLL)
        dLens.copyInto(seq, numLL, 0, numD)
        val clSym = IntArray(seq.size)
        val clExtra = IntArray(seq.size)
        var cl = 0
        var p = 0
        while (p < seq.size) {
            val v = seq[p]
            var run = 1
            while (p + run < seq.size && seq[p + run] == v) run++
            if (v == 0) {
                var left = run
                while (left >= 11) { val r = minOf(left, 138); clSym[cl] = 18; clExtra[cl++] = r - 11; left -= r }
                if (left >= 3) { clSym[cl] = 17; clExtra[cl++] = left - 3; left = 0 }
                while (left > 0) { clSym[cl] = 0; clExtra[cl++] = 0; left-- }
            } else {
                clSym[cl] = v; clExtra[cl++] = 0
                var left = run - 1
                while (left >= 3) { val r = minOf(left, 6); clSym[cl] = 16; clExtra[cl++] = r - 3; left -= r }
                while (left > 0) { clSym[cl] = v; clExtra[cl++] = 0; left-- }
            }
            p += run
        }
        val freqCL = IntArray(19)
        for (k in 0 until cl) freqCL[clSym[k]]++
        ensureAtLeastTwo(freqCL)
        val clLens = codeLengths(freqCL, 7)
        var numCL = 19
        while (numCL > 4 && clLens[CL_ORDER[numCL - 1]] == 0) numCL--

        // ---- emit ----
        val out = BitWriter(n / 2 + 256)
        out.bits(1, 1)          // BFINAL
        out.bits(2, 2)          // BTYPE = dynamic Huffman
        out.bits(numLL - 257, 5)
        out.bits(numD - 1, 5)
        out.bits(numCL - 4, 4)
        for (k in 0 until numCL) out.bits(clLens[CL_ORDER[k]], 3)

        val clCodes = canonicalCodes(clLens)
        for (k in 0 until cl) {
            val s = clSym[k]
            out.huff(clCodes[s], clLens[s])
            when (s) { 16 -> out.bits(clExtra[k], 2); 17 -> out.bits(clExtra[k], 3); 18 -> out.bits(clExtra[k], 7) }
        }

        val llCodes = canonicalCodes(llLens)
        val dCodes = canonicalCodes(dLens)
        for (t in 0 until tokens) {
            if (tokLen[t] == 0) {
                val s = tokVal[t]
                out.huff(llCodes[s], llLens[s])
            } else {
                val lc = lenCode(tokLen[t])
                out.huff(llCodes[257 + lc], llLens[257 + lc])
                if (LEN_EXTRA[lc] > 0) out.bits(tokLen[t] - LEN_BASE[lc], LEN_EXTRA[lc])
                val dc = distCode(tokVal[t])
                out.huff(dCodes[dc], dLens[dc])
                if (DIST_EXTRA[dc] > 0) out.bits(tokVal[t] - DIST_BASE[dc], DIST_EXTRA[dc])
            }
        }
        out.huff(llCodes[256], llLens[256])
        return out.finish()
    }

    private fun lenCode(len: Int): Int {
        var c = LEN_BASE.size - 1
        while (LEN_BASE[c] > len) c--
        return c
    }

    private fun distCode(dist: Int): Int {
        var c = DIST_BASE.size - 1
        while (DIST_BASE[c] > dist) c--
        return c
    }

    /** A Huffman code needs at least two symbols to be complete; add unused dummies if necessary. */
    private fun ensureAtLeastTwo(freq: IntArray) {
        var used = freq.count { it > 0 }
        var k = 0
        while (used < 2 && k < freq.size) { if (freq[k] == 0) { freq[k] = 1; used++ }; k++ }
    }

    /** Length-limited Huffman code lengths. Flattens the frequencies until the limit is met. */
    private fun codeLengths(freq: IntArray, maxLen: Int): IntArray {
        var f = freq.copyOf()
        while (true) {
            val lengths = huffmanLengths(f)
            if (lengths.all { it <= maxLen }) return lengths
            f = IntArray(f.size) { if (f[it] > 0) (f[it] + 1) / 2 else 0 }
        }
    }

    private fun huffmanLengths(f: IntArray): IntArray {
        val lengths = IntArray(f.size)
        val syms = f.indices.filter { f[it] > 0 }.sortedBy { f[it] }
        val m = syms.size
        if (m == 0) return lengths
        if (m == 1) { lengths[syms[0]] = 1; return lengths }
        val weight = LongArray(2 * m - 1)
        val parent = IntArray(2 * m - 1) { -1 }
        for (k in 0 until m) weight[k] = f[syms[k]].toLong()
        var li = 0
        var ij = m
        for (k in m until 2 * m - 1) {
            val a = if (li < m && (ij >= k || weight[li] <= weight[ij])) li++ else ij++
            val b = if (li < m && (ij >= k || weight[li] <= weight[ij])) li++ else ij++
            weight[k] = weight[a] + weight[b]
            parent[a] = k; parent[b] = k
        }
        val depth = IntArray(2 * m - 1)
        for (k in 2 * m - 3 downTo 0) depth[k] = depth[parent[k]] + 1
        for (k in 0 until m) lengths[syms[k]] = depth[k]
        return lengths
    }

    /** Canonical Huffman codes, bit-reversed so they can be written LSB-first. */
    private fun canonicalCodes(lengths: IntArray): IntArray {
        val maxLen = lengths.maxOrNull() ?: 0
        val count = IntArray(maxLen + 2)
        for (l in lengths) if (l > 0) count[l]++
        val next = IntArray(maxLen + 2)
        var code = 0
        for (b in 1..maxLen) { code = (code + count[b - 1]) shl 1; next[b] = code }
        val codes = IntArray(lengths.size)
        for (s in lengths.indices) {
            val l = lengths[s]
            if (l == 0) continue
            var c = next[l]++
            var r = 0
            for (k in 0 until l) { r = (r shl 1) or (c and 1); c = c ushr 1 }
            codes[s] = r
        }
        return codes
    }

    private class BitWriter(initial: Int) {
        private val sink = ByteSink(initial)
        private var acc = 0L
        private var nbits = 0

        fun bits(value: Int, count: Int) {
            acc = acc or ((value.toLong() and ((1L shl count) - 1)) shl nbits)
            nbits += count
            while (nbits >= 8) { sink.write((acc and 0xFF).toInt()); acc = acc ushr 8; nbits -= 8 }
        }

        /** Writes an already bit-reversed Huffman code. */
        fun huff(code: Int, len: Int) = bits(code, len)

        fun finish(): ByteArray {
            if (nbits > 0) { sink.write((acc and 0xFF).toInt()); acc = 0; nbits = 0 }
            return sink.toByteArray()
        }
    }
}
