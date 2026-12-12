package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class FillMode(val label: String) {
    NONE("Keep"),
    SMART("Smart texture"),
    PAPER("Paper colour"),
    WHITE("White"),
    CUSTOM("Custom colour"),
}

/**
 * Fills the parts of the straightened image that are not the page (desk showing through
 * a torn or folded corner, a thumb, the table at a crooked edge).
 */
object BackgroundFill {

    /**
     * Finds non-page areas that touch the border: pixels whose colour is far from the
     * paper colour and that are connected to the image edge. Returns a page mask
     * (255 = page). Combined with the outline mask from detection.
     */
    fun estimatePageMask(img: Mat, outlineMask: Mat?): Mat {
        val W = img.cols(); val H = img.rows()
        val s = min(1.0, 420.0 / max(W, H))
        val small = Mat(); Imgproc.resize(img, small, Size(), s, s, Imgproc.INTER_AREA)
        val bgr = Enhance.toBgr(small); small.release()
        val lab = Mat(); Imgproc.cvtColor(bgr, lab, Imgproc.COLOR_BGR2Lab)
        val w = lab.cols(); val h = lab.rows()
        // paper colour from the centre 60%
        val centre = Mat(lab, Rect((w * 0.2).toInt(), (h * 0.2).toInt(), max(1, (w * 0.6).toInt()), max(1, (h * 0.6).toInt())))
        val paper = Enhance.medianColor(centre, null)
        val px = ByteArray(w * h * 3); lab.get(0, 0, px)
        lab.release(); bgr.release()
        // background candidates: colour distance large
        val cand = BooleanArray(w * h)
        for (i in 0 until w * h) {
            val dl = (px[i * 3].toInt() and 0xFF) - paper.`val`[0]
            val da = (px[i * 3 + 1].toInt() and 0xFF) - paper.`val`[1]
            val db = (px[i * 3 + 2].toInt() and 0xFF) - paper.`val`[2]
            // brightness differences count less than colour differences (shadows are ok)
            val d = kotlin.math.sqrt(0.35 * dl * dl + da * da + db * db)
            cand[i] = d > 22
        }
        // flood from the border, only within a 14% band
        val band = (max(w, h) * 0.14).toInt().coerceAtLeast(3)
        val outside = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var qh = 0; var qt = 0
        fun inBand(x: Int, y: Int) = x < band || y < band || x >= w - band || y >= h - band
        fun push(x: Int, y: Int) {
            val i = y * w + x
            if (!outside[i] && cand[i] && inBand(x, y)) { outside[i] = true; queue[qt++] = i }
        }
        for (x in 0 until w) { push(x, 0); push(x, h - 1) }
        for (y in 0 until h) { push(0, y); push(w - 1, y) }
        while (qh < qt) {
            val i = queue[qh++]
            val x = i % w; val y = i / w
            if (x > 0) push(x - 1, y)
            if (x < w - 1) push(x + 1, y)
            if (y > 0) push(x, y - 1)
            if (y < h - 1) push(x, y + 1)
        }
        val m = Mat(h, w, CvType.CV_8UC1)
        val out = ByteArray(w * h) { if (outside[it]) 0 else 255.toByte() }
        m.put(0, 0, out)
        // tidy: remove thin noise, then grow the hole a little so no dark fringe is left
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
        Imgproc.morphologyEx(m, m, Imgproc.MORPH_CLOSE, k)
        Imgproc.erode(m, m, k)
        val full = Mat(); Imgproc.resize(m, full, Size(W.toDouble(), H.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        Imgproc.threshold(full, full, 127.0, 255.0, Imgproc.THRESH_BINARY)
        m.release()
        // Ignore tiny holes (text touching the edge, specks)
        dropSmallHoles(full, (W * H * 0.0015).roundToInt())
        if (outlineMask != null && outlineMask.size() == full.size()) Core.bitwise_and(full, outlineMask, full)
        return full
    }

    private fun dropSmallHoles(mask: Mat, minArea: Int) {
        val inv = Mat(); Core.bitwise_not(mask, inv)
        val labels = Mat(); val stats = Mat(); val c = Mat()
        val n = Imgproc.connectedComponentsWithStats(inv, labels, stats, c, 8, CvType.CV_32S)
        for (i in 1 until n) {
            val area = stats.get(i, Imgproc.CC_STAT_AREA)[0]
            if (area < minArea) {
                val x = stats.get(i, Imgproc.CC_STAT_LEFT)[0].toInt()
                val y = stats.get(i, Imgproc.CC_STAT_TOP)[0].toInt()
                val bw = stats.get(i, Imgproc.CC_STAT_WIDTH)[0].toInt()
                val bh = stats.get(i, Imgproc.CC_STAT_HEIGHT)[0].toInt()
                val roiL = Mat(labels, Rect(x, y, bw, bh))
                val roiM = Mat(mask, Rect(x, y, bw, bh))
                val sel = Mat(); Core.compare(roiL, Scalar(i.toDouble()), sel, Core.CMP_EQ)
                roiM.setTo(Scalar(255.0), sel)
                sel.release()
            }
        }
        inv.release(); labels.release(); stats.release(); c.release()
    }

    fun holeFraction(pageMask: Mat): Double {
        val on = Core.countNonZero(pageMask)
        return 1.0 - on.toDouble() / pageMask.total()
    }

    /**
     * @param customBgr colour for [FillMode.CUSTOM] as (b, g, r)
     */
    fun fill(img: Mat, pageMask: Mat, mode: FillMode, customBgr: Scalar = Scalar(255.0, 255.0, 255.0)): Mat {
        if (mode == FillMode.NONE || holeFraction(pageMask) < 0.0005) return img.clone()
        val hole = Mat(); Core.bitwise_not(pageMask, hole)
        val out = img.clone()
        val gray = img.channels() == 1
        fun sc(s: Scalar) = if (gray) Scalar((s.`val`[0] * 0.114 + s.`val`[1] * 0.587 + s.`val`[2] * 0.299)) else s
        when (mode) {
            FillMode.WHITE -> out.setTo(Scalar(255.0, 255.0, 255.0), hole)
            FillMode.CUSTOM -> out.setTo(sc(customBgr), hole)
            FillMode.PAPER -> out.setTo(paperColour(img, pageMask), hole)
            FillMode.SMART -> smartFill(img, pageMask, hole, out)
            FillMode.NONE -> {}
        }
        hole.release()
        return out
    }

    /** The colour of the paper next to the holes. */
    fun paperColour(img: Mat, pageMask: Mat): Scalar {
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(25.0, 25.0))
        val ring = Mat(); val dil = Mat()
        val inv = Mat(); Core.bitwise_not(pageMask, inv)
        Imgproc.dilate(inv, dil, k)
        Core.bitwise_and(dil, pageMask, ring)
        val c = if (Core.countNonZero(ring) > 50) Enhance.medianColor(img, ring) else Enhance.medianColor(img, pageMask)
        ring.release(); dil.release(); inv.release()
        return c
    }

    /**
     * Smart fill: rebuilds the hole from the surrounding paper (inpainting at low
     * resolution, so it is fast), then adds back the paper's own grain so the patch
     * doesn't look flat or plastic.
     */
    private fun smartFill(img: Mat, pageMask: Mat, hole: Mat, out: Mat) {
        val W = img.cols(); val H = img.rows()
        val s = min(1.0, 700.0 / max(W, H))
        val smallImg = Mat(); Imgproc.resize(img, smallImg, Size(), s, s, Imgproc.INTER_AREA)
        val smallHole = Mat(); Imgproc.resize(hole, smallHole, smallImg.size(), 0.0, 0.0, Imgproc.INTER_NEAREST)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
        Imgproc.dilate(smallHole, smallHole, k)
        val inp = Mat()
        val radius = max(3.0, smallImg.cols() / 60.0)
        Photo.inpaint(smallImg, smallHole, inp, radius, Photo.INPAINT_TELEA)
        // inpainting tends to drag edge streaks inward; soften the patch a bit
        val soft = Mat(); Imgproc.GaussianBlur(inp, soft, Size(0.0, 0.0), radius / 2)
        val big = Mat(); Imgproc.resize(soft, big, img.size(), 0.0, 0.0, Imgproc.INTER_CUBIC)

        // grain: standard deviation of the paper's high frequencies near the holes
        val grain = grainSigma(img, pageMask)
        if (grain > 0.8) {
            val noise = Mat(big.size(), big.type())
            Core.randn(noise, 0.0, grain)
            val bigS = Mat(); big.convertTo(bigS, CvType.CV_16S)
            val noiseS = Mat(big.size(), CvType.makeType(CvType.CV_16S, big.channels()))
            Core.randn(noiseS, 0.0, grain)
            Core.add(bigS, noiseS, bigS)
            bigS.convertTo(big, img.type())
            noise.release(); noiseS.release(); bigS.release()
        }
        // feathered blend so the seam disappears
        val alpha = Mat(); hole.convertTo(alpha, CvType.CV_32F, 1.0 / 255)
        val feather = max(3.0, max(W, H) / 400.0)
        Imgproc.GaussianBlur(alpha, alpha, Size(0.0, 0.0), feather)
        // keep alpha = 1 fully inside holes
        val holeF = Mat(); hole.convertTo(holeF, CvType.CV_32F, 1.0 / 255)
        Core.max(alpha, holeF, alpha)
        blend(big, img, alpha, out)
        listOf(smallImg, smallHole, inp, soft, big, alpha, holeF).forEach { it.release() }
    }

    private fun grainSigma(img: Mat, pageMask: Mat): Double {
        val gray = Enhance.toGray(img)
        val blur = Mat(); Imgproc.GaussianBlur(gray, blur, Size(0.0, 0.0), 2.0)
        val diff = Mat(); Core.absdiff(gray, blur, diff)
        // paper only: ignore text by limiting to low differences
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(31.0, 31.0))
        val inv = Mat(); Core.bitwise_not(pageMask, inv)
        val ring = Mat(); Imgproc.dilate(inv, ring, k)
        Core.bitwise_and(ring, pageMask, ring)
        val calm = Mat(); Imgproc.threshold(diff, calm, 12.0, 255.0, Imgproc.THRESH_BINARY_INV)
        Core.bitwise_and(ring, calm, ring)
        val mean = MatOfDouble(); val std = MatOfDouble()
        val sigma = if (Core.countNonZero(ring) > 100) {
            Core.meanStdDev(diff, mean, std, ring); mean.toArray()[0] * 1.25
        } else 0.0
        listOf(gray, blur, diff, inv, ring, calm).forEach { it.release() }
        return sigma.coerceAtMost(8.0)
    }

    /** out = a * alpha + b * (1 - alpha), alpha is CV_32F single channel. */
    fun blend(a: Mat, b: Mat, alpha: Mat, out: Mat) {
        val ch = a.channels()
        val af = Mat(); a.convertTo(af, CvType.CV_32F)
        val bf = Mat(); b.convertTo(bf, CvType.CV_32F)
        val al = Mat()
        if (ch > 1) Core.merge(List(ch) { alpha }, al) else alpha.copyTo(al)
        val one = Mat(al.size(), al.type(), Scalar.all(1.0))
        val inv = Mat(); Core.subtract(one, al, inv)
        Core.multiply(af, al, af)
        Core.multiply(bf, inv, bf)
        Core.add(af, bf, af)
        af.convertTo(out, a.type())
        listOf(af, bf, al, one, inv).forEach { it.release() }
    }

    @Suppress("unused")
    private val p = Point()
}
