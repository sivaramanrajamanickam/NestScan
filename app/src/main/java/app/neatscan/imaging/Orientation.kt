package app.neatscan.imaging

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.abs

/**
 * Uses ML Kit's on-device text recogniser to find which way is up.
 * The page is read at each quarter turn; the turn where the most real words are found wins.
 */
object Orientation {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    class Result(val quarterTurns: Int, val fineAngle: Double, val text: String)

    private fun score(t: Text): Double {
        var s = 0.0
        for (b in t.textBlocks) for (l in b.lines) for (e in l.elements) {
            val word = e.text
            val letters = word.count { it.isLetterOrDigit() }
            if (letters < 2) continue
            // real words have vowels and few odd symbols
            val ratio = letters.toDouble() / word.length
            val conf = e.confidence.takeIf { it > 0f } ?: 0.6f
            s += letters * ratio * conf
        }
        return s
    }

    /** @param bmp the straightened page, small (~1000 px) is plenty */
    suspend fun detect(bmp: Bitmap): Result? = runCatching {
        val first = recognizer.process(InputImage.fromBitmap(bmp, 0)).await()
        val s0 = score(first)
        val angles = first.textBlocks.flatMap { b -> b.lines.map { it.angle.toDouble() } }
        val medianAngle = angles.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
        // Clear, level text: done
        if (s0 > 40 && abs(medianAngle) < 20) {
            return@runCatching Result(0, -medianAngle.takeIf { abs(it) in 0.4..8.0 }.orZero(), first.text)
        }
        var best = 0; var bestScore = s0; var bestText = first.text
        for (deg in intArrayOf(90, 180, 270)) {
            val t = recognizer.process(InputImage.fromBitmap(bmp, deg)).await()
            val s = score(t)
            if (s > bestScore * 1.3 + 5) { best = deg; bestScore = s; bestText = t.text }
        }
        // ML Kit's rotation is how the image must be turned clockwise to be upright
        Result(best / 90, 0.0, bestText)
    }.getOrNull()

    private fun Double?.orZero() = this ?: 0.0
}
