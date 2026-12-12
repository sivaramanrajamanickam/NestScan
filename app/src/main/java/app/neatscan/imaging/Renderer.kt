package app.neatscan.imaging

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.neatscan.core.Enhance
import app.neatscan.core.IdCard
import app.neatscan.core.PageParams
import app.neatscan.core.Pipeline
import app.neatscan.data.Json
import app.neatscan.data.PageKind
import app.neatscan.data.Repository
import app.neatscan.data.ScanPage
import app.neatscan.data.Stroke
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns a page (original photo + edits) into the finished image.
 * Heavy work runs on one background thread at a time so a low-RAM phone never
 * holds several full-size images at once.
 */
class Renderer(private val repo: Repository) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val heavy: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)

    private val memCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Full render as an OpenCV Mat (BGR or gray). Caller releases it. */
    suspend fun renderMat(docId: String, page: ScanPage, maxSide: Int): Mat = withContext(heavy) {
        renderMatBlocking(docId, page, maxSide)
    }

    fun renderMatBlocking(docId: String, page: ScanPage, maxSide: Int): Mat {
        val img = when (page.kind) {
            PageKind.NORMAL -> {
                val src = ImageIo.loadMat(repo.originalFile(docId, page.id), (maxSide * 1.25).roundToInt())
                    ?: return Mat(10, 10, CvType.CV_8UC3, Scalar.all(255.0))
                val out = Pipeline.process(src, page.params, maxSide)
                src.release()
                out
            }
            PageKind.ID_CARD -> renderIdCard(docId, page, maxSide)
        }
        if (page.strokes.isNotEmpty()) {
            val withInk = drawStrokes(img, page.strokes)
            img.release()
            return withInk
        }
        return img
    }

    private fun renderIdCard(docId: String, page: ScanPage, maxSide: Int): Mat {
        // dots per inch such that an A4 page is maxSide tall
        val dpi = (maxSide / (297 / 25.4)).roundToInt().coerceAtLeast(60)
        val cardPx = (IdCard.WIDTH_MM / 25.4 * dpi).roundToInt()
        fun side(back: Boolean, params: PageParams): Mat? {
            val f = repo.originalFile(docId, page.id, back)
            if (!f.exists()) return null
            val src = ImageIo.loadMat(f, max(cardPx * 2, 1200)) ?: return null
            val out = Pipeline.process(src, params.copy(forcedAspect = params.forcedAspect ?: IdCard.ASPECT), max(cardPx, 400))
            src.release()
            return out
        }
        val front = side(false, page.params) ?: Mat(540, 856, CvType.CV_8UC3, Scalar.all(230.0))
        val back = if (page.hasBack) side(true, page.backParams ?: page.params) else null
        val composed = IdCard.compose(front, back, dpi)
        front.release(); back?.release()
        return composed
    }

    /** Highlighter = multiply (text stays readable under it); pen = solid ink. */
    fun drawStrokes(src: Mat, strokes: List<Stroke>): Mat {
        val img = Enhance.toBgr(src)
        val w = img.cols(); val h = img.rows()
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            val thickness = max(1, (s.width * w).roundToInt())
            val pts = s.points.map { Point(it.x * w, it.y * h) }
            val r = ((s.color shr 16) and 0xFF).toDouble()
            val g = ((s.color shr 8) and 0xFF).toDouble()
            val b = (s.color and 0xFF).toDouble()
            if (s.pen) {
                Imgproc.polylines(img, listOf(MatOfPoint(*pts.toTypedArray())), false, Scalar(b, g, r), thickness, Imgproc.LINE_AA)
                if (pts.size == 1) Imgproc.circle(img, pts[0], thickness / 2, Scalar(b, g, r), -1, Imgproc.LINE_AA)
            } else {
                val mask = Mat.zeros(h, w, CvType.CV_8UC1)
                Imgproc.polylines(mask, listOf(MatOfPoint(*pts.toTypedArray())), false, Scalar(255.0), thickness, Imgproc.LINE_8)
                if (pts.size == 1) Imgproc.circle(mask, pts[0], thickness / 2, Scalar(255.0), -1)
                val tinted = Mat()
                Core.multiply(img, Scalar(b / 255.0, g / 255.0, r / 255.0), tinted)
                tinted.copyTo(img, mask)
                tinted.release(); mask.release()
            }
        }
        return img
    }

    private fun key(page: ScanPage, maxSide: Int) =
        "${page.id}_${(Json.page(page.copy(rev = 0)).toString().hashCode().toUInt())}_$maxSide"

    /** Cached preview bitmap (memory, then disk, then render). */
    suspend fun preview(docId: String, page: ScanPage, maxSide: Int): Bitmap? {
        val k = key(page, maxSide)
        memCache.get(k)?.let { return it }
        val file = File(repo.cacheDir(docId), "$k.jpg")
        val fromDisk = withContext(Dispatchers.IO) {
            if (file.exists()) BitmapFactory.decodeFile(file.path) else null
        }
        if (fromDisk != null) { memCache.put(k, fromDisk); return fromDisk }
        val bmp = withContext(heavy) {
            runCatching {
                val m = renderMatBlocking(docId, page, maxSide)
                val b = ImageIo.toBitmap(m)
                m.release()
                b
            }.getOrNull()
        } ?: return null
        withContext(Dispatchers.IO) {
            // drop old renders of this page at this size
            repo.cacheDir(docId).listFiles()?.filter { it.name.startsWith(page.id + "_") && it.name.endsWith("_$maxSide.jpg") }?.forEach { it.delete() }
            ImageIo.saveJpeg(bmp, file, 88)
        }
        memCache.put(k, bmp)
        return bmp
    }
}
