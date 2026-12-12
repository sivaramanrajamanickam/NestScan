package app.neatscan.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

class CoreTest {
    companion object {
        val outDir = File(System.getProperty("neatscan.out", "build/test-out")).apply { mkdirs() }

        @JvmStatic
        @BeforeClass
        fun load() {
            nu.pattern.OpenCV.loadLocally()
        }

        /** A white A4-ish page with lines of "text". */
        fun makePage(w: Int = 1000, h: Int = 1414, seed: Int = 1): Mat {
            val page = Mat(h, w, CvType.CV_8UC3, Scalar(245.0, 248.0, 250.0))
            val rnd = Random(seed)
            var y = 140
            Imgproc.putText(page, "INVOICE  No. 2026-118", Point(80.0, 100.0), Imgproc.FONT_HERSHEY_DUPLEX, 1.6, Scalar(40.0, 40.0, 40.0), 3)
            while (y < h - 100) {
                val words = (4..9).random(rnd)
                var x = 80
                repeat(words) {
                    val len = (3..9).random(rnd)
                    val word = (1..len).map { ('a' + rnd.nextInt(26)) }.joinToString("")
                    Imgproc.putText(page, word, Point(x.toDouble(), y.toDouble()), Imgproc.FONT_HERSHEY_SIMPLEX, 0.9, Scalar(30.0, 30.0, 30.0), 2)
                    x += len * 19 + 20
                }
                y += 48
            }
            return page
        }

        fun texturedBackground(w: Int, h: Int): Mat {
            val bg = Mat(h, w, CvType.CV_8UC3, Scalar(60.0, 90.0, 130.0))
            val noise = Mat(h, w, CvType.CV_8UC3)
            Core.randn(noise, 0.0, 25.0)
            Imgproc.GaussianBlur(noise, noise, Size(0.0, 0.0), 2.0)
            Core.add(bg, noise, bg)
            // wood-ish stripes
            for (i in 0 until h step 23) Imgproc.line(bg, Point(0.0, i.toDouble()), Point(w.toDouble(), i + 40.0), Scalar(45.0, 70.0, 105.0), 4)
            noise.release()
            return bg
        }

        /** Projects a page into a photo at the given corners. */
        fun photo(page: Mat, corners: List<Point>, w: Int = 1600, h: Int = 1200): Mat {
            val bg = texturedBackground(w, h)
            val src = MatOfPoint2f(Point(0.0, 0.0), Point(page.cols() - 1.0, 0.0), Point(page.cols() - 1.0, page.rows() - 1.0), Point(0.0, page.rows() - 1.0))
            val dst = MatOfPoint2f(*corners.toTypedArray())
            val m = Imgproc.getPerspectiveTransform(src, dst)
            val warped = Mat()
            Imgproc.warpPerspective(page, warped, m, Size(w.toDouble(), h.toDouble()))
            val mask = Mat.zeros(h, w, CvType.CV_8UC1)
            Imgproc.fillPoly(mask, listOf(MatOfPoint(*corners.toTypedArray())), Scalar(255.0))
            warped.copyTo(bg, mask)
            // uneven light: darker towards the right
            val light = Mat(h, w, CvType.CV_32FC3)
            for (x in 0 until w step 1) {
                val f = 1.0 - 0.35 * x / w
                Imgproc.line(light, Point(x.toDouble(), 0.0), Point(x.toDouble(), h.toDouble()), Scalar(f, f, f))
            }
            val bf = Mat(); bg.convertTo(bf, CvType.CV_32FC3)
            Core.multiply(bf, light, bf)
            bf.convertTo(bg, CvType.CV_8UC3)
            return bg
        }
    }

    /** Real pinhole-camera view of a 210 x 297 page, so the aspect ratio can be recovered. */
    private fun projectPage(tiltX: Double, tiltY: Double, spin: Double): List<Point> {
        val f = 1300.0; val cx = 800.0; val cy = 600.0; val dist = 520.0
        val pts = listOf(-105.0 to -148.5, 105.0 to -148.5, 105.0 to 148.5, -105.0 to 148.5)
        val ax = Math.toRadians(tiltX); val ay = Math.toRadians(tiltY); val az = Math.toRadians(spin)
        return pts.map { (x0, y0) ->
            var x = x0 * Math.cos(az) - y0 * Math.sin(az)
            var y = x0 * Math.sin(az) + y0 * Math.cos(az)
            var z = 0.0
            val y1 = y * Math.cos(ax) - z * Math.sin(ax); val z1 = y * Math.sin(ax) + z * Math.cos(ax)
            y = y1; z = z1
            val x2 = x * Math.cos(ay) + z * Math.sin(ay); val z2 = -x * Math.sin(ay) + z * Math.cos(ay)
            x = x2; z = z2 + dist
            Point(cx + f * x / z, cy + f * y / z)
        }
    }

    private fun save(name: String, m: Mat) { Imgcodecs.imwrite(File(outDir, name).path, m) }

    @Test
    fun detectsPerspectivePage() {
        val page = makePage()
        val corners = projectPage(tiltX = 28.0, tiltY = -12.0, spin = 4.0)
        val img = photo(page, corners)
        save("01_photo.jpg", img)
        val d = EdgeDetector.detect(img)
        val q = d.quad.scale(img.cols().toDouble(), img.rows().toDouble())
        val expect = corners.map { Pt(it.x, it.y) }
        q.points.zip(expect).forEach { (a, b) -> assertTrue("corner $a vs $b", a.dist(b) < 18) }
        assertTrue(d.confidence > 0.2)

        val out = Pipeline.process(img, PageParams(quad = d.quad, outline = d.outline, filter = Filter.MAGIC), 2000)
        save("02_magic.jpg", out)
        val ratio = out.rows().toDouble() / out.cols()
        assertEquals(1.414, ratio, 0.08)
        for (f in Filter.entries) save("03_filter_${f.name}.jpg", Pipeline.process(img, PageParams(quad = d.quad, outline = d.outline, filter = f), 1200))
    }

    @Test
    fun fillsTornCorner() {
        val page = makePage(seed = 3)
        val corners = listOf(Point(300.0, 80.0), Point(1300.0, 80.0), Point(1300.0, 1150.0), Point(300.0, 1150.0))
        val img = photo(page, corners)
        // "tear" the top-right corner: the desk shows through
        val tear = MatOfPoint(Point(1150.0, 79.0), Point(1301.0, 79.0), Point(1301.0, 260.0))
        val bg = texturedBackground(img.cols(), img.rows())
        val m = Mat.zeros(img.size(), CvType.CV_8UC1)
        Imgproc.fillPoly(m, listOf(tear), Scalar(255.0))
        bg.copyTo(img, m)
        save("04_torn.jpg", img)
        val d = EdgeDetector.detect(img)
        for (mode in listOf(FillMode.NONE, FillMode.SMART, FillMode.WHITE)) {
            val out = Pipeline.process(img, PageParams(quad = d.quad, outline = d.outline, filter = Filter.ORIGINAL, fill = mode, flatten = false), 1400)
            save("05_fill_${mode.name}.jpg", out)
            if (mode != FillMode.NONE) {
                // top-right area should now be paper-light
                val roi = Mat(out, org.opencv.core.Rect(out.cols() - 40, 5, 30, 30))
                val mean = Core.mean(roi)
                assertTrue("corner brightness ${mean.`val`.toList()}", mean.`val`[1] > 170)
            }
        }
    }

    @Test
    fun deskewFindsTilt() {
        val page = makePage(seed = 5)
        val tilted = Warp.rotateSmall(page, 4.0)
        val a = Deskew.estimateAngle(tilted)
        assertEquals(-4.0, a, 0.6)
    }

    @Test
    fun handwritingTidy() {
        val w = 1200; val h = 1500
        val page = Mat(h, w, CvType.CV_8UC3, Scalar(235.0, 240.0, 242.0))
        // ruled lines
        for (y in 120 until h step 60) Imgproc.line(page, Point(0.0, y.toDouble()), Point(w.toDouble(), y.toDouble()), Scalar(220.0, 200.0, 170.0), 2)
        val rnd = Random(7)
        var y = 170.0
        repeat(14) {
            val line = Mat(110, 1000, CvType.CV_8UC3, Scalar(255.0, 255.0, 255.0))
            val txt = (1..(3..5).random(rnd)).joinToString(" ") { (1..(3..7).random(rnd)).map { 'a' + rnd.nextInt(26) }.joinToString("") }
            Imgproc.putText(line, txt, Point(10.0, 70.0), Imgproc.FONT_HERSHEY_SCRIPT_SIMPLEX, 1.9, Scalar(140.0, 40.0, 20.0), 3)
            val ang = rnd.nextDouble(-5.0, 5.0)
            val rot = Warp.rotateSmall(line, ang, Core.BORDER_CONSTANT, Scalar(255.0, 255.0, 255.0))
            val x = 60 + rnd.nextInt(0, 60)
            val roi = Mat(page, org.opencv.core.Rect(x, y.toInt() - 60, 1000, 110))
            val inkMask = Mat()
            val g = Enhance.toGray(rot)
            Imgproc.threshold(g, inkMask, 200.0, 255.0, Imgproc.THRESH_BINARY_INV)
            rot.copyTo(roi, inkMask)
            y += 70 + rnd.nextInt(0, 45)
        }
        save("06_hand_before.jpg", page)
        val out = Handwriting.tidy(page)
        save("07_hand_after.jpg", out)
        println("tidy out ${out.cols()}x${out.rows()}")
        assertTrue(out.cols() == w)
        val inked = Enhance.applyFilter(page, Filter.INK)
        save("08_hand_ink.jpg", inked)
    }

    @Test
    fun idCardPage() {
        val front = Mat(540, 856, CvType.CV_8UC3, Scalar(200.0, 160.0, 90.0))
        Imgproc.putText(front, "FRONT", Point(300.0, 280.0), Imgproc.FONT_HERSHEY_DUPLEX, 3.0, Scalar(255.0, 255.0, 255.0), 5)
        val back = Mat(856, 540, CvType.CV_8UC3, Scalar(120.0, 180.0, 120.0))
        Imgproc.putText(back, "BACK", Point(100.0, 420.0), Imgproc.FONT_HERSHEY_DUPLEX, 3.0, Scalar(255.0, 255.0, 255.0), 5)
        val page = IdCard.compose(front, back, 150)
        save("09_idcard.jpg", page)
        assertEquals(297 / 25.4 * 150, page.rows().toDouble(), 2.0)
    }

    @Test
    fun pdfIsWellFormed() {
        val page = makePage()
        val bos = ByteArrayOutputStream()
        val pdf = PdfWriter(bos, "Test (scan)")
        for (p in ExportProfile.entries) {
            val e = Export.encode(page, p, PageSize.A4, gray = p == ExportProfile.SHARE)
            Export.addToPdf(pdf, e, p, PageSize.A4)
        }
        val e = Export.encode(page, ExportProfile.ORIGINAL, PageSize.AUTO, false)
        Export.addToPdf(pdf, e, ExportProfile.ORIGINAL, PageSize.AUTO)
        pdf.close()
        val bytes = bos.toByteArray()
        File(outDir, "10_test.pdf").writeBytes(bytes)
        val s = String(bytes, Charsets.ISO_8859_1)
        assertTrue(s.startsWith("%PDF-1.4"))
        assertTrue(s.trimEnd().endsWith("%%EOF"))
        assertTrue(s.contains("/Count 4"))
    }

    @Test
    fun aspectEstimate() {
        // frontal: should equal the plain ratio
        val q = Quad(Pt(100.0, 100.0), Pt(300.0, 100.0), Pt(300.0, 400.0), Pt(100.0, 400.0))
        assertEquals(200.0 / 300.0, PerspectiveMath.estimateAspect(q, 800.0, 600.0)!!, 0.01)
    }
}
