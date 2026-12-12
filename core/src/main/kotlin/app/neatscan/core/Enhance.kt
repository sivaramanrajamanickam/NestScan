package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Filter(val label: String) {
    ORIGINAL("Original"),
    AUTO("Auto"),
    MAGIC("Magic colour"),
    NO_SHADOW("No shadow"),
    GRAY("Grayscale"),
    BW("B & W"),
    INK("Handwriting"),
    LIGHTEN("Lighten"),
    PHOTO("Photo"),
}

data class Adjust(
    /** -1..1 */ val brightness: Double = 0.0,
    /** -1..1 */ val contrast: Double = 0.0,
    /** 0..1 unsharp mask strength */ val sharpness: Double = 0.0,
    /** 0..1 local contrast (CLAHE) */ val clarity: Double = 0.0,
) {
    val isNeutral get() = brightness == 0.0 && contrast == 0.0 && sharpness == 0.0 && clarity == 0.0
}

/** Whether a filter produces an image that can be stored as grayscale JPEG. */
val Filter.isGray get() = this == Filter.GRAY || this == Filter.BW || this == Filter.LIGHTEN

object Enhance {

    /**
     * Estimates the paper/light background (text removed) at low resolution.
     * Result is CV_8UC(n) at the input size.
     */
    fun backgroundOf(img: Mat): Mat {
        val longSide = max(img.cols(), img.rows())
        val s = min(1.0, 500.0 / longSide)
        val small = Mat()
        Imgproc.resize(img, small, Size(), s, s, Imgproc.INTER_AREA)
        // close dark strokes: dilate brightness, then a large median
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(9.0, 9.0))
        Imgproc.dilate(small, small, k)
        val ksize = (max(small.cols(), small.rows()) / 12).let { if (it % 2 == 0) it + 1 else it }.coerceIn(11, 61)
        Imgproc.medianBlur(small, small, min(ksize, 255).let { if (small.depth() == CvType.CV_8U) it else 5 })
        Imgproc.GaussianBlur(small, small, Size(0.0, 0.0), 3.0)
        val bg = Mat()
        Imgproc.resize(small, bg, img.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
        small.release()
        return bg
    }

    /** Divides out uneven lighting, fold shadows and crease shading. */
    fun removeShadows(img: Mat, strength: Double = 1.0): Mat {
        val bg = backgroundOf(img)
        val out = Mat()
        Core.divide(img, bg, out, 255.0)
        bg.release()
        if (strength < 1.0) {
            Core.addWeighted(out, strength, img, 1.0 - strength, 0.0, out)
        }
        return out
    }

    /** Stretches levels so the given low/high percentiles map to 0/255. */
    fun autoLevels(img: Mat, lowPct: Double = 0.01, highPct: Double = 0.99): Mat {
        val gray = toGray(img)
        val hist = histogram(gray)
        gray.release()
        val total = hist.sum().toDouble()
        var acc = 0.0
        var lo = 0; var hi = 255
        for (i in 0 until 256) { acc += hist[i]; if (acc >= total * lowPct) { lo = i; break } }
        acc = 0.0
        for (i in 255 downTo 0) { acc += hist[i]; if (acc >= total * (1 - highPct)) { hi = i; break } }
        if (hi - lo < 30) return img.clone()
        val alpha = 255.0 / (hi - lo)
        val out = Mat()
        img.convertTo(out, -1, alpha, -lo * alpha)
        return out
    }

    fun applyFilter(img: Mat, filter: Filter): Mat = when (filter) {
        Filter.ORIGINAL -> img.clone()
        Filter.PHOTO -> {
            val a = autoLevels(img, 0.005, 0.995)
            val s = saturate(a, 1.1); a.release(); s
        }
        Filter.NO_SHADOW -> removeShadows(img, 0.95)
        Filter.AUTO -> {
            val n = removeShadows(img, 0.85)
            val l = autoLevels(n, 0.02, 0.995); n.release()
            val g = gamma(l, 1.1); l.release()
            g
        }
        Filter.MAGIC -> {
            val n = removeShadows(img, 1.0)
            val l = autoLevels(n, 0.03, 0.99); n.release()
            val g = gamma(l, 1.35); l.release()
            val s = saturate(g, 1.35); g.release()
            val sh = unsharp(s, 1.2, 0.6); s.release()
            sh
        }
        Filter.GRAY -> {
            val n = removeShadows(img, 0.9)
            val g = toGray(n); n.release()
            val l = autoLevels(g, 0.02, 0.99); g.release()
            val out = gamma(l, 1.15); l.release()
            out
        }
        Filter.LIGHTEN -> {
            // Ink saver: light paper, softer greys
            val n = removeShadows(img, 1.0)
            val g = toGray(n); n.release()
            val out = Mat()
            g.convertTo(out, -1, 0.85, 45.0)
            g.release()
            out
        }
        Filter.BW -> blackAndWhite(img)
        Filter.INK -> inkBoost(img)
    }

    /** Crisp black text on clean white, with small specks removed. */
    fun blackAndWhite(img: Mat): Mat {
        val n = removeShadows(img, 1.0)
        val g = toGray(n); n.release()
        val block = (max(g.cols(), g.rows()) / 40).let { if (it % 2 == 0) it + 1 else it }.coerceIn(15, 101)
        val bin = Mat()
        Imgproc.GaussianBlur(g, g, Size(3.0, 3.0), 0.0)
        Imgproc.adaptiveThreshold(g, bin, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 12.0)
        // anything already near-white in the normalised image stays white (kills noise in empty paper)
        val bright = Mat()
        Imgproc.threshold(g, bright, 215.0, 255.0, Imgproc.THRESH_BINARY)
        Core.bitwise_or(bin, bright, bin)
        bright.release(); g.release()
        removeSpecks(bin, max(2, (bin.cols() * bin.rows() / 2_000_000.0 * 6).roundToInt()))
        return bin
    }

    /**
     * Handwriting / pen boost: paper becomes clean white, ink strokes get darker and their
     * colour richer, but every stroke stays exactly where and how it was written.
     */
    fun inkBoost(img: Mat): Mat {
        val n = removeShadows(img, 1.0)
        val l = autoLevels(n, 0.01, 0.985); n.release()
        // Darken mid-tones (ink) with a curve, keep white white
        val lut = Mat(1, 256, CvType.CV_8UC1)
        val table = ByteArray(256) { i ->
            val x = i / 255.0
            val y = if (x > 0.88) 1.0 else (x / 0.88).pow(1.8) * 0.88
            (y * 255).roundToInt().coerceIn(0, 255).toByte()
        }
        lut.put(0, 0, table)
        val curved = Mat()
        Core.LUT(l, lut, curved)
        l.release(); lut.release()
        val sat = saturate(curved, 1.6); curved.release()
        val sh = unsharp(sat, 1.0, 0.5); sat.release()
        return sh
    }

    fun adjust(img: Mat, a: Adjust): Mat {
        var cur = img.clone()
        if (a.clarity > 0.0) {
            val next = clarity(cur, a.clarity); cur.release(); cur = next
        }
        if (a.brightness != 0.0 || a.contrast != 0.0) {
            val alpha = 1.0 + a.contrast * 0.6
            val beta = a.brightness * 80.0 + (1 - alpha) * 128.0
            val next = Mat()
            cur.convertTo(next, -1, alpha, beta)
            cur.release(); cur = next
        }
        if (a.sharpness > 0.0) {
            val sigma = max(1.0, max(cur.cols(), cur.rows()) / 1500.0)
            val next = unsharp(cur, sigma, a.sharpness * 1.6); cur.release(); cur = next
        }
        return cur
    }

    /** Local contrast (CLAHE on lightness). Makes faint or blurry text pop. */
    fun clarity(img: Mat, amount: Double): Mat {
        val clip = 1.0 + 3.0 * amount
        val tiles = 8.0
        val clahe = Imgproc.createCLAHE(clip, Size(tiles, tiles))
        val out = Mat()
        if (img.channels() == 1) {
            clahe.apply(img, out)
        } else {
            val lab = Mat()
            Imgproc.cvtColor(img, lab, Imgproc.COLOR_BGR2Lab)
            val ch = ArrayList<Mat>()
            Core.split(lab, ch)
            val l2 = Mat()
            clahe.apply(ch[0], l2)
            ch[0].release(); ch[0] = l2
            Core.merge(ch, lab)
            Imgproc.cvtColor(lab, out, Imgproc.COLOR_Lab2BGR)
            ch.forEach { it.release() }; lab.release()
        }
        return out
    }

    fun unsharp(img: Mat, sigma: Double, amount: Double): Mat {
        val blur = Mat()
        Imgproc.GaussianBlur(img, blur, Size(0.0, 0.0), sigma)
        val out = Mat()
        Core.addWeighted(img, 1.0 + amount, blur, -amount, 0.0, out)
        blur.release()
        return out
    }

    fun gamma(img: Mat, g: Double): Mat {
        val lut = Mat(1, 256, CvType.CV_8UC1)
        lut.put(0, 0, ByteArray(256) { i -> ((i / 255.0).pow(g) * 255).roundToInt().coerceIn(0, 255).toByte() })
        val out = Mat()
        Core.LUT(img, lut, out)
        lut.release()
        return out
    }

    fun saturate(img: Mat, factor: Double): Mat {
        if (img.channels() < 3) return img.clone()
        val hsv = Mat()
        Imgproc.cvtColor(img, hsv, Imgproc.COLOR_BGR2HSV)
        val ch = ArrayList<Mat>()
        Core.split(hsv, ch)
        ch[1].convertTo(ch[1], -1, factor, 0.0)
        Core.merge(ch, hsv)
        val out = Mat()
        Imgproc.cvtColor(hsv, out, Imgproc.COLOR_HSV2BGR)
        ch.forEach { it.release() }; hsv.release()
        return out
    }

    fun toGray(img: Mat): Mat {
        val out = Mat()
        when (img.channels()) {
            1 -> img.copyTo(out)
            4 -> Imgproc.cvtColor(img, out, Imgproc.COLOR_BGRA2GRAY)
            else -> Imgproc.cvtColor(img, out, Imgproc.COLOR_BGR2GRAY)
        }
        return out
    }

    fun toBgr(img: Mat): Mat {
        val out = Mat()
        when (img.channels()) {
            1 -> Imgproc.cvtColor(img, out, Imgproc.COLOR_GRAY2BGR)
            4 -> Imgproc.cvtColor(img, out, Imgproc.COLOR_BGRA2BGR)
            else -> img.copyTo(out)
        }
        return out
    }

    fun histogram(gray: Mat): IntArray {
        val hist = IntArray(256)
        val cont = if (gray.isContinuous) gray else gray.clone()
        val data = ByteArray((cont.total()).toInt())
        cont.get(0, 0, data)
        for (b in data) hist[b.toInt() and 0xFF]++
        return hist
    }

    /** Removes black blobs smaller than [maxArea] pixels from a white-background binary image. */
    fun removeSpecks(bin: Mat, maxArea: Int) {
        val inv = Mat()
        Core.bitwise_not(bin, inv)
        val labels = Mat(); val stats = Mat(); val cents = Mat()
        val n = Imgproc.connectedComponentsWithStats(inv, labels, stats, cents, 8, CvType.CV_32S)
        if (n <= 1) { inv.release(); labels.release(); stats.release(); cents.release(); return }
        val small = BooleanArray(n)
        for (i in 1 until n) {
            val area = stats.get(i, Imgproc.CC_STAT_AREA)[0].toInt()
            small[i] = area <= maxArea
        }
        if (small.none { it }) { inv.release(); labels.release(); stats.release(); cents.release(); return }
        val lab = IntArray(labels.total().toInt())
        labels.get(0, 0, lab)
        val px = ByteArray(bin.total().toInt())
        bin.get(0, 0, px)
        for (i in lab.indices) if (lab[i] > 0 && small[lab[i]]) px[i] = 255.toByte()
        bin.put(0, 0, px)
        inv.release(); labels.release(); stats.release(); cents.release()
    }

    /** Median colour of the masked area (BGR), e.g. the paper colour. */
    fun medianColor(img: Mat, mask: Mat?): Scalar {
        val s = min(1.0, 300.0 / max(img.cols(), img.rows()))
        val small = Mat(); Imgproc.resize(img, small, Size(), s, s, Imgproc.INTER_AREA)
        val m = if (mask != null) Mat().also { Imgproc.resize(mask, it, small.size(), 0.0, 0.0, Imgproc.INTER_NEAREST) } else null
        val ch = small.channels()
        val px = ByteArray((small.total() * ch).toInt()); small.get(0, 0, px)
        val mk = m?.let { ByteArray(it.total().toInt()).also { a -> it.get(0, 0, a) } }
        val vals = Array(ch) { ArrayList<Int>() }
        for (i in 0 until small.total().toInt()) {
            if (mk != null && (mk[i].toInt() and 0xFF) < 128) continue
            for (c in 0 until ch) vals[c].add(px[i * ch + c].toInt() and 0xFF)
        }
        small.release(); m?.release()
        val med = DoubleArray(4) { c -> if (c < ch && vals[c].isNotEmpty()) vals[c].sorted()[vals[c].size / 2].toDouble() else 255.0 }
        return Scalar(med[0], med[1], med[2], 255.0)
    }

    @Suppress("unused")
    private val origin = Point(-1.0, -1.0)
}
