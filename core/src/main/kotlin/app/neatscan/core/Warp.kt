package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class Warped(val image: Mat, val pageMask: Mat) {
    fun release() { image.release(); pageMask.release() }
}

object Warp {
    /**
     * Straightens the page: maps [quad] (normalised) to an upright rectangle.
     * The page mask marks pixels that really belong to the page (from [outline]);
     * the rest (torn or folded corners, desk peeking in) can be filled later.
     * @param forcedAspect width/height to force (e.g. ID cards), or null to estimate it
     */
    fun warp(src: Mat, quad: Quad, outline: List<Pt>?, maxSide: Int, forcedAspect: Double? = null): Warped {
        val w = src.cols().toDouble()
        val h = src.rows().toDouble()
        val q = quad.scale(w, h)
        val topW = q.tl.dist(q.tr)
        val botW = q.bl.dist(q.br)
        val leftH = q.tl.dist(q.bl)
        val rightH = q.tr.dist(q.br)
        var outW = max(topW, botW)
        var outH = max(leftH, rightH)
        val naive = outW / max(outH, 1.0)
        val aspect = forcedAspect ?: PerspectiveMath.estimateAspect(q, w, h)
            ?.takeIf { abs(it - naive) / naive < 0.3 } ?: naive
        // keep the area roughly, honour the aspect ratio
        val area = outW * outH
        outW = sqrt(area * aspect)
        outH = outW / aspect
        val s = min(1.0, maxSide / max(outW, outH))
        val ow = max(8, (outW * s).roundToInt())
        val oh = max(8, (outH * s).roundToInt())

        val srcPts = MatOfPoint2f(
            Point(q.tl.x, q.tl.y), Point(q.tr.x, q.tr.y), Point(q.br.x, q.br.y), Point(q.bl.x, q.bl.y)
        )
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0), Point(ow - 1.0, 0.0), Point(ow - 1.0, oh - 1.0), Point(0.0, oh - 1.0)
        )
        val m = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val out = Mat()
        Imgproc.warpPerspective(
            src, out, m, Size(ow.toDouble(), oh.toDouble()),
            Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE
        )

        val mask: Mat
        if (outline != null && outline.size >= 3) {
            val srcMask = Mat.zeros(src.rows(), src.cols(), CvType.CV_8UC1)
            val poly = MatOfPoint(*outline.map { Point(it.x * w, it.y * h) }.toTypedArray())
            Imgproc.fillPoly(srcMask, listOf(poly), Scalar(255.0))
            mask = Mat()
            Imgproc.warpPerspective(
                srcMask, mask, m, Size(ow.toDouble(), oh.toDouble()),
                Imgproc.INTER_NEAREST, Core.BORDER_CONSTANT, Scalar(0.0)
            )
            srcMask.release()
            // A handful of stray pixels on the border are not worth filling
            val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
            Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, k)
        } else {
            mask = Mat(oh, ow, CvType.CV_8UC1, Scalar(255.0))
        }
        m.release()
        return Warped(out, mask)
    }

    /** Rotates by a multiple of 90 degrees clockwise. */
    fun rotate90(src: Mat, times: Int): Mat {
        val t = ((times % 4) + 4) % 4
        if (t == 0) return src.clone()
        val out = Mat()
        val code = when (t) {
            1 -> Core.ROTATE_90_CLOCKWISE
            2 -> Core.ROTATE_180
            else -> Core.ROTATE_90_COUNTERCLOCKWISE
        }
        Core.rotate(src, out, code)
        return out
    }

    /** Small-angle rotation (deskew) keeping the size; edges are replicated. */
    fun rotateSmall(src: Mat, degrees: Double, border: Int = Core.BORDER_REPLICATE, borderValue: Scalar = Scalar(0.0, 0.0, 0.0)): Mat {
        if (abs(degrees) < 0.05) return src.clone()
        val c = Point(src.cols() / 2.0, src.rows() / 2.0)
        val m = Imgproc.getRotationMatrix2D(c, degrees, 1.0)
        val out = Mat()
        Imgproc.warpAffine(src, out, m, src.size(), Imgproc.INTER_LINEAR, border, borderValue)
        m.release()
        return out
    }
}
