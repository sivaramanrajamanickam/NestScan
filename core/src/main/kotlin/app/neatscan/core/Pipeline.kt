package app.neatscan.core

import org.opencv.core.Mat
import org.opencv.core.Scalar
import kotlin.math.abs

/** Every edit of a page. The original photo is never changed; this is re-applied. */
data class PageParams(
    /** Normalised corners in the original photo; null = whole photo. */
    val quad: Quad? = null,
    /** Raw page outline (normalised) from detection, used to find non-page areas. */
    val outline: List<Pt>? = null,
    /** Clockwise quarter turns applied after straightening. */
    val rotation: Int = 0,
    /** Extra fine rotation in degrees (deskew). */
    val skew: Double = 0.0,
    val flatten: Boolean = false,
    val filter: Filter = Filter.AUTO,
    val adjust: Adjust = Adjust(),
    val fill: FillMode = FillMode.SMART,
    /** ARGB */
    val fillColor: Int = 0xFFFFFFFF.toInt(),
    /** Non-null = handwriting tidy is on. */
    val tidy: TidyOptions? = null,
    /** Force an aspect ratio (ID cards). */
    val forcedAspect: Double? = null,
)

object Pipeline {
    /**
     * Runs the whole chain on an original photo (BGR):
     * straighten -> flatten curls -> fill non-page areas -> rotate -> filter -> tidy -> adjust.
     */
    fun process(original: Mat, p: PageParams, maxSide: Int): Mat {
        val quad = p.quad ?: Quad.FULL
        val outline = if (p.quad != null) p.outline else null
        val warped = Warp.warp(original, quad, outline, maxSide, p.forcedAspect)
        var img = warped.image
        var mask = warped.pageMask

        if (p.flatten && outline != null) {
            Dewarp.flattenByOutline(img, mask)?.let { r ->
                img.release(); mask.release()
                img = r.image; mask = r.mask
            }
        }

        if (p.fill != FillMode.NONE) {
            val pageMask = BackgroundFill.estimatePageMask(img, mask)
            mask.release(); mask = pageMask
            // Smart and paper fills look best on the unfiltered photo; white/custom go last
            if (p.fill == FillMode.SMART || p.fill == FillMode.PAPER) {
                val f = BackgroundFill.fill(img, mask, p.fill)
                img.release(); img = f
            }
        }

        if (p.rotation % 4 != 0) {
            val r = Warp.rotate90(img, p.rotation); img.release(); img = r
            val m = Warp.rotate90(mask, p.rotation); mask.release(); mask = m
        }
        if (abs(p.skew) > 0.05) {
            val r = Warp.rotateSmall(img, p.skew); img.release(); img = r
            val m = Warp.rotateSmall(mask, p.skew, org.opencv.core.Core.BORDER_REPLICATE); mask.release(); mask = m
        }

        val tidied = p.tidy?.let { Handwriting.tidy(img, it) }
        if (tidied != null) { img.release(); img = tidied; mask.release(); mask = Mat() }

        val filtered = Enhance.applyFilter(img, p.filter)
        img.release(); img = filtered

        if (!p.adjust.isNeutral) {
            val a = Enhance.adjust(img, p.adjust); img.release(); img = a
        }

        if ((p.fill == FillMode.WHITE || p.fill == FillMode.CUSTOM) && !mask.empty() && mask.size() == img.size()) {
            val c = p.fillColor
            val bgr = Scalar((c and 0xFF).toDouble(), ((c shr 8) and 0xFF).toDouble(), ((c shr 16) and 0xFF).toDouble())
            val f = BackgroundFill.fill(img, mask, p.fill, bgr)
            img.release(); img = f
        }
        mask.release()
        return img
    }
}
