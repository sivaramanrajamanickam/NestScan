package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Finds a small text tilt (a page photocopied crooked, or text written at a slant)
 * with a projection profile: the angle at which text rows line up best.
 */
object Deskew {
    fun estimateAngle(img: Mat, maxAngle: Double = 8.0): Double {
        val gray = Enhance.toGray(img)
        val s = min(1.0, 900.0 / max(gray.cols(), gray.rows()))
        val small = Mat(); Imgproc.resize(gray, small, Size(), s, s, Imgproc.INTER_AREA)
        gray.release()
        val norm = Enhance.removeShadows(small, 1.0); small.release()
        val bin = Mat()
        Imgproc.threshold(norm, bin, 0.0, 255.0, Imgproc.THRESH_BINARY_INV + Imgproc.THRESH_OTSU)
        norm.release()
        // ignore a margin so page edges don't dominate
        val ink = Core.countNonZero(bin)
        if (ink < bin.total() * 0.003) { bin.release(); return 0.0 }
        var bestA = 0.0
        var bestScore = -1.0
        fun score(a: Double): Double {
            val r = Warp.rotateSmall(bin, a, Core.BORDER_CONSTANT)
            val rows = Mat(); Core.reduce(r, rows, 1, Core.REDUCE_SUM, org.opencv.core.CvType.CV_32F)
            val v = FloatArray(rows.rows()); rows.get(0, 0, v)
            r.release(); rows.release()
            var sum = 0.0
            for (i in 1 until v.size) { val d = (v[i] - v[i - 1]).toDouble(); sum += d * d }
            return sum
        }
        var a = -maxAngle
        while (a <= maxAngle + 1e-6) {
            val sc = score(a)
            if (sc > bestScore) { bestScore = sc; bestA = a }
            a += 1.0
        }
        // refine
        var step = 0.25
        val base = bestA
        a = base - 1.0
        while (a <= base + 1.0 + 1e-6) {
            val sc = score(a)
            if (sc > bestScore) { bestScore = sc; bestA = a }
            a += step
        }
        step = 0.0
        bin.release()
        return bestA
    }

    @Suppress("unused")
    private val o = Point()
}
