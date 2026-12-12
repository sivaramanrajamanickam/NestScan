package app.neatscan.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** A point in normalised (0..1) or pixel space, depending on context. */
data class Pt(val x: Double, val y: Double) {
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun times(s: Double) = Pt(x * s, y * s)
    fun dist(o: Pt) = hypot(x - o.x, y - o.y)
}

/** Four corners in the order top-left, top-right, bottom-right, bottom-left. */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    val points get() = listOf(tl, tr, br, bl)

    fun scale(sx: Double, sy: Double) = Quad(
        Pt(tl.x * sx, tl.y * sy), Pt(tr.x * sx, tr.y * sy),
        Pt(br.x * sx, br.y * sy), Pt(bl.x * sx, bl.y * sy)
    )

    fun area(): Double {
        val p = points
        var s = 0.0
        for (i in 0 until 4) {
            val a = p[i]; val b = p[(i + 1) % 4]
            s += a.x * b.y - b.x * a.y
        }
        return abs(s) / 2.0
    }

    fun isConvex(): Boolean {
        val p = points
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s == 0) return false
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** Smallest interior angle in degrees; very sharp quads are usually wrong detections. */
    fun minAngleDeg(): Double {
        val p = points
        var minA = 180.0
        for (i in 0 until 4) {
            val prev = p[(i + 3) % 4]; val cur = p[i]; val next = p[(i + 1) % 4]
            val a1 = atan2(prev.y - cur.y, prev.x - cur.x)
            val a2 = atan2(next.y - cur.y, next.x - cur.x)
            var d = Math.toDegrees(abs(a1 - a2))
            if (d > 180) d = 360 - d
            if (d < minA) minA = d
        }
        return minA
    }

    fun rotateNormalized90(times: Int): Quad {
        var q = this
        repeat(((times % 4) + 4) % 4) {
            // rotate clockwise in normalised space: (x, y) -> (1 - y, x)
            val r = q.points.map { Pt(1.0 - it.y, it.x) }
            q = orderCorners(r)
        }
        return q
    }

    companion object {
        val FULL = Quad(Pt(0.0, 0.0), Pt(1.0, 0.0), Pt(1.0, 1.0), Pt(0.0, 1.0))

        /** Orders four arbitrary points into TL, TR, BR, BL. */
        fun orderCorners(pts: List<Pt>): Quad {
            require(pts.size == 4)
            val cx = pts.sumOf { it.x } / 4.0
            val cy = pts.sumOf { it.y } / 4.0
            // sort by angle around the centre, starting from top-left quadrant
            val sorted = pts.sortedBy { atan2(it.y - cy, it.x - cx) }
            // atan2 ordering goes: left (-pi) -> top (-pi/2) -> right (0) -> bottom (pi/2)
            // find the point with smallest x+y as TL, then continue clockwise
            val tlIdx = sorted.indices.minBy { sorted[it].x + sorted[it].y }
            val ordered = List(4) { sorted[(tlIdx + it) % 4] }
            return Quad(ordered[0], ordered[1], ordered[2], ordered[3])
        }
    }
}

object PerspectiveMath {
    /**
     * Estimates the true width/height ratio of a rectangle seen in perspective
     * (Zhang & He, "Whiteboard scanning and image enhancement", 2007).
     * Returns null when the estimate is unreliable.
     */
    fun estimateAspect(q: Quad, imgW: Double, imgH: Double): Double? {
        val u0 = imgW / 2.0
        val v0 = imgH / 2.0
        // Zhang's order: m1 = TL, m2 = TR, m3 = BL, m4 = BR
        val m1 = doubleArrayOf(q.tl.x, q.tl.y, 1.0)
        val m2 = doubleArrayOf(q.tr.x, q.tr.y, 1.0)
        val m3 = doubleArrayOf(q.bl.x, q.bl.y, 1.0)
        val m4 = doubleArrayOf(q.br.x, q.br.y, 1.0)
        val k2 = dot(cross(m1, m4), m3) / dot(cross(m2, m4), m3)
        val k3 = dot(cross(m1, m4), m2) / dot(cross(m3, m4), m2)
        if (!k2.isFinite() || !k3.isFinite()) return null
        val n2 = DoubleArray(3) { k2 * m2[it] - m1[it] }
        val n3 = DoubleArray(3) { k3 * m3[it] - m1[it] }
        val nearlyParallel = abs(n2[2]) < 1e-6 || abs(n3[2]) < 1e-6 ||
            (abs(k2 - 1.0) < 0.01 && abs(k3 - 1.0) < 0.01)
        if (nearlyParallel) {
            val r = sqrt((n2[0] * n2[0] + n2[1] * n2[1]) / (n3[0] * n3[0] + n3[1] * n3[1]))
            return r.takeIf { it.isFinite() && it > 0 }
        }
        val f2 = -((n2[0] * n3[0] - (n2[0] * n3[2] + n2[2] * n3[0]) * u0 + n2[2] * n3[2] * u0 * u0) +
            (n2[1] * n3[1] - (n2[1] * n3[2] + n2[2] * n3[1]) * v0 + n2[2] * n3[2] * v0 * v0)) /
            (n2[2] * n3[2])
        if (!(f2 > 0)) return null
        val f = sqrt(f2)
        fun norm(n: DoubleArray): Double {
            val a = (n[0] - u0 * n[2]) / f
            val b = (n[1] - v0 * n[2]) / f
            return a * a + b * b + n[2] * n[2]
        }
        val r = sqrt(norm(n2) / norm(n3))
        return r.takeIf { it.isFinite() && it > 0.1 && it < 10 }
    }

    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
