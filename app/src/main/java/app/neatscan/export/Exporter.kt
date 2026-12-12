package app.neatscan.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.neatscan.core.Export
import app.neatscan.core.ExportProfile
import app.neatscan.core.PageSize
import app.neatscan.core.PdfWriter
import app.neatscan.core.isGray
import app.neatscan.data.PageKind
import app.neatscan.data.ScanDoc
import app.neatscan.imaging.Renderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

enum class ShareTarget(val label: String, val packages: List<String>) {
    WHATSAPP("WhatsApp", listOf("com.whatsapp", "com.whatsapp.w4b")),
    TELEGRAM("Telegram", listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram")),
    ANY("More apps", emptyList()),
}

class Exporter(private val ctx: Context, private val renderer: Renderer) {
    val folderName = "NeatScan"

    private fun safeName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Scan" }

    /** Long side in pixels to render a page at for a profile and page size. */
    private fun renderSize(profile: ExportProfile, size: PageSize): Int = when (profile) {
        ExportProfile.ORIGINAL -> if (size == PageSize.AUTO) 3200 else 3508
        ExportProfile.PRINT -> 3508
        ExportProfile.SHARE -> 1754
    }

    /**
     * Builds the PDF in the app's cache.
     * @param onProgress pages done, total
     */
    suspend fun buildPdf(
        doc: ScanDoc, profile: ExportProfile, size: PageSize, onProgress: (Int, Int) -> Unit,
        pageIds: List<String>? = null,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        val suffix = when (profile) {
            ExportProfile.ORIGINAL -> ""
            ExportProfile.PRINT -> " (print)"
            ExportProfile.SHARE -> " (share)"
        }
        val out = File(dir, safeName(doc.name) + suffix + ".pdf")
        val pages = doc.pages.filter { pageIds == null || it.id in pageIds }
        FileOutputStream(out).use { fos ->
            val pdf = PdfWriter(fos.buffered(1 shl 16), doc.name)
            pages.forEachIndexed { i, p ->
                onProgress(i, pages.size)
                val m = renderer.renderMat(doc.id, p, renderSize(profile, size))
                val gray = p.kind == PageKind.NORMAL && p.params.filter.isGray && p.strokes.isEmpty()
                val enc = withContext(renderer.heavy) { Export.encode(m, profile, size, gray) }
                m.release()
                // ID cards are composed on an A4 sheet already: keep that page exact
                val effSize = if (p.kind == PageKind.ID_CARD && size == PageSize.AUTO) PageSize.A4 else size
                val effProfile = if (p.kind == PageKind.ID_CARD && profile == ExportProfile.PRINT) ExportProfile.ORIGINAL else profile
                Export.addToPdf(pdf, enc, effProfile, effSize)
            }
            pdf.close()
        }
        onProgress(pages.size, pages.size)
        out
    }

    /** Each page as a JPEG, for apps that want images. */
    suspend fun buildJpegs(doc: ScanDoc, profile: ExportProfile, onProgress: (Int, Int) -> Unit): List<File> = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "exports/${doc.id}").apply { deleteRecursively(); mkdirs() }
        doc.pages.mapIndexed { i, p ->
            onProgress(i, doc.pages.size)
            val m = renderer.renderMat(doc.id, p, renderSize(profile, PageSize.AUTO))
            val gray = p.params.filter.isGray && p.kind == PageKind.NORMAL && p.strokes.isEmpty()
            val enc = withContext(renderer.heavy) { Export.encode(m, profile, PageSize.AUTO, gray) }
            m.release()
            File(dir, "${safeName(doc.name)} - ${i + 1}.jpg").apply { writeBytes(enc.jpeg) }
        }.also { onProgress(doc.pages.size, doc.pages.size) }
    }

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)

    fun installed(target: ShareTarget): String? =
        target.packages.firstOrNull { pkg ->
            runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }

    fun shareIntent(files: List<File>, mime: String, target: ShareTarget): Intent {
        val uris = ArrayList(files.map { uriFor(it) })
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_STREAM, uris[0]) }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply { putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) }
        }
        send.type = mime
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (target != ShareTarget.ANY) {
            val pkg = installed(target)
            if (pkg != null) {
                send.setPackage(pkg)
                return send
            }
        }
        return Intent.createChooser(send, "Share with").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /**
     * Saves into Documents/NeatScan (PDF) or Pictures/NeatScan (images), visible in the
     * Files app. Returns a readable location.
     */
    suspend fun saveToFolder(file: File, mime: String): String = withContext(Dispatchers.IO) {
        val isPdf = mime == "application/pdf"
        val relDir = (if (isPdf) Environment.DIRECTORY_DOCUMENTS else Environment.DIRECTORY_PICTURES) + "/" + folderName
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (isPdf) MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = ctx.contentResolver
        val uri = resolver.insert(collection, values) ?: error("Could not create the file")
        resolver.openOutputStream(uri)?.use { os -> file.inputStream().use { it.copyTo(os) } }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        "$relDir/${file.name}"
    }

    @Suppress("unused")
    private fun pm(): PackageManager = ctx.packageManager
}
