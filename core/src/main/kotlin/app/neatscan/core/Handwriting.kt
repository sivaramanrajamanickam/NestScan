package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class TidyOptions(
    /** Rotate each written line so it sits level. */
    val straighten: Boolean = true,
    /** Line every row up on one left margin (big indents such as paragraphs are kept). */
    val alignLeft: Boolean = true,
    /** Same distance between all lines. */
    val evenSpacing: Boolean = true,
    /** Drop ruled exercise-book lines so moved writing doesn't clash with them. */
    val removeRuledLines: Boolean = true,
    /** 1.0 = typical spacing of the original. */
    val spacing: Double = 1.0,
)

/**
 * Tidies handwriting without redrawing it: every pen stroke is copied pixel-for-pixel
 * from the original. Only whole lines move (straightened, aligned, evenly spaced), so the
 * writing stays the writer's own.
 */
object Handwriting {

    private class Line(
        val comps: MutableList<Int>,
        var top: Int, var bottom: Int, var left: Int, var right: Int,
    )

    fun tidy(src: Mat, opt: TidyOptions = TidyOptions()): Mat {
        val img = Enhance.toBgr(src)
        val W = img.cols(); val H = img.rows()
        val norm = Enhance.removeShadows(img, 1.0)
        val gray = Enhance.toGray(norm)
        // ink = darker than the paper
        val ink = Mat()
        val block = (max(W, H) / 30).let { if (it % 2 == 0) it + 1 else it }.coerceIn(21, 151)
        Imgproc.adaptiveThreshold(gray, ink, 255.0, Imgproc.ADAPTIVE_THRESH_MEAN_C, Imgproc.THRESH_BINARY_INV, block, 18.0)
        val loose = Mat()
        Imgproc.threshold(gray, loose, 200.0, 255.0, Imgproc.THRESH_BINARY_INV)
        Core.bitwise_and(ink, loose, ink)
        loose.release()

        if (opt.removeRuledLines) {
            val lines = Mat()
            val hk = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(max(40.0, W / 6.0), 1.0))
            Imgproc.morphologyEx(ink, lines, Imgproc.MORPH_OPEN, hk)
            val vk = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(1.0, max(40.0, H / 6.0)))
            val vlines = Mat()
            Imgproc.morphologyEx(ink, vlines, Imgproc.MORPH_OPEN, vk)
            Core.bitwise_or(lines, vlines, lines)
            Imgproc.dilate(lines, lines, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(1.0, 3.0)))
            Core.subtract(ink, lines, ink)
            lines.release(); vlines.release()
        }

        val labels = Mat(); val stats = Mat(); val cents = Mat()
        val n = Imgproc.connectedComponentsWithStats(ink, labels, stats, cents, 8, CvType.CV_32S)
        if (n <= 2) {
            listOf(norm, gray, ink, labels, stats, cents).forEach { it.release() }
            return img
        }
        val st = IntArray(n * 5)
        stats.get(0, 0, st)
        fun sx(i: Int) = st[i * 5]
        fun sy(i: Int) = st[i * 5 + 1]
        fun sw(i: Int) = st[i * 5 + 2]
        fun sh(i: Int) = st[i * 5 + 3]
        fun sa(i: Int) = st[i * 5 + 4]
        val minArea = max(3, (W * H / 1_500_000.0 * 4).roundToInt())
        val keep = BooleanArray(n) { it > 0 && sa(it) >= minArea }
        val heights = (1 until n).filter { keep[it] && sa(it) > minArea * 3 }.map { sh(it) }.sorted()
        if (heights.isEmpty()) {
            listOf(norm, gray, ink, labels, stats, cents).forEach { it.release() }
            return img
        }
        val xHeight = heights[heights.size / 2].coerceAtLeast(4)

        // Group strokes into words (horizontal smear), then track words left-to-right into lines
        val smear = Mat()
        Imgproc.dilate(ink, smear, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(max(3.0, xHeight * 0.9), 1.0)))
        val bl = Mat(); val bst = Mat(); val bc = Mat()
        val bn = Imgproc.connectedComponentsWithStats(smear, bl, bst, bc, 8, CvType.CV_32S)
        val bs = IntArray(bn * 5); bst.get(0, 0, bs)
        val labArr = IntArray(W * H); labels.get(0, 0, labArr)
        val blobArr = IntArray(W * H); bl.get(0, 0, blobArr)
        val compBlob = IntArray(n) { -1 }
        // ink centroid of every word (robust against tall ascenders/descenders)
        val sumX = DoubleArray(bn); val sumY = DoubleArray(bn); val cnt = IntArray(bn)
        for (i in labArr.indices) {
            val c = labArr[i]
            if (c > 0) {
                val b = blobArr[i]
                if (compBlob[c] < 0) compBlob[c] = b
                if (keep[c]) { sumX[b] += (i % W).toDouble(); sumY[b] += (i / W).toDouble(); cnt[b]++ }
            }
        }
        class Word(val id: Int, val left: Int, val right: Int, val cx: Double, val cy: Double, val h: Int)
        val words = (1 until bn).filter { cnt[it] > 0 }.map {
            Word(it, bs[it * 5], bs[it * 5] + bs[it * 5 + 2], sumX[it] / cnt[it], sumY[it] / cnt[it], bs[it * 5 + 3])
        }.sortedBy { it.left }
        val wordHeights = words.map { it.h }.sorted()
        val wordH = if (wordHeights.isNotEmpty()) wordHeights[wordHeights.size / 2] else xHeight
        val tol = max(4.0, wordH * 0.5)
        class Track(val words: MutableList<Word>)
        val tracks = ArrayList<Track>()
        for (wd in words) {
            var best: Track? = null; var bestDy = Double.MAX_VALUE
            for (t in tracks) {
                val last = t.words.last()
                val gap = wd.left - last.right
                if (gap > wordH * 10 || gap < -wordH * 2) continue
                val slope = if (t.words.size >= 2) {
                    val f = t.words.first()
                    ((last.cy - f.cy) / (last.cx - f.cx).coerceAtLeast(1.0)).coerceIn(-0.25, 0.25)
                } else 0.0
                val predicted = last.cy + slope * (wd.cx - last.cx)
                val dy = abs(wd.cy - predicted)
                if (dy < tol && dy < bestDy) { bestDy = dy; best = t }
            }
            if (best == null) tracks += Track(mutableListOf(wd)) else best.words += wd
        }
        val blobLine = IntArray(bn) { -1 }
        val lines = ArrayList<Line>()
        for ((ti, t) in tracks.withIndex()) {
            lines += Line(mutableListOf(), 0, 0, 0, 0)
            for (wd in t.words) blobLine[wd.id] = ti
        }
        for (c in 1 until n) if (keep[c] && compBlob[c] > 0) {
            val li = blobLine[compBlob[c]]
            if (li >= 0) lines[li].comps += c
        }
        lines.removeAll { it.comps.isEmpty() }
        // drop specks that would otherwise become their own "line" (ruled-line leftovers, dust)
        val inkPer = lines.map { l -> l.comps.sumOf { sa(it) } }
        val medInk = inkPer.sorted().getOrElse(inkPer.size / 2) { 0 }
        val keepLine = lines.indices.filter { i ->
            val l = lines[i]
            val width = l.comps.maxOf { sx(it) + sw(it) } - l.comps.minOf { sx(it) }
            !(inkPer[i] < medInk * 0.06 && width < xHeight * 2)
        }.toSet()
        val kept = lines.filterIndexed { i, _ -> i in keepLine }
        lines.clear(); lines.addAll(kept)
        if (lines.isEmpty()) {
            listOf(norm, gray, ink, labels, stats, cents, smear, bl, bst, bc).forEach { it.release() }
            return img
        }
        // recompute exact boxes from strokes
        for (l in lines) {
            l.left = l.comps.minOf { sx(it) }; l.right = l.comps.maxOf { sx(it) + sw(it) }
            l.top = l.comps.minOf { sy(it) }; l.bottom = l.comps.maxOf { sy(it) + sh(it) }
        }
        lines.sortBy { (it.top + it.bottom) / 2 }

        val paper = BackgroundFill.paperColour(img, Mat(H, W, CvType.CV_8UC1, Scalar(255.0)))
        val canvasPieces = ArrayList<Piece>()
        for (l in lines) {
            val pad = max(2, xHeight / 4)
            val x0 = (l.left - pad).coerceAtLeast(0); val y0 = (l.top - pad).coerceAtLeast(0)
            val x1 = (l.right + pad).coerceAtMost(W); val y1 = (l.bottom + pad).coerceAtMost(H)
            val rect = Rect(x0, y0, x1 - x0, y1 - y0)
            val patch = Mat(img, rect).clone()
            // alpha: this line's strokes only, softened
            val alpha = Mat.zeros(rect.height, rect.width, CvType.CV_8UC1)
            val set = HashSet(l.comps)
            val ab = ByteArray(rect.width * rect.height)
            for (yy in 0 until rect.height) {
                val rowBase = (y0 + yy) * W
                for (xx in 0 until rect.width) {
                    if (labArr[rowBase + x0 + xx] in set) ab[yy * rect.width + xx] = 255.toByte()
                }
            }
            alpha.put(0, 0, ab)
            Imgproc.dilate(alpha, alpha, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0)))
            Imgproc.GaussianBlur(alpha, alpha, Size(3.0, 3.0), 0.0)

            // slope from ink centroids of narrow vertical slices of this line
            var angle = 0.0
            if (opt.straighten && (l.right - l.left) > xHeight * 4) {
                val chunk = max(4, xHeight)
                val xs = ArrayList<Double>(); val ys = ArrayList<Double>(); val ws = ArrayList<Double>()
                var cx0 = 0
                while (cx0 < rect.width) {
                    var sy = 0.0; var c = 0
                    val cx1 = min(rect.width, cx0 + chunk)
                    for (yy in 0 until rect.height) for (xx in cx0 until cx1) {
                        if (ab[yy * rect.width + xx] != 0.toByte()) { sy += yy; c++ }
                    }
                    if (c > 3) { xs += (cx0 + cx1) / 2.0; ys += sy / c; ws += c.toDouble() }
                    cx0 = cx1
                }
                if (xs.size >= 3) angle = Math.toDegrees(atan(weightedSlope(xs, ys, ws))).coerceIn(-12.0, 12.0)
            }
            var p = patch; var a = alpha
            if (abs(angle) > 0.3) {
                val grown = growForRotation(patch, alpha, angle, paper)
                p = grown.first; a = grown.second
                patch.release(); alpha.release()
            }
            // anchor = ink centre of mass of the (straightened) line
            val mo = Imgproc.moments(a, false)
            val anchor = if (mo.m00 > 0) (mo.m01 / mo.m00).roundToInt() else a.rows() / 2
            val extraY = (p.rows() - rect.height) / 2
            val baseline = anchor - extraY
            canvasPieces += Piece(p, a, x0 - (p.cols() - rect.width) / 2, y0 - extraY, baseline + extraY, l.left)
        }

        // Layout
        val origBaselines = canvasPieces.map { it.y + it.baseline }
        val gaps = origBaselines.zipWithNext { a, b -> b - a }.filter { it > xHeight }.sorted()
        val typicalGap = if (gaps.isNotEmpty()) gaps[gaps.size / 2] else (xHeight * 3)
        val gap = (typicalGap * opt.spacing).roundToInt().coerceAtLeast((xHeight * 1.1).roundToInt())
        val lefts = canvasPieces.map { it.inkLeft }.sorted()
        val margin = lefts[(lefts.size * 0.2).toInt().coerceAtMost(lefts.size - 1)]
        var nextBaseline = canvasPieces.first().let { it.y + it.baseline }
        var prevBaseline = Int.MIN_VALUE
        val placed = ArrayList<Pair<Piece, Point>>()
        var maxBottom = 0
        for ((i, pc) in canvasPieces.withIndex()) {
            var dx = 0
            if (opt.alignLeft) {
                val indent = pc.inkLeft - margin
                // keep real indents (paragraph starts, centred titles); flatten wobble
                dx = if (indent in -xHeight * 3..xHeight * 3) margin - pc.inkLeft else 0
            }
            val baselineY = if (opt.evenSpacing) {
                if (i == 0) nextBaseline else {
                    val orig = origBaselines[i] - origBaselines[i - 1]
                    // a much bigger gap in the original is a paragraph break: keep it (scaled)
                    val g = if (orig > typicalGap * 1.7) (gap * 1.6).roundToInt() else gap
                    prevBaseline + g
                }
            } else origBaselines[i]
            prevBaseline = baselineY
            val px = pc.x + dx
            val py = baselineY - pc.baseline
            placed += pc to Point(px.toDouble(), py.toDouble())
            maxBottom = max(maxBottom, py + pc.p.rows())
        }
        val outH = max(H, maxBottom + xHeight * 2)
        val canvas = Mat(outH, W, CvType.CV_8UC3, paper)
        for ((pc, pos) in placed) composite(canvas, pc.p, pc.a, pos.x.toInt(), pos.y.toInt())
        canvasPieces.forEach { it.p.release(); it.a.release() }
        listOf(norm, gray, ink, labels, stats, cents, smear, bl, bst, bc, img).forEach { it.release() }
        return canvas
    }

    private class Piece(val p: Mat, val a: Mat, val x: Int, val y: Int, val baseline: Int, val inkLeft: Int)

    private fun weightedSlope(xs: List<Double>, ys: List<Double>, ws: List<Double>): Double {
        // robust: fit, drop the worst 25% (descenders), fit again
        fun fit(idx: List<Int>): Pair<Double, Double> {
            var sw = 0.0; var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
            for (i in idx) { val w = ws[i]; sw += w; sx += w * xs[i]; sy += w * ys[i]; sxx += w * xs[i] * xs[i]; sxy += w * xs[i] * ys[i] }
            val d = sw * sxx - sx * sx
            if (abs(d) < 1e-9) return 0.0 to (sy / sw)
            val m = (sw * sxy - sx * sy) / d
            return m to ((sy - m * sx) / sw)
        }
        val all = xs.indices.toList()
        val (m1, b1) = fit(all)
        val res = all.sortedBy { abs(ys[it] - (m1 * xs[it] + b1)) }
        val kept = res.take(max(3, (res.size * 0.75).toInt()))
        return fit(kept).first
    }

    private fun growForRotation(patch: Mat, alpha: Mat, angle: Double, paper: Scalar): Pair<Mat, Mat> {
        val w = patch.cols(); val h = patch.rows()
        val rad = Math.toRadians(abs(angle))
        val nh = (h * kotlin.math.cos(rad) + w * kotlin.math.sin(rad)).roundToInt()
        val nw = (w * kotlin.math.cos(rad) + h * kotlin.math.sin(rad)).roundToInt()
        val m = Imgproc.getRotationMatrix2D(Point(w / 2.0, h / 2.0), angle, 1.0)
        // shift so the result is centred in the new size
        m.put(0, 2, m.get(0, 2)[0] + (nw - w) / 2.0)
        m.put(1, 2, m.get(1, 2)[0] + (nh - h) / 2.0)
        val p2 = Mat(); val a2 = Mat()
        Imgproc.warpAffine(patch, p2, m, Size(nw.toDouble(), nh.toDouble()), Imgproc.INTER_CUBIC, Core.BORDER_CONSTANT, paper)
        Imgproc.warpAffine(alpha, a2, m, Size(nw.toDouble(), nh.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(0.0))
        m.release()
        return p2 to a2
    }

    private fun composite(canvas: Mat, patch: Mat, alpha: Mat, x: Int, y: Int) {
        val cx0 = max(0, x); val cy0 = max(0, y)
        val cx1 = min(canvas.cols(), x + patch.cols()); val cy1 = min(canvas.rows(), y + patch.rows())
        if (cx1 <= cx0 || cy1 <= cy0) return
        val r = Rect(cx0, cy0, cx1 - cx0, cy1 - cy0)
        val pr = Rect(cx0 - x, cy0 - y, r.width, r.height)
        val dst = Mat(canvas, r)
        val src = Mat(patch, pr)
        val al = Mat(); Mat(alpha, pr).convertTo(al, CvType.CV_32F, 1.0 / 255)
        // multiply-style composite: ink can only darken the paper
        val blended = Mat()
        BackgroundFill.blend(src, dst, al, blended)
        val darker = Mat(); Core.min(blended, dst, darker)
        darker.copyTo(dst)
        al.release(); blended.release(); darker.release()
    }
}
