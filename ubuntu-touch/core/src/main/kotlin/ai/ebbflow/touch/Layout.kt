package ai.ebbflow.touch

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Places a graph on a square, the same way every time: linked things near each other, nothing on top of anything. */
internal object Layout {
    fun place(ids: List<String>, links: List<Triple<String, String, Double>>): Map<String, DoubleArray> {
        if (ids.isEmpty()) return emptyMap()
        val n = ids.size; val index = ids.withIndex().associate { it.value to it.index }
        val degree = IntArray(n); links.forEach { (a, b, _) -> degree[index.getValue(a)]++; degree[index.getValue(b)]++ }
        // Start on a sunflower, the best linked in the middle.
        val order = ids.indices.sortedWith(compareBy({ -degree[it] }, { ids[it] }))
        val x = DoubleArray(n); val y = DoubleArray(n)
        order.forEachIndexed { rank, i -> val r = sqrt((rank + 0.5) / n); val t = rank * PI * (3 - sqrt(5.0)); x[i] = r * cos(t); y[i] = r * sin(t) }
        val want = 1.5 / sqrt(n.toDouble())
        repeat(400) { step ->
            val heat = 0.12 * (1 - step / 400.0)
            val dx = DoubleArray(n); val dy = DoubleArray(n)
            for (i in 0 until n) for (j in i + 1 until n) {
                val ax = x[i] - x[j]; val ay = y[i] - y[j]; val d = max(sqrt(ax * ax + ay * ay), 1e-3)
                val f = want * want / d / d
                dx[i] += ax * f; dy[i] += ay * f; dx[j] -= ax * f; dy[j] -= ay * f
            }
            for ((a, b, w) in links) {
                val i = index.getValue(a); val j = index.getValue(b)
                val ax = x[i] - x[j]; val ay = y[i] - y[j]; val f = sqrt(ax * ax + ay * ay) / want * (0.5 + w)
                dx[i] -= ax * f; dy[i] -= ay * f; dx[j] += ax * f; dy[j] += ay * f
            }
            for (i in 0 until n) {
                dx[i] -= x[i] * 0.6; dy[i] -= y[i] * 0.6
                val d = max(sqrt(dx[i] * dx[i] + dy[i] * dy[i]), 1e-9); val m = minOf(d, heat)
                x[i] += dx[i] / d * m; y[i] += dy[i] / d * m
            }
        }
        val x0 = x.min(); val x1 = x.max(); val y0 = y.min(); val y1 = y.max()
        fun fit(v: Double, a: Double, b: Double) = if (b - a < 1e-6) 0.5 else (v - a) / (b - a)
        return ids.indices.associate { ids[it] to doubleArrayOf(fit(x[it], x0, x1), fit(y[it], y0, y1)) }
    }
}
