package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Flattens bent, curled or folded pages using the page's own outline.
 * After the perspective warp, a curled page still has bowed edges. For every column we
 * find where the page really starts and ends and stretch it back to a straight line
 * (and the same for every row). Only smooth, clearly-curved edges are corrected, so
 * flat pages are never touched.
 */
object Dewarp {
    class Result(val image: Mat, val mask: Mat)

    fun flattenByOutline(img: Mat, mask: Mat): Result? {
        val W = img.cols(); val H = img.rows()
        val aw = min(400, W)
        val ah = max(8, (H * aw.toDouble() / W).roundToInt())
        val small = Mat()
        Imgproc.resize(mask, small, Size(aw.toDouble(), ah.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        val data = ByteArray(aw * ah)
        small.get(0, 0, data)
        small.release()
        fun on(x: Int, y: Int) = (data[y * aw + x].toInt() and 0xFF) > 127

        val maxDevY = (ah * 0.12).toInt()
        val maxDevX = (aw * 0.12).toInt()
        val top = DoubleArray(aw) { Double.NaN }
        val bottom = DoubleArray(aw) { Double.NaN }
        for (x in 0 until aw) {
            var t = -1
            for (y in 0..maxDevY) if (on(x, y)) { t = y; break }
            var b = -1
            for (y in ah - 1 downTo ah - 1 - maxDevY) if (on(x, y)) { b = y; break }
            if (t >= 0) top[x] = t.toDouble()
            if (b >= 0) bottom[x] = b.toDouble() + 1
        }
        val left = DoubleArray(ah) { Double.NaN }
        val right = DoubleArray(ah) { Double.NaN }
        for (y in 0 until ah) {
            var l = -1
            for (x in 0..maxDevX) if (on(x, y)) { l = x; break }
            var r = -1
            for (x in aw - 1 downTo aw - 1 - maxDevX) if (on(x, y)) { r = x; break }
            if (l >= 0) left[y] = l.toDouble()
            if (r >= 0) right[y] = r.toDouble() + 1
        }
        val topC = smoothCurve(top, 0.0, ah)
        val botC = smoothCurve(bottom, ah.toDouble(), ah)
        val leftC = smoothCurve(left, 0.0, aw)
        val rightC = smoothCurve(right, aw.toDouble(), aw)
        if (topC == null && botC == null && leftC == null && rightC == null) return null

        val sx = W.toDouble() / aw
        val sy = H.toDouble() / ah
        val mapX = Mat(H, W, CvType.CV_32FC1)
        val mapY = Mat(H, W, CvType.CV_32FC1)
        val rowX = FloatArray(W)
        val rowY = FloatArray(W)
        // pre-compute per-column top/bottom and per-row left/right in full resolution
        val tFull = DoubleArray(W) { x -> (topC?.let { interp(it, x / sx) } ?: 0.0) * sy }
        val bFull = DoubleArray(W) { x -> (botC?.let { interp(it, x / sx) } ?: ah.toDouble()) * sy }
        for (y in 0 until H) {
            val v = y / (H - 1.0).coerceAtLeast(1.0)
            val l = (leftC?.let { interp(it, y / sy) } ?: 0.0) * sx
            val r = (rightC?.let { interp(it, y / sy) } ?: aw.toDouble()) * sx
            for (x in 0 until W) {
                val u = x / (W - 1.0).coerceAtLeast(1.0)
                rowX[x] = (l + u * (r - 1 - l)).toFloat()
                rowY[x] = (tFull[x] + v * (bFull[x] - 1 - tFull[x])).toFloat()
            }
            mapX.put(y, 0, rowX)
            mapY.put(y, 0, rowY)
        }
        val out = Mat()
        Imgproc.remap(img, out, mapX, mapY, Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        val outMask = Mat()
        Imgproc.remap(mask, outMask, mapX, mapY, Imgproc.INTER_NEAREST, Core.BORDER_CONSTANT)
        mapX.release(); mapY.release()
        return Result(out, outMask)
    }

    /**
     * Fills gaps, smooths, and returns the curve only if it is meaningfully curved.
     * Corners that are torn away (short gaps) are bridged; edges with large holes are ignored.
     */
    private fun smoothCurve(raw: DoubleArray, straight: Double, span: Int): DoubleArray? {
        val n = raw.size
        val valid = raw.count { !it.isNaN() }
        if (valid < n * 0.7) return null
        val filled = raw.copyOf()
        // linear fill of gaps
        var lastIdx = -1
        for (i in 0 until n) {
            if (!filled[i].isNaN()) {
                if (lastIdx >= 0 && i - lastIdx > 1) {
                    for (j in lastIdx + 1 until i) {
                        val t = (j - lastIdx).toDouble() / (i - lastIdx)
                        filled[j] = filled[lastIdx] * (1 - t) + filled[i] * t
                    }
                } else if (lastIdx < 0) {
                    for (j in 0 until i) filled[j] = filled[i]
                }
                lastIdx = i
            }
        }
        if (lastIdx < n - 1 && lastIdx >= 0) for (j in lastIdx + 1 until n) filled[j] = filled[lastIdx]
        // median filter (removes notches from torn bits) then moving average
        val med = DoubleArray(n) { i ->
            val a = max(0, i - 7); val b = min(n - 1, i + 7)
            val window = (a..b).map { filled[it] }.sorted()
            window[window.size / 2]
        }
        val k = max(5, n / 25)
        val avg = DoubleArray(n) { i ->
            val a = max(0, i - k); val b = min(n - 1, i + k)
            var s = 0.0
            for (j in a..b) s += med[j]
            s / (b - a + 1)
        }
        // Deviation from a straight line between the ends
        var maxDev = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / (n - 1)
            val line = avg[0] * (1 - t) + avg[n - 1] * t
            maxDev = max(maxDev, abs(avg[i] - line))
        }
        val offset = avg.map { abs(it - straight) }.average()
        val threshold = span * 0.006
        if (maxDev < threshold && offset < threshold) return null
        return avg
    }

    private fun interp(arr: DoubleArray, pos: Double): Double {
        val p = pos.coerceIn(0.0, arr.size - 1.0)
        val i = p.toInt()
        val j = min(arr.size - 1, i + 1)
        val t = p - i
        return arr[i] * (1 - t) + arr[j] * t
    }
}
