package com.jyhklam.voi2tx.slides

import com.jyhklam.voi2tx.domain.MapBranch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Opens a written deck as a zip of parts and checks the parts PowerPoint needs. */
class PptxWriterTest {
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())

    private val deck = Deck(
        "Weekly sync",
        listOf(
            TitleSlide("Weekly sync", listOf("Meeting · 21 Dec 2026, 10:00", "48 min")),
            BulletSlide("Key points", listOf(Bullet("Budget is 40k"), Bullet("预算四万"), Bullet("Osmosis", "Water moving across a membrane")), notes = "From 12:00–24:30"),
            TableSlide("To-dos", listOf("To-do", "Owner", "Due"), listOf(listOf("Send sheet", "Amy", "Fri"), listOf("Book venue", "", ""))),
            MindMapSlide("Weekly sync", listOf(MapBranch("Budget", listOf("40k", "Q1")), MapBranch("Hiring", listOf("Contractor")), MapBranch("Venue", emptyList()))),
            PictureSlide("Photo · 12:40", jpeg, 4000, 3000, "12:40 · Whiteboard"),
        ),
    )

    private fun parts(d: Deck = deck): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        PptxWriter.write(d, out)
        val zip = ZipInputStream(out.toByteArray().inputStream())
        val parts = linkedMapOf<String, ByteArray>()
        while (true) {
            val e = zip.nextEntry ?: break
            parts[e.name] = zip.readBytes()
        }
        return parts
    }

    private fun xml(bytes: ByteArray): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(bytes.inputStream())

    private fun Document.all(ns: String, local: String): List<Element> =
        getElementsByTagNameNS(ns, local).let { l -> List(l.length) { l.item(it) as Element } }

    private val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private val P = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private val CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    private val REL = "http://schemas.openxmlformats.org/package/2006/relationships"

    private fun slides(p: Map<String, ByteArray>) = p.keys.filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }.sortedBy { it.filter(Char::isDigit).toInt() }

    @Test
    fun everyPartIsListedAndWellFormed() {
        val p = parts()
        listOf("[Content_Types].xml", "_rels/.rels", "ppt/presentation.xml", "ppt/_rels/presentation.xml.rels", "docProps/core.xml", "docProps/app.xml")
            .forEach { assertTrue(it, it in p) }
        assertEquals(5, slides(p).size)
        // Well-formed.
        p.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (name, bytes) -> runCatching { xml(bytes) }.onFailure { throw AssertionError(name, it) } }
        // Content types cover every part.
        val ct = xml(p.getValue("[Content_Types].xml"))
        val defaults = ct.all(CT, "Default").map { it.getAttribute("Extension") }.toSet()
        val overrides = ct.all(CT, "Override").map { it.getAttribute("PartName").removePrefix("/") }.toSet()
        p.keys.filter { it != "[Content_Types].xml" }.forEach { name ->
            assertTrue(name, name in overrides || name.substringAfterLast('.') in defaults)
        }
        overrides.forEach { assertTrue("override for missing $it", it in p) }
        // Every relationship target exists.
        p.keys.filter { it.endsWith(".rels") }.forEach { relsName ->
            val base = relsName.removeSuffix(".rels").replace("_rels/", "").substringBeforeLast('/', "")
            xml(p.getValue(relsName)).all(REL, "Relationship").forEach { r ->
                val target = r.getAttribute("Target")
                val resolved = resolve(base, target)
                assertTrue("$relsName -> $target ($resolved)", resolved in p)
            }
        }
        // Slide size 16:9.
        val sz = xml(p.getValue("ppt/presentation.xml")).all(P, "sldSz").single()
        assertEquals("12192000", sz.getAttribute("cx"))
        assertEquals("6858000", sz.getAttribute("cy"))
    }

    private fun resolve(base: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val segs = (if (base.isEmpty()) emptyList() else base.split('/')).toMutableList()
        target.split('/').forEach { s -> if (s == "..") segs.removeAt(segs.lastIndex) else segs += s }
        return segs.joinToString("/")
    }

    private fun texts(p: Map<String, ByteArray>, part: String) = xml(p.getValue(part)).all(A, "t").map { it.textContent }

    @Test
    fun allTextIsInTextRuns() {
        val p = parts()
        val all = slides(p).flatMap { texts(p, it) }
        listOf(
            "Weekly sync", "Meeting · 21 Dec 2026, 10:00", "Budget is 40k", "预算四万", "Osmosis", "Water moving across a membrane",
            "Send sheet", "Amy", "Fri", "Book venue", "Budget", "40k", "Q1", "Hiring", "Contractor", "Venue", "12:40 · Whiteboard",
        ).forEach { assertTrue(it, all.contains(it)) }
    }

    @Test
    fun tableIsARealTable() {
        val doc = xml(parts().getValue("ppt/slides/slide3.xml"))
        val tbl = doc.all(A, "tbl").single()
        assertEquals(3, tbl.getElementsByTagNameNS(A, "gridCol").length)
        assertEquals(3, tbl.getElementsByTagNameNS(A, "tr").length)
        assertEquals(9, tbl.getElementsByTagNameNS(A, "tc").length)
    }

    @Test
    fun mindMapUsesConnectedShapes() {
        val doc = xml(parts().getValue("ppt/slides/slide4.xml"))
        val ids = doc.all(P, "cNvPr").map { it.getAttribute("id") }
        assertEquals("ids are unique", ids.size, ids.toSet().size)
        val shapes = doc.all(P, "sp")
        // Centre + 3 branches + 3 leaves.
        assertEquals(7, shapes.size)
        val connectors = doc.all(P, "cxnSp")
        assertEquals(6, connectors.size)
        connectors.forEach { c ->
            val st = (c.getElementsByTagNameNS(A, "stCxn").item(0) as Element).getAttribute("id")
            val end = (c.getElementsByTagNameNS(A, "endCxn").item(0) as Element).getAttribute("id")
            assertTrue(st in ids && end in ids && st != end)
        }
        assertTrue(doc.all(A, "prstGeom").any { it.getAttribute("prst") == "roundRect" })
    }

    @Test
    fun picturesAreEmbedded() {
        val p = parts()
        assertArrayEquals(jpeg, p.getValue("ppt/media/image1.jpeg"))
        val doc = xml(p.getValue("ppt/slides/slide5.xml"))
        assertEquals(1, doc.all(P, "pic").size)
        val ext = doc.all(P, "pic").single().getElementsByTagNameNS(A, "ext").item(0) as Element
        // Aspect ratio kept (4:3).
        val ratio = ext.getAttribute("cx").toDouble() / ext.getAttribute("cy").toDouble()
        assertEquals(4.0 / 3.0, ratio, 0.01)
    }

    @Test
    fun notesAreWritten() {
        val p = parts()
        val notes = p.keys.filter { it.startsWith("ppt/notesSlides/notesSlide") && it.endsWith(".xml") }
        assertEquals(1, notes.size)
        assertTrue(texts(p, notes.single()).contains("From 12:00–24:30"))
        assertTrue("ppt/notesMasters/notesMaster1.xml" in p)
    }

    @Test
    fun runsSetLatinAndEastAsianFonts() {
        val p = parts()
        slides(p).forEach { s ->
            val doc = xml(p.getValue(s))
            doc.all(A, "rPr").forEach { r ->
                assertEquals(s, "Calibri", (r.getElementsByTagNameNS(A, "latin").item(0) as Element).getAttribute("typeface"))
                assertEquals(s, "Microsoft YaHei", (r.getElementsByTagNameNS(A, "ea").item(0) as Element).getAttribute("typeface"))
            }
        }
    }

    @Test
    fun awkwardTextStaysWellFormed() {
        val title = "A & B <c> \"d\" 'e' 😀 \u0001end"
        val p = parts(Deck(title, listOf(TitleSlide(title, emptyList()), BulletSlide(title, listOf(Bullet(title, title)), notes = title))))
        p.filterKeys { it.endsWith(".xml") }.values.forEach { xml(it) }
        assertTrue(texts(p, "ppt/slides/slide1.xml").contains("A & B <c> \"d\" 'e' 😀 end"))
    }

    /** Opt-in: writes a realistic deck to VOI2TX_SAMPLE_PPTX so it can be opened in PowerPoint or LibreOffice. */
    @Test
    fun writesASampleDeckWhenAsked() {
        val path = System.getenv("VOI2TX_SAMPLE_PPTX")?.takeIf { it.isNotBlank() } ?: return
        val jpg = java.io.File(System.getenv("VOI2TX_SAMPLE_JPEG")!!).readBytes()
        val sample = Deck(
            "Weekly sync",
            listOf(
                TitleSlide("Weekly sync", listOf("Meeting · Mon 21 Dec 2026, 10:00", "48 min")),
                BulletSlide("Overview", listOf(Bullet("We agreed the Q1 budget of RM40k, moved the launch to March and decided to hire one contractor for the website. 我们也讨论了市场营销负责人。")), notes = "00:00–48:12"),
                MindMapSlide("Weekly sync", List(8) { MapBranch(listOf("Budget", "Launch", "Hiring", "Venue", "Marketing", "预算", "Risks", "Next steps")[it], listOf("First point", "第二点", "Third point")) }),
                BulletSlide("Key points", List(7) { Bullet("Key point number ${it + 1} about the plan, written as one sentence") }, notes = "00:00–12:00\n12:00–24:30"),
                BulletSlide("Definitions", listOf(Bullet("Osmosis", "Water moving across a membrane from low to high concentration"), Bullet("渗透", "水分子通过半透膜移动"))),
                TableSlide("To-dos", listOf("To-do", "Owner", "Due"), listOf(listOf("Send the budget sheet", "Amy", "Fri 25 Dec"), listOf("Book the venue", "", "next week"), listOf("订购材料", "小王", ""))),
                PictureSlide("Photo · 12:40", jpg, 1600, 1200, "12:40 · Whiteboard plan"),
            ),
        )
        java.io.File(path).outputStream().use { PptxWriter.write(sample, it) }
    }
}
