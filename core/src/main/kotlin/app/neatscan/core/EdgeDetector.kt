package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Result of a page search.
 * @param quad corners in normalised (0..1) image coordinates
 * @param outline the raw page outline (normalised, simplified), which follows curved or
 *        torn edges; used later to find areas that are not part of the page
 * @param confidence 0 = nothing found (full frame returned), 1 = very sure
 */
data class Detection(val quad: Quad, val outline: List<Pt>, val confidence: Double)

/**
 * Finds the document in a photo. Several independent edge maps are tried and the best
 * convex quadrilateral wins, which makes it work on tricky backgrounds (wood, cloth,
 * white tables) far better than a single Canny pass.
 */
object EdgeDetector {
    private const val WORK_SIZE = 640.0

    fun detect(src: Mat, cardMode: Boolean = false): Detection {
        val scale = min(1.0, WORK_SIZE / max(src.cols(), src.rows()))
        val small = Mat()
        if (scale < 1.0) Imgproc.resize(src, small, Size(), scale, scale, Imgproc.INTER_AREA) else src.copyTo(small)
        val w = small.cols().toDouble()
        val h = small.rows().toDouble()
        val imgArea = w * h

        val gray = Mat()
        when (small.channels()) {
            1 -> small.copyTo(gray)
            4 -> Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY)
            else -> Imgproc.cvtColor(small, gray, Imgproc.COLOR_BGR2GRAY)
        }

        val maps = buildEdgeMaps(small, gray)
        val grad = gradientMagnitude(small)
        var best: Candidate? = null
        for ((mapIndex, map) in maps.withIndex()) {
            val c = bestQuad(map, imgArea, w, h, mapIndex, cardMode, grad)
            if (c != null && (best == null || c.score > best.score)) best = c
            map.release()
        }
        gray.release(); small.release()

        val b = best ?: return Detection(Quad.FULL, Quad.FULL.points, 0.0)
        val q = b.quad.scale(1.0 / w, 1.0 / h)
        val outline = b.outline.map { Pt(it.x / w, it.y / h) }
        val conf = b.support.coerceIn(0.0, 1.0)
        return Detection(q, outline, conf)
    }

    private class Candidate(val quad: Quad, val outline: List<Pt>, val score: Double, val support: Double)

    /** Per-pixel gradient strength (max over colour channels), as a float array. */
    private class Grad(val w: Int, val h: Int, val v: FloatArray, val threshold: Float)

    private fun gradientMagnitude(img: Mat): Grad {
        val blur = Mat(); Imgproc.GaussianBlur(img, blur, Size(3.0, 3.0), 0.0)
        val gx = Mat(); val gy = Mat()
        Imgproc.Sobel(blur, gx, CvType.CV_32F, 1, 0)
        Imgproc.Sobel(blur, gy, CvType.CV_32F, 0, 1)
        val mag = Mat(); Core.magnitude(gx, gy, mag)
        val ch = mag.channels()
        val all = FloatArray((mag.total() * ch).toInt()); mag.get(0, 0, all)
        val n = mag.total().toInt()
        val v = FloatArray(n) { i -> var m = 0f; for (c in 0 until ch) m = max(m, all[i * ch + c]); m }
        val sorted = v.copyOf().also { it.sort() }
        val thr = max(40f, sorted[(n * 0.85).toInt()])
        blur.release(); gx.release(); gy.release(); mag.release()
        return Grad(img.cols(), img.rows(), v, thr)
    }

    /** Fraction of each side that runs along a real edge; returns the weakest side's score and the mean. */
    private fun edgeSupport(q: Quad, g: Grad): Pair<Double, Double> {
        val sides = listOf(q.tl to q.tr, q.tr to q.br, q.br to q.bl, q.bl to q.tl)
        val scores = sides.map { (a, b) ->
            val len = a.dist(b)
            val n = max(10, (len / 3).toInt())
            var hit = 0; var total = 0
            for (i in 1 until n) {
                val t = i.toDouble() / n
                val x = a.x + (b.x - a.x) * t
                val y = a.y + (b.y - a.y) * t
                // points on the frame border cannot be checked (and are not an edge)
                if (x < 2 || y < 2 || x > g.w - 3 || y > g.h - 3) { total++; continue }
                total++
                var found = false
                loop@ for (dy in -2..2) for (dx in -2..2) {
                    val xi = (x + dx).toInt(); val yi = (y + dy).toInt()
                    if (xi in 0 until g.w && yi in 0 until g.h && g.v[yi * g.w + xi] >= g.threshold) { found = true; break@loop }
                }
                if (found) hit++
            }
            hit.toDouble() / max(1, total)
        }
        return scores.min() to scores.average()
    }

    private fun buildEdgeMaps(colour: Mat, gray: Mat): List<Mat> {
        val maps = ArrayList<Mat>()
        val blurred = Mat()
        Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))

        // 1) Canny on gray, thresholds from the median brightness
        val median = medianOf(blurred)
        val lo = max(10.0, 0.66 * median)
        val hi = min(255.0, max(lo + 30, 1.33 * median))
        val canny = Mat()
        Imgproc.Canny(blurred, canny, lo * 0.5, hi * 0.6)
        Imgproc.dilate(canny, canny, kernel, Point(-1.0, -1.0), 2)
        Imgproc.morphologyEx(canny, canny, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)
        maps += canny

        // 2) Otsu: paper is usually brighter than what it lies on
        val otsu = Mat()
        Imgproc.threshold(blurred, otsu, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
        val big = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        Imgproc.morphologyEx(otsu, otsu, Imgproc.MORPH_CLOSE, big)
        Imgproc.morphologyEx(otsu, otsu, Imgproc.MORPH_OPEN, big)
        maps += otsu

        // 3) Saturation / colour gradient: catches white paper on a white-ish but tinted desk
        if (colour.channels() >= 3) {
            val hsv = Mat()
            val bgr = Mat()
            if (colour.channels() == 4) Imgproc.cvtColor(colour, bgr, Imgproc.COLOR_RGBA2BGR) else colour.copyTo(bgr)
            Imgproc.cvtColor(bgr, hsv, Imgproc.COLOR_BGR2HSV)
            val ch = ArrayList<Mat>()
            Core.split(hsv, ch)
            val grad = Mat()
            val sat = ch[1]
            Imgproc.GaussianBlur(sat, sat, Size(7.0, 7.0), 0.0)
            Imgproc.morphologyEx(sat, grad, Imgproc.MORPH_GRADIENT, kernel)
            val satEdges = Mat()
            Imgproc.threshold(grad, satEdges, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
            Imgproc.dilate(satEdges, satEdges, kernel, Point(-1.0, -1.0), 1)
            maps += satEdges
            ch.forEach { it.release() }; hsv.release(); bgr.release(); grad.release()
        }

        // 4) Morphological gradient of gray (soft, low-contrast edges)
        val mg = Mat()
        Imgproc.morphologyEx(blurred, mg, Imgproc.MORPH_GRADIENT, kernel)
        Imgproc.threshold(mg, mg, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
        Imgproc.morphologyEx(mg, mg, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)
        maps += mg

        blurred.release()
        return maps
    }

    private fun bestQuad(bin: Mat, imgArea: Double, w: Double, h: Double, mapIndex: Int, cardMode: Boolean, grad: Grad): Candidate? {
        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(bin.clone(), contours, hier, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        val minArea = imgArea * (if (cardMode) 0.08 else 0.12)
        val sorted = contours.filter { Imgproc.contourArea(it) > minArea }
            .sortedByDescending { Imgproc.contourArea(it) }
            .take(6)
        var best: Candidate? = null
        for (c in sorted) {
            val c2f = MatOfPoint2f(*c.toArray())
            val hullIdx = org.opencv.core.MatOfInt()
            Imgproc.convexHull(c, hullIdx)
            val pts = c.toArray()
            val hullPts = hullIdx.toArray().map { pts[it] }
            val hull2f = MatOfPoint2f(*hullPts.toTypedArray())
            val peri = Imgproc.arcLength(hull2f, true)
            var quad: Quad? = null
            for (eps in doubleArrayOf(0.015, 0.02, 0.03, 0.04, 0.05, 0.07)) {
                val approx = MatOfPoint2f()
                Imgproc.approxPolyDP(hull2f, approx, eps * peri, true)
                if (approx.rows() == 4) {
                    quad = Quad.orderCorners(approx.toArray().map { Pt(it.x, it.y) })
                    break
                }
            }
            var penalty = 1.0
            if (quad == null) {
                // Fall back to the minimum-area rectangle if the shape is rectangular enough
                val rr = Imgproc.minAreaRect(c2f)
                val rp = arrayOfNulls<Point>(4)
                rr.points(rp)
                val rectArea = rr.size.area()
                val fill = Imgproc.contourArea(c) / max(rectArea, 1.0)
                if (fill < 0.82) continue
                quad = Quad.orderCorners(rp.map { Pt(it!!.x.coerceIn(0.0, w), it.y.coerceIn(0.0, h)) })
                penalty = 0.75
            }
            if (!quad.isConvex() || quad.minAngleDeg() < 45) continue
            val area = quad.area()
            if (area < minArea) continue
            // How well the contour actually fills the quad
            val fill = (Imgproc.contourArea(c) / area).coerceAtMost(1.0)
            if (fill < 0.7) continue
            // Quads that hug the whole frame are usually the frame itself, not the paper
            val touches = quad.points.count { it.x < 3 || it.y < 3 || it.x > w - 4 || it.y > h - 4 }
            val framePenalty = if (touches >= 3 && area > imgArea * 0.97) 0.4 else 1.0
            val mapWeight = when (mapIndex) { 0 -> 1.0; 1 -> 0.97; 2 -> 0.9; else -> 0.85 }
            val (minSide, meanSide) = edgeSupport(quad, grad)
            if (minSide < 0.25 && !(touches >= 2)) continue
            val support = 0.5 * minSide + 0.5 * meanSide
            var score = area * fill * penalty * framePenalty * mapWeight * (0.2 + support * support)
            if (cardMode) {
                val ratio = cardRatio(quad)
                val target = 85.6 / 53.98
                score *= (1.0 - min(0.6, kotlin.math.abs(ratio - target) / target))
            }
            if (best == null || score > best.score) {
                best = Candidate(quad, simplifyOutline(c, peri), score, support)
            }
        }
        contours.forEach { it.release() }
        return best
    }

    private fun cardRatio(q: Quad): Double {
        val wAvg = (q.tl.dist(q.tr) + q.bl.dist(q.br)) / 2
        val hAvg = (q.tl.dist(q.bl) + q.tr.dist(q.br)) / 2
        return max(wAvg, hAvg) / max(1.0, min(wAvg, hAvg))
    }

    private fun simplifyOutline(c: MatOfPoint, peri: Double): List<Pt> {
        val approx = MatOfPoint2f()
        Imgproc.approxPolyDP(MatOfPoint2f(*c.toArray()), approx, 0.002 * peri, true)
        val pts = approx.toArray().map { Pt(it.x, it.y) }
        if (pts.size <= 400) return pts
        val step = pts.size / 400.0
        return List(400) { pts[(it * step).toInt()] }
    }

    internal fun medianOf(gray: Mat): Double {
        val hist = IntArray(256)
        val data = ByteArray((gray.total() * gray.channels()).toInt())
        gray.get(0, 0, data)
        for (b in data) hist[b.toInt() and 0xFF]++
        val half = data.size / 2
        var acc = 0
        for (i in 0 until 256) { acc += hist[i]; if (acc >= half) return i.toDouble() }
        return 127.0
    }

    @Suppress("unused")
    private fun emptyMask(w: Int, h: Int) = Mat.zeros(h, w, CvType.CV_8UC1)
}
