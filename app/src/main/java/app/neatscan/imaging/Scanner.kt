package app.neatscan.imaging

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.neatscan.core.Deskew
import app.neatscan.core.Detection
import app.neatscan.core.EdgeDetector
import app.neatscan.core.Filter
import app.neatscan.core.IdCard
import app.neatscan.core.PageParams
import app.neatscan.core.Pipeline
import app.neatscan.core.TidyOptions
import app.neatscan.data.PageKind
import app.neatscan.data.Repository
import app.neatscan.data.ScanPage
import app.neatscan.data.Settings
import kotlinx.coroutines.withContext
import java.io.File

enum class ScanMode(val label: String) {
    DOCUMENT("Document"),
    BATCH("Batch"),
    ID_CARD("ID card"),
    NOTES("Handwriting"),
    BOOK("Book page"),
}

/** Adding photos to documents: store, find the page, pick sensible defaults, fix orientation. */
class Scanner(
    private val ctx: Context,
    private val repo: Repository,
    private val settings: Settings,
    private val renderer: Renderer,
) {
    fun defaultParams(mode: ScanMode, d: Detection?): PageParams {
        val s = settings.value
        val found = d != null && d.confidence > 0.05
        return PageParams(
            quad = if (found) d!!.quad else null,
            outline = if (found) d!!.outline else null,
            flatten = s.flatten,
            filter = when (mode) {
                ScanMode.NOTES -> Filter.INK
                ScanMode.ID_CARD -> Filter.PHOTO
                else -> s.defaultFilter
            },
            fill = s.fill,
            fillColor = s.fillColor,
            tidy = null,
            forcedAspect = if (mode == ScanMode.ID_CARD) IdCard.ASPECT else null,
        )
    }

    /** Stores a photo, detects the page; returns the new page (not yet added to the doc). */
    suspend fun storePhoto(docId: String, bmp: Bitmap, mode: ScanMode, pageId: String = repo.newId(), back: Boolean = false): Pair<ScanPage, PageParams> =
        withContext(renderer.heavy) {
            val file = repo.originalFile(docId, pageId, back)
            val sized = ImageIo.scaleToFit(bmp, settings.value.photoSize)
            ImageIo.saveJpeg(sized, file, 95)
            val det = runCatching {
                val m = ImageIo.toMat(ImageIo.scaleToFit(sized, 1200))
                val d = EdgeDetector.detect(m, cardMode = mode == ScanMode.ID_CARD)
                m.release(); d
            }.getOrNull()
            if (sized != bmp) sized.recycle()
            val params = defaultParams(mode, det)
            val kind = if (mode == ScanMode.ID_CARD) PageKind.ID_CARD else PageKind.NORMAL
            ScanPage(id = pageId, kind = kind, params = params) to params
        }

    suspend fun storeUri(docId: String, uri: Uri, mode: ScanMode): ScanPage? {
        val bmp = withContext(renderer.heavy) { ImageIo.decodeUri(ctx, uri, settings.value.photoSize) } ?: return null
        val (page, _) = storePhoto(docId, bmp, mode)
        bmp.recycle()
        return page
    }

    suspend fun storeFile(docId: String, file: File, mode: ScanMode, pageId: String = repo.newId(), back: Boolean = false): Pair<ScanPage, PageParams>? {
        val bmp = withContext(renderer.heavy) { ImageIo.decodeFile(file, settings.value.photoSize) } ?: return null
        val r = storePhoto(docId, bmp, mode, pageId, back)
        bmp.recycle()
        return r
    }

    /** Re-runs page detection on the stored photo (the "Auto" button in the crop screen). */
    suspend fun detect(docId: String, pageId: String, back: Boolean = false, card: Boolean = false): Detection? = withContext(renderer.heavy) {
        val m = ImageIo.loadMat(repo.originalFile(docId, pageId, back), 1200) ?: return@withContext null
        val d = EdgeDetector.detect(m, card)
        m.release()
        d
    }

    /** Turns the page the right way up and levels tilted text. Updates the stored page. */
    suspend fun autoOrient(docId: String, pageId: String) {
        val s = settings.value
        if (!s.autoOrient && !s.autoDeskew) return
        val page = repo.get(docId)?.pages?.firstOrNull { it.id == pageId } ?: return
        if (page.kind != PageKind.NORMAL) return
        val probe = page.params.copy(rotation = 0, skew = 0.0, filter = Filter.GRAY, tidy = null, adjust = app.neatscan.core.Adjust())
        val small = withContext(renderer.heavy) {
            runCatching {
                val src = ImageIo.loadMat(repo.originalFile(docId, pageId), 1300) ?: return@runCatching null
                val m = Pipeline.process(src, probe, 1100)
                src.release()
                m
            }.getOrNull()
        } ?: return
        var turns = 0
        if (s.autoOrient) {
            val bmp = ImageIo.toBitmap(small)
            turns = Orientation.detect(bmp)?.quarterTurns ?: 0
            bmp.recycle()
        }
        var skew = 0.0
        if (s.autoDeskew) {
            skew = withContext(renderer.heavy) {
                val rotated = app.neatscan.core.Warp.rotate90(small, turns)
                val a = runCatching { Deskew.estimateAngle(rotated, 6.0) }.getOrDefault(0.0)
                rotated.release()
                if (kotlin.math.abs(a) >= 0.5) a else 0.0
            }
        }
        small.release()
        if (turns != 0 || skew != 0.0) {
            repo.updatePage(docId, pageId) { it.copy(params = it.params.copy(rotation = (it.params.rotation + turns) % 4, skew = skew)) }
        }
    }

    fun tidyDefaults() = TidyOptions()
}
