package app.neatscan.core

import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfInt
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PageSize(val label: String, val wMm: Double, val hMm: Double) {
    AUTO("Fit to image", 0.0, 0.0),
    A4("A4", 210.0, 297.0),
    LETTER("Letter", 215.9, 279.4),
    LEGAL("Legal", 215.9, 355.6),
    A5("A5", 148.0, 210.0),
}

/**
 * The three output profiles.
 * ORIGINAL keeps everything; PRINT is sized for a printer at 300 dpi with a safe margin;
 * SHARE is small enough for WhatsApp/Telegram/e-mail but still sharp on a phone screen.
 */
enum class ExportProfile(
    val label: String,
    val description: String,
    val dpi: Int,
    val jpegQuality: Int,
    val maxLongSide: Int,
    val marginMm: Double,
) {
    ORIGINAL("Original", "Full quality, nothing reduced", 300, 92, 4200, 0.0),
    PRINT("Print", "Sharp at 300 dpi, page-sized with a safe margin", 300, 85, 3508, 5.0),
    SHARE("Share", "Small file for WhatsApp, Telegram and e-mail", 130, 62, 1600, 0.0),
}

class EncodedPage(val jpeg: ByteArray, val w: Int, val h: Int, val gray: Boolean)

object Export {
    /** Scales and JPEG-encodes a processed page for a profile. */
    fun encode(page: Mat, profile: ExportProfile, size: PageSize, gray: Boolean): EncodedPage {
        var src = if (gray) Enhance.toGray(page) else Enhance.toBgr(page)
        // the largest the image needs to be on this page at this dpi
        val limit = if (size == PageSize.AUTO) profile.maxLongSide.toDouble() else {
            val portrait = src.rows() >= src.cols()
            val pw = if (portrait) size.wMm else size.hMm
            val ph = if (portrait) size.hMm else size.wMm
            val fit = min((pw - 2 * profile.marginMm) / src.cols(), (ph - 2 * profile.marginMm) / src.rows())
            // pixels at the target dpi along the long side
            max(src.cols(), src.rows()) * fit / 25.4 * profile.dpi
        }
        val long = max(src.cols(), src.rows())
        if (long > limit) {
            val s = limit / long
            val r = Mat()
            Imgproc.resize(src, r, Size(), s, s, Imgproc.INTER_AREA)
            src.release(); src = r
        }
        if (profile == ExportProfile.SHARE) {
            // a whisper of smoothing makes JPEG much smaller without visible loss
            val r = Mat(); Imgproc.bilateralFilter(src, r, 5, 20.0, 5.0); src.release(); src = r
        }
        val buf = MatOfByte()
        val params = MatOfInt(
            Imgcodecs.IMWRITE_JPEG_QUALITY, profile.jpegQuality,
            Imgcodecs.IMWRITE_JPEG_OPTIMIZE, 1,
            Imgcodecs.IMWRITE_JPEG_PROGRESSIVE, if (profile == ExportProfile.SHARE) 1 else 0,
        )
        Imgcodecs.imencode(".jpg", src, buf, params)
        val enc = EncodedPage(buf.toArray(), src.cols(), src.rows(), gray)
        src.release(); buf.release()
        return enc
    }

    /** Adds an encoded page to a PDF, centred on the chosen page size. */
    fun addToPdf(pdf: PdfWriter, e: EncodedPage, profile: ExportProfile, size: PageSize) {
        val ptPerMm = 72.0 / 25.4
        if (size == PageSize.AUTO) {
            // page = image at the profile's dpi (Original/Print 300 would be tiny pages; use 150 for screen-size pages)
            val dpi = 150.0
            val pw = e.w / dpi * 72.0
            val ph = e.h / dpi * 72.0
            pdf.addJpegPage(e.jpeg, e.w, e.h, e.gray, pw, ph)
            return
        }
        val portrait = e.h >= e.w
        val pw = (if (portrait) size.wMm else size.hMm) * ptPerMm
        val ph = (if (portrait) size.hMm else size.wMm) * ptPerMm
        val margin = profile.marginMm * ptPerMm
        val fit = min((pw - 2 * margin) / e.w, (ph - 2 * margin) / e.h)
        val dw = e.w * fit; val dh = e.h * fit
        pdf.addJpegPage(e.jpeg, e.w, e.h, e.gray, pw, ph, (pw - dw) / 2, (ph - dh) / 2, dw, dh)
    }

    /** Rough size estimate in KB for the UI before exporting. */
    fun estimateKb(pages: Int, profile: ExportProfile, grayShare: Double): Int {
        val perPage = when (profile) {
            ExportProfile.ORIGINAL -> 900.0
            ExportProfile.PRINT -> 600.0
            ExportProfile.SHARE -> 140.0
        } * (1.0 - 0.4 * grayShare)
        return (pages * perPage).roundToInt()
    }
}
