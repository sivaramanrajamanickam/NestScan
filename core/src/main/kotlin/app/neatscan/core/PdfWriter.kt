package app.neatscan.core

import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Minimal PDF writer that embeds JPEG pages directly (DCTDecode), so file size is exactly
 * what the chosen quality produces: no re-encoding, no bloat.
 */
class PdfWriter(private val out: OutputStream, private val title: String = "Scan") {
    private var pos = 0L
    private val offsets = ArrayList<Long>()
    private val pageIds = ArrayList<Int>()
    private var nextId = 3 // 1 = catalog, 2 = pages, 3.. = content

    init {
        write("%PDF-1.4\n")
        writeBytes(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
        offsets.add(0); offsets.add(0); offsets.add(0) // placeholders for 0, 1, 2
    }

    /**
     * @param pageW page width in points (1/72 inch)
     * @param drawX, drawY, drawW, drawH where the image goes on the page, in points
     *        (origin bottom-left, as PDF does)
     */
    fun addJpegPage(
        jpeg: ByteArray, pxW: Int, pxH: Int, gray: Boolean,
        pageW: Double, pageH: Double,
        drawX: Double = 0.0, drawY: Double = 0.0, drawW: Double = pageW, drawH: Double = pageH,
    ) {
        val imgId = nextId++
        val contentId = nextId++
        val pageId = nextId++
        beginObj(imgId)
        write("<< /Type /XObject /Subtype /Image /Width $pxW /Height $pxH ")
        write("/ColorSpace /${if (gray) "DeviceGray" else "DeviceRGB"} /BitsPerComponent 8 ")
        write("/Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n")
        writeBytes(jpeg)
        write("\nendstream\nendobj\n")

        val content = "q\n${f(drawW)} 0 0 ${f(drawH)} ${f(drawX)} ${f(drawY)} cm\n/Im0 Do\nQ\n"
        val cb = content.toByteArray(Charsets.US_ASCII)
        beginObj(contentId)
        write("<< /Length ${cb.size} >>\nstream\n")
        writeBytes(cb)
        write("\nendstream\nendobj\n")

        beginObj(pageId)
        write("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(pageW)} ${f(pageH)}] ")
        write("/Resources << /XObject << /Im0 $imgId 0 R >> /ProcSet [/PDF /ImageC /ImageB] >> ")
        write("/Contents $contentId 0 R >>\nendobj\n")
        pageIds += pageId
    }

    fun close() {
        // pages tree
        setOffset(2)
        write("2 0 obj\n<< /Type /Pages /Count ${pageIds.size} /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] >>\nendobj\n")
        setOffset(1)
        write("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        val infoId = nextId++
        beginObj(infoId)
        val date = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        write("<< /Title (${escape(title)}) /Producer (NeatScan) /CreationDate (D:${date}Z) >>\nendobj\n")
        val xref = pos
        val count = nextId
        write("xref\n0 $count\n")
        write("0000000000 65535 f \n")
        for (i in 1 until count) {
            write(String.format(Locale.US, "%010d 00000 n \n", offsets.getOrElse(i) { 0L }))
        }
        write("trailer\n<< /Size $count /Root 1 0 R /Info $infoId 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }

    val pageCount get() = pageIds.size

    private fun beginObj(id: Int) {
        setOffset(id)
        write("$id 0 obj\n")
    }

    private fun setOffset(id: Int) {
        while (offsets.size <= id) offsets.add(0)
        offsets[id] = pos
    }

    private fun write(s: String) = writeBytes(s.toByteArray(Charsets.ISO_8859_1))

    private fun writeBytes(b: ByteArray) {
        out.write(b); pos += b.size
    }

    private fun f(v: Double) = String.format(Locale.US, "%.2f", v)

    private fun escape(s: String) = s.map { c ->
        when {
            c == '(' || c == ')' || c == '\\' -> "\\$c"
            c.code in 32..126 -> c.toString()
            else -> "_"
        }
    }.joinToString("")
}
