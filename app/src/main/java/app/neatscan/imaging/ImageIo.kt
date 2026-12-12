package app.neatscan.imaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageIo {

    /** Decodes any image (file or content Uri) upright, no larger than [maxSide]. */
    fun decode(open: () -> InputStream?, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = open()?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val orientation = runCatching { open()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }
            .getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        val long = max(bmp.width, bmp.height)
        if (long > maxSide) {
            val s = maxSide.toFloat() / long
            m.postScale(s, s)
        }
        if (!m.isIdentity) {
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r != bmp) bmp.recycle()
            bmp = r
        }
        return bmp
    }

    fun decodeFile(f: File, maxSide: Int) = decode({ f.inputStream() }, maxSide)

    fun decodeUri(ctx: Context, uri: Uri, maxSide: Int) = decode({ ctx.contentResolver.openInputStream(uri) }, maxSide)

    fun saveJpeg(bmp: Bitmap, f: File, quality: Int = 94) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        tmp.renameTo(f)
    }

    /** Bitmap (ARGB) -> BGR Mat */
    fun toMat(bmp: Bitmap): Mat {
        val rgba = Mat()
        val src = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
        Utils.bitmapToMat(src, rgba)
        val bgr = Mat()
        Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
        rgba.release()
        return bgr
    }

    /** BGR or gray Mat -> Bitmap */
    fun toBitmap(m: Mat): Bitmap {
        val rgba = Mat()
        when (m.channels()) {
            1 -> Imgproc.cvtColor(m, rgba, Imgproc.COLOR_GRAY2RGBA)
            4 -> m.copyTo(rgba)
            else -> Imgproc.cvtColor(m, rgba, Imgproc.COLOR_BGR2RGBA)
        }
        val bmp = Bitmap.createBitmap(rgba.cols(), rgba.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgba, bmp)
        rgba.release()
        return bmp
    }

    fun loadMat(f: File, maxSide: Int): Mat? {
        val b = decodeFile(f, maxSide) ?: return null
        val m = toMat(b)
        b.recycle()
        return m
    }

    fun scaleToFit(bmp: Bitmap, maxSide: Int): Bitmap {
        val long = max(bmp.width, bmp.height)
        if (long <= maxSide) return bmp
        val s = maxSide.toFloat() / long
        return Bitmap.createScaledBitmap(bmp, (bmp.width * s).roundToInt(), (bmp.height * s).roundToInt(), true)
    }
}
