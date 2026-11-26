package com.prince.clearit.core.hash

/** Pure image-math helpers (no Android types) so they are unit-testable. */
object PerceptualHash {
    /** dHash from a 9x8 grayscale grid (row-major): bit = left pixel brighter than its right neighbour. */
    fun dHash(gray9x8: IntArray): Long {
        require(gray9x8.size == 72) { "expected 9x8 grid" }
        var hash = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            hash = hash shl 1
            if (gray9x8[y * 9 + x] > gray9x8[y * 9 + x + 1]) hash = hash or 1L
        }
        return hash
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Variance of the 3x3 Laplacian response; low values mean few edges, i.e. likely blurry. */
    fun laplacianVariance(gray: IntArray, width: Int, height: Int): Float {
        if (width < 3 || height < 3) return 0f
        var sum = 0.0
        var sumSq = 0.0
        var n = 0
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            val i = y * width + x
            val v = (gray[i - width] + gray[i + width] + gray[i - 1] + gray[i + 1] - 4 * gray[i]).toDouble()
            sum += v; sumSq += v * v; n++
        }
        val mean = sum / n
        return (sumSq / n - mean * mean).toFloat()
    }

    fun luma(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}
