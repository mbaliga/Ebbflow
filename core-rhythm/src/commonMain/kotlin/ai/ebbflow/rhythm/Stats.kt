package ai.ebbflow.rhythm

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** Small, dependency-free robust statistics. Every function here is deterministic. */
object Stats {
    /** Scales the median absolute deviation to a normal standard deviation. */
    const val MAD_TO_SD = 1.4826

    /** Scales the mean absolute deviation to a normal standard deviation. */
    const val MEAN_AD_TO_SD = 1.2533

    fun median(values: List<Double>): Double = quantile(values, 0.5)
    private fun median(values: DoubleArray): Double = quantile(values, 0.5)

    /** Linear-interpolated quantile (type 7, the R and NumPy default). */
    fun quantile(values: List<Double>, q: Double): Double = quantile(values.toDoubleArray(), q)

    /** Sorts [sorted] in place: plain numbers, because change finding asks for thousands of medians. */
    private fun quantile(sorted: DoubleArray, q: Double): Double {
        require(sorted.isNotEmpty()) { "quantile of nothing" }
        require(q in 0.0..1.0)
        sorted.sort()
        val pos = q * (sorted.size - 1)
        val lo = pos.toInt()
        val hi = minOf(lo + 1, sorted.size - 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
    }

    fun mad(values: List<Double>): Double {
        val m = median(values)
        return median(DoubleArray(values.size) { abs(values[it] - m) })
    }

    /**
     * Robust spread on the scale of a standard deviation; never exactly zero for a flat series. When more
     * than half the days share one value (a habit with many zero days) the median deviation is zero, so the
     * mean deviation stands in: the days that differ still count.
     */
    fun robustSpread(values: List<Double>, floor: Double): Double {
        val byMedian = MAD_TO_SD * mad(values)
        if (byMedian > 0) return maxOf(byMedian, floor)
        val m = median(values)
        return maxOf(MEAN_AD_TO_SD * values.sumOf { abs(it - m) } / values.size, floor)
    }

    /** Average ranks, ties sharing the mean rank. */
    fun ranks(values: List<Double>): List<Double> {
        val order = values.indices.sortedBy { values[it] }
        val out = DoubleArray(values.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && values[order[j + 1]] == values[order[i]]) j++
            val rank = (i + j) / 2.0 + 1.0
            for (k in i..j) out[order[k]] = rank
            i = j + 1
        }
        return out.toList()
    }

    fun pearson(a: List<Double>, b: List<Double>): Double? {
        require(a.size == b.size)
        if (a.size < 3) return null
        val ma = a.average()
        val mb = b.average()
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in a.indices) {
            val da = a[i] - ma; val db = b[i] - mb
            sab += da * db; saa += da * da; sbb += db * db
        }
        if (saa == 0.0 || sbb == 0.0) return null
        return sab / sqrt(saa * sbb)
    }

    fun spearman(a: List<Double>, b: List<Double>): Double? = pearson(ranks(a), ranks(b))

    /** 95% interval for a correlation via Fisher's z; null when n is too small to say anything. */
    fun correlationInterval(r: Double, n: Int): Pair<Double, Double>? {
        if (n < 4) return null
        val z = atanh(r.coerceIn(-0.999999, 0.999999))
        val se = 1.0 / sqrt((n - 3).toDouble())
        return tanh(z - 1.96 * se) to tanh(z + 1.96 * se)
    }

    /** Two-sided p-value for a correlation from Fisher's z, a normal approximation. */
    fun correlationP(r: Double, n: Int): Double {
        if (n < 4) return 1.0
        val z = abs(atanh(r.coerceIn(-0.999999, 0.999999))) * sqrt((n - 3).toDouble())
        return erfc(z / sqrt(2.0))
    }

    /** Benjamini-Hochberg: which of the p-values survive a false-discovery rate of [q]. */
    fun benjaminiHochberg(pValues: List<Double>, q: Double): List<Boolean> {
        val m = pValues.size
        if (m == 0) return emptyList()
        val order = pValues.indices.sortedBy { pValues[it] }
        var cutoff = -1
        for ((rank, idx) in order.withIndex()) {
            if (pValues[idx] <= q * (rank + 1) / m) cutoff = rank
        }
        val keep = BooleanArray(m)
        for (rank in 0..cutoff) keep[order[rank]] = true
        return keep.toList()
    }

    /** Chance of at most [k] successes in [n] tries with success share [p]. */
    fun binomialAtMost(k: Int, n: Int, p: Double): Double {
        if (k < 0) return 0.0
        if (k >= n) return 1.0
        var term = (1 - p).pow(n); var sum = term
        for (i in 1..k) { term *= (n - i + 1).toDouble() / i * p / (1 - p); sum += term }
        return sum.coerceAtMost(1.0)
    }

    /**
     * What is left of [y] once the columns of [x] have explained what they can (ordinary least squares).
     * A column that repeats the others explains nothing more and is left out. Rounding noise comes back as exact zeros.
     */
    fun residuals(y: DoubleArray, x: List<DoubleArray>): DoubleArray {
        val basis = mutableListOf<DoubleArray>()
        for (col in x) {
            val v = col.copyOf()
            val before = sqrt(v.sumOf { it * it })
            repeat(2) { basis.forEach { b -> val d = dot(v, b); for (i in v.indices) v[i] -= d * b[i] } }
            val norm = sqrt(v.sumOf { it * it })
            if (norm > 1e-8 * maxOf(before, 1.0)) { for (i in v.indices) v[i] /= norm; basis += v }
        }
        val r = y.copyOf()
        repeat(2) { basis.forEach { b -> val d = dot(r, b); for (i in r.indices) r[i] -= d * b[i] } }
        // A signal that never varies leaves only rounding noise, and noise correlates with noise: that is nothing, not something.
        return if (dot(r, r) <= 1e-18 * dot(y, y)) DoubleArray(r.size) else r
    }

    private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    fun atanh(x: Double): Double = 0.5 * ln((1 + x) / (1 - x))
    fun tanh(x: Double): Double = kotlin.math.tanh(x)

    /** Complementary error function (Numerical Recipes erfcc, fractional error < 1.2e-7). */
    fun erfc(x: Double): Double {
        val z = abs(x)
        val t = 1.0 / (1.0 + 0.5 * z)
        val r = t * exp(
            -z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 +
                t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 +
                t * (-0.82215223 + t * 0.17087277)))))))),
        )
        return if (x >= 0) r else 2.0 - r
    }
}
