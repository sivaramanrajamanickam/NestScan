package app.neatscan.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

/** ISO/IEC 7810 ID-1 (MyKad, bank cards, driving licences). */
object IdCard {
    const val WIDTH_MM = 85.6
    const val HEIGHT_MM = 53.98
    const val CORNER_MM = 3.18
    const val ASPECT = WIDTH_MM / HEIGHT_MM

    /**
     * Places the front and back of a card at true size on one page, centred, one above
     * the other, so a print-out matches a real photocopy.
     * @param pageWmm page size in millimetres (A4 = 210 x 297)
     */
    fun compose(front: Mat, back: Mat?, dpi: Int, pageWmm: Double = 210.0, pageHmm: Double = 297.0, border: Boolean = true): Mat {
        fun mm(v: Double) = (v / 25.4 * dpi).roundToInt()
        val pw = mm(pageWmm); val ph = mm(pageHmm)
        val page = Mat(ph, pw, CvType.CV_8UC3, Scalar(255.0, 255.0, 255.0))
        val cw = mm(WIDTH_MM); val chh = mm(HEIGHT_MM)
        val gap = mm(18.0)
        val total = if (back != null) chh * 2 + gap else chh
        val top = (ph * 0.12).roundToInt().coerceAtMost((ph - total) / 2)
        val x = (pw - cw) / 2
        place(page, front, x, top, cw, chh, mm(CORNER_MM), border)
        if (back != null) place(page, back, x, top + chh + gap, cw, chh, mm(CORNER_MM), border)
        return page
    }

    /** Makes a card upright-landscape and exactly card-shaped. */
    fun normaliseCard(card: Mat): Mat {
        val land = if (card.rows() > card.cols()) Warp.rotate90(card, 1) else card.clone()
        return land
    }

    private fun place(page: Mat, card: Mat, x: Int, y: Int, w: Int, h: Int, radius: Int, border: Boolean) {
        val land = normaliseCard(Enhance.toBgr(card))
        val sized = Mat()
        Imgproc.resize(land, sized, Size(w.toDouble(), h.toDouble()), 0.0, 0.0,
            if (land.cols() > w) Imgproc.INTER_AREA else Imgproc.INTER_CUBIC)
        land.release()
        // rounded-corner mask
        val mask = Mat.zeros(h, w, CvType.CV_8UC1)
        val white = Scalar(255.0)
        Imgproc.rectangle(mask, Point(radius.toDouble(), 0.0), Point((w - radius - 1).toDouble(), (h - 1).toDouble()), white, -1)
        Imgproc.rectangle(mask, Point(0.0, radius.toDouble()), Point((w - 1).toDouble(), (h - radius - 1).toDouble()), white, -1)
        for (c in listOf(Point(radius.toDouble(), radius.toDouble()), Point((w - radius - 1).toDouble(), radius.toDouble()),
            Point(radius.toDouble(), (h - radius - 1).toDouble()), Point((w - radius - 1).toDouble(), (h - radius - 1).toDouble()))) {
            Imgproc.circle(mask, c, radius, white, -1, Imgproc.LINE_AA)
        }
        val roi = Mat(page, Rect(x, y, w, h))
        sized.copyTo(roi, mask)
        if (border) {
            // hairline outline like a photocopy edge
            val edge = Mat()
            Imgproc.morphologyEx(mask, edge, Imgproc.MORPH_GRADIENT, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))
            roi.setTo(Scalar(200.0, 200.0, 200.0), edge)
            edge.release()
        }
        sized.release(); mask.release()
    }

    @Suppress("unused")
    private fun unused() = Core.VERSION
}
