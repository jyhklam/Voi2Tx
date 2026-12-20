package com.jyhklam.voi2tx.slides

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Writes a [Deck] as a PowerPoint file (Office Open XML): every word a real text box or table cell,
 * the mind map real shapes joined by connectors, photos real pictures. Nothing is drawn as an
 * image, so everything can be edited in PowerPoint, WPS or Google Slides. 16:9.
 */
object PptxWriter {
    const val W = 12_192_000L
    const val H = 6_858_000L
    private const val MARGIN = 457_200L
    const val LATIN = "Calibri"
    const val EAST_ASIAN = "Microsoft YaHei"
    private const val DARK = "1F3864"
    private const val TEXT = "262626"
    private const val MUTED = "595959"
    private const val LIGHT = "DEEAF6"
    private const val PALE = "F2F2F2"

    private const val NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
        "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
        "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val CT_PML = "application/vnd.openxmlformats-officedocument.presentationml"
    private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"

    fun write(deck: Deck, out: OutputStream) {
        val zip = ZipOutputStream(out)
        fun put(name: String, text: String) = put(zip, name, (XML_HEAD + text).toByteArray(Charsets.UTF_8))
        val n = deck.slides.size
        val noted = deck.slides.withIndex().filter { !it.value.notes.isNullOrBlank() }.map { it.index + 1 }
        var image = 0
        val slideImages = deck.slides.map { s -> if (s is PictureSlide) ++image else null }

        put("[Content_Types].xml", contentTypes(n, noted, image > 0))
        put("_rels/.rels", rels(
            "rId1" to ("$R/officeDocument" to "ppt/presentation.xml"),
            "rId2" to ("http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" to "docProps/core.xml"),
            "rId3" to ("$R/extended-properties" to "docProps/app.xml"),
        ))
        put("docProps/core.xml", core(deck.title))
        put("docProps/app.xml", app(n))
        put("ppt/presentation.xml", presentation(n, noted.isNotEmpty()))
        put("ppt/_rels/presentation.xml.rels", rels(
            *buildList {
                add("rId1" to ("$R/slideMaster" to "slideMasters/slideMaster1.xml"))
                for (i in 1..n) add("rId${i + 1}" to ("$R/slide" to "slides/slide$i.xml"))
                add("rId${n + 2}" to ("$R/theme" to "theme/theme1.xml"))
                add("rId${n + 3}" to ("$R/presProps" to "presProps.xml"))
                add("rId${n + 4}" to ("$R/viewProps" to "viewProps.xml"))
                add("rId${n + 5}" to ("$R/tableStyles" to "tableStyles.xml"))
                if (noted.isNotEmpty()) add("rId${n + 6}" to ("$R/notesMaster" to "notesMasters/notesMaster1.xml"))
            }.toTypedArray(),
        ))
        put("ppt/presProps.xml", "<p:presentationPr $NS/>")
        put("ppt/viewProps.xml", "<p:viewPr $NS><p:normalViewPr><p:restoredLeft sz=\"15620\"/><p:restoredTop sz=\"94660\"/></p:normalViewPr><p:gridSpacing cx=\"76200\" cy=\"76200\"/></p:viewPr>")
        put("ppt/tableStyles.xml", "<a:tblStyleLst xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" def=\"{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}\"/>")
        put("ppt/theme/theme1.xml", theme())
        put("ppt/slideMasters/slideMaster1.xml", master())
        put("ppt/slideMasters/_rels/slideMaster1.xml.rels", rels("rId1" to ("$R/slideLayout" to "../slideLayouts/slideLayout1.xml"), "rId2" to ("$R/theme" to "../theme/theme1.xml")))
        put("ppt/slideLayouts/slideLayout1.xml", layout())
        put("ppt/slideLayouts/_rels/slideLayout1.xml.rels", rels("rId1" to ("$R/slideMaster" to "../slideMasters/slideMaster1.xml")))
        if (noted.isNotEmpty()) {
            put("ppt/theme/theme2.xml", theme())
            put("ppt/notesMasters/notesMaster1.xml", notesMaster())
            put("ppt/notesMasters/_rels/notesMaster1.xml.rels", rels("rId1" to ("$R/theme" to "../theme/theme2.xml")))
        }
        deck.slides.forEachIndexed { i, slide ->
            val number = i + 1
            val img = slideImages[i]
            put("ppt/slides/slide$number.xml", slide(slide, img?.let { "rId2" }))
            put("ppt/slides/_rels/slide$number.xml.rels", rels(
                *buildList {
                    add("rId1" to ("$R/slideLayout" to "../slideLayouts/slideLayout1.xml"))
                    if (img != null) add("rId2" to ("$R/image" to "../media/image$img.jpeg"))
                    if (number in noted) add("rId3" to ("$R/notesSlide" to "../notesSlides/notesSlide$number.xml"))
                }.toTypedArray(),
            ))
            if (img != null) put(zip, "ppt/media/image$img.jpeg", (slide as PictureSlide).jpeg)
            if (number in noted) {
                put("ppt/notesSlides/notesSlide$number.xml", notesSlide(slide.notes!!))
                put("ppt/notesSlides/_rels/notesSlide$number.xml.rels", rels(
                    "rId1" to ("$R/notesMaster" to "../notesMasters/notesMaster1.xml"),
                    "rId2" to ("$R/slide" to "../slides/slide$number.xml"),
                ))
            }
        }
        zip.finish()
    }

    private fun put(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    // ---------- Package parts ----------

    private fun contentTypes(n: Int, noted: List<Int>, images: Boolean) = buildString {
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        if (images) append("<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>")
        fun o(part: String, type: String) = append("<Override PartName=\"/$part\" ContentType=\"$type\"/>")
        o("ppt/presentation.xml", "$CT_PML.presentation.main+xml")
        o("ppt/slideMasters/slideMaster1.xml", "$CT_PML.slideMaster+xml")
        o("ppt/slideLayouts/slideLayout1.xml", "$CT_PML.slideLayout+xml")
        o("ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml")
        o("ppt/presProps.xml", "$CT_PML.presProps+xml")
        o("ppt/viewProps.xml", "$CT_PML.viewProps+xml")
        o("ppt/tableStyles.xml", "$CT_PML.tableStyles+xml")
        o("docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml")
        o("docProps/app.xml", "application/vnd.openxmlformats-officedocument.extended-properties+xml")
        for (i in 1..n) o("ppt/slides/slide$i.xml", "$CT_PML.slide+xml")
        if (noted.isNotEmpty()) {
            o("ppt/theme/theme2.xml", "application/vnd.openxmlformats-officedocument.theme+xml")
            o("ppt/notesMasters/notesMaster1.xml", "$CT_PML.notesMaster+xml")
            noted.forEach { o("ppt/notesSlides/notesSlide$it.xml", "$CT_PML.notesSlide+xml") }
        }
        append("</Types>")
    }

    private fun rels(vararg r: Pair<String, Pair<String, String>>) = buildString {
        append("<Relationships xmlns=\"$REL_NS\">")
        r.forEach { (id, t) -> append("<Relationship Id=\"$id\" Type=\"${t.first}\" Target=\"${t.second}\"/>") }
        append("</Relationships>")
    }

    private fun core(title: String) =
        "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
            "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><dc:title>${esc(title)}</dc:title><dc:creator>Voi2Tx</dc:creator></cp:coreProperties>"

    private fun app(n: Int) =
        "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">" +
            "<Application>Voi2Tx</Application><Slides>$n</Slides></Properties>"

    private fun presentation(n: Int, notes: Boolean) = buildString {
        append("<p:presentation $NS saveSubsetFonts=\"1\">")
        append("<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>")
        if (notes) append("<p:notesMasterIdLst><p:notesMasterId r:id=\"rId${n + 6}\"/></p:notesMasterIdLst>")
        append("<p:sldIdLst>")
        for (i in 1..n) append("<p:sldId id=\"${255 + i}\" r:id=\"rId${i + 1}\"/>")
        append("</p:sldIdLst>")
        append("<p:sldSz cx=\"$W\" cy=\"$H\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/>")
        append("</p:presentation>")
    }

    private val emptyTree = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"

    private val clrMap = "bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" " +
        "accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\""

    private fun level(tag: String) = "<a:$tag><a:lvl1pPr><a:defRPr sz=\"1800\"><a:latin typeface=\"+mn-lt\"/><a:ea typeface=\"+mn-ea\"/><a:cs typeface=\"+mn-cs\"/></a:defRPr></a:lvl1pPr></a:$tag>"

    private fun master() = "<p:sldMaster $NS><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg><p:spTree>$emptyTree</p:spTree></p:cSld>" +
        "<p:clrMap $clrMap/><p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst>" +
        "<p:txStyles>${level("titleStyle").replace("a:titleStyle", "p:titleStyle")}${level("bodyStyle").replace("a:bodyStyle", "p:bodyStyle")}${level("otherStyle").replace("a:otherStyle", "p:otherStyle")}</p:txStyles></p:sldMaster>"

    private fun layout() = "<p:sldLayout $NS type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\"><p:spTree>$emptyTree</p:spTree></p:cSld>" +
        "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"

    private fun notesMaster() = "<p:notesMaster $NS><p:cSld><p:spTree>$emptyTree" +
        "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Slide Image Placeholder 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\" noRot=\"1\" noChangeAspect=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"sldImg\" idx=\"2\"/></p:nvPr></p:nvSpPr>" +
        "<p:spPr><a:xfrm><a:off x=\"685800\" y=\"1143000\"/><a:ext cx=\"5486400\" cy=\"3086100\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/><a:ln w=\"12700\"><a:solidFill><a:prstClr val=\"black\"/></a:solidFill></a:ln></p:spPr></p:sp>" +
        "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Notes Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"body\" sz=\"quarter\" idx=\"3\"/></p:nvPr></p:nvSpPr>" +
        "<p:spPr><a:xfrm><a:off x=\"685800\" y=\"4400550\"/><a:ext cx=\"5486400\" cy=\"3600450\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr>" +
        "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang=\"en-US\"/></a:p></p:txBody></p:sp>" +
        "</p:spTree></p:cSld><p:clrMap $clrMap/>" +
        "<p:notesStyle><a:lvl1pPr marL=\"0\" algn=\"l\"><a:defRPr sz=\"1200\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill><a:latin typeface=\"+mn-lt\"/><a:ea typeface=\"+mn-ea\"/><a:cs typeface=\"+mn-cs\"/></a:defRPr></a:lvl1pPr></p:notesStyle></p:notesMaster>"

    private fun notesSlide(notes: String) = "<p:notes $NS><p:cSld><p:spTree>$emptyTree" +
        "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Slide Image Placeholder 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\" noRot=\"1\" noChangeAspect=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"sldImg\"/></p:nvPr></p:nvSpPr><p:spPr/></p:sp>" +
        "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Notes Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"body\" idx=\"1\"/></p:nvPr></p:nvSpPr><p:spPr/>" +
        "<p:txBody><a:bodyPr/><a:lstStyle/>" + notes.lines().joinToString("") { "<a:p>${run(it, 1200, TEXT)}</a:p>" } + "</p:txBody></p:sp>" +
        "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:notes>"

    private fun theme(): String {
        fun sys(name: String, v: String) = "<a:$name><a:srgbClr val=\"$v\"/></a:$name>"
        fun font(kind: String) = "<a:$kind><a:latin typeface=\"$LATIN\"/><a:ea typeface=\"$EAST_ASIAN\"/><a:cs typeface=\"\"/></a:$kind>"
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        val line = "<a:ln w=\"6350\"><a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill></a:ln>"
        return "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Voi2Tx\"><a:themeElements>" +
            "<a:clrScheme name=\"Voi2Tx\">" + sys("dk1", "000000") + sys("lt1", "FFFFFF") + sys("dk2", "1F3864") + sys("lt2", "E7E6E6") +
            sys("accent1", "2F5597") + sys("accent2", "ED7D31") + sys("accent3", "A5A5A5") + sys("accent4", "FFC000") +
            sys("accent5", "5B9BD5") + sys("accent6", "70AD47") + sys("hlink", "0563C1") + sys("folHlink", "954F72") + "</a:clrScheme>" +
            "<a:fontScheme name=\"Voi2Tx\">${font("majorFont")}${font("minorFont")}</a:fontScheme>" +
            "<a:fmtScheme name=\"Voi2Tx\"><a:fillStyleLst>$fill$fill$fill</a:fillStyleLst><a:lnStyleLst>$line$line$line</a:lnStyleLst>" +
            "<a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>" +
            "<a:bgFillStyleLst>$fill$fill$fill</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
    }

    // ---------- Slides ----------

    private class Ids {
        private var next = 2
        fun next() = next++
    }

    private fun slide(slide: Slide, imageRel: String?): String {
        val ids = Ids()
        val shapes = when (slide) {
            is TitleSlide -> titleSlide(slide, ids)
            is BulletSlide -> heading(slide.title, ids) + bullets(slide.bullets, ids)
            is TableSlide -> heading(slide.title, ids) + table(slide, ids)
            is MindMapSlide -> mindMap(slide, ids)
            is PictureSlide -> heading(slide.title, ids) + picture(slide, imageRel!!, ids)
        }
        return "<p:sld $NS><p:cSld><p:spTree>$emptyTree$shapes</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    private fun xfrm(x: Long, y: Long, cx: Long, cy: Long, extra: String = "") =
        "<a:xfrm$extra><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>"

    private fun rPr(size: Int, color: String, bold: Boolean) =
        "<a:rPr lang=\"en-US\" sz=\"$size\"${if (bold) " b=\"1\"" else ""} dirty=\"0\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill>" +
            "<a:latin typeface=\"$LATIN\"/><a:ea typeface=\"$EAST_ASIAN\"/><a:cs typeface=\"$LATIN\"/></a:rPr>"

    private fun run(text: String, size: Int, color: String, bold: Boolean = false) = "<a:r>${rPr(size, color, bold)}<a:t>${esc(text)}</a:t></a:r>"

    private fun textBox(
        id: Int, name: String, x: Long, y: Long, cx: Long, cy: Long, paragraphs: String,
        geom: String = "rect", fill: String? = null, anchor: String = "t",
    ): String {
        val fillXml = fill?.let { "<a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill><a:ln w=\"12700\"><a:solidFill><a:srgbClr val=\"$DARK\"/></a:solidFill></a:ln>" } ?: "<a:noFill/>"
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"${esc(name)} $id\"/><p:cNvSpPr${if (fill == null) " txBox=\"1\"" else ""}/><p:nvPr/></p:nvSpPr>" +
            "<p:spPr>${xfrm(x, y, cx, cy)}<a:prstGeom prst=\"$geom\"><a:avLst/></a:prstGeom>$fillXml</p:spPr>" +
            "<p:txBody><a:bodyPr wrap=\"square\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\" rtlCol=\"0\" anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>"
    }

    private fun para(text: String, size: Int, color: String, bold: Boolean = false, align: String = "l") =
        "<a:p><a:pPr algn=\"$align\"/>${run(text, size, color, bold)}</a:p>"

    private fun heading(title: String, ids: Ids) =
        textBox(ids.next(), "Title", MARGIN, 304_800, W - 2 * MARGIN, 914_400, para(title, 3200, DARK, bold = true), anchor = "b")

    private fun titleSlide(s: TitleSlide, ids: Ids) =
        textBox(ids.next(), "Title", MARGIN, 1_828_800, W - 2 * MARGIN, 1_600_200, para(s.title, 4400, DARK, bold = true, align = "ctr"), anchor = "b") +
            if (s.lines.isEmpty()) "" else textBox(ids.next(), "Subtitle", MARGIN, 3_543_300, W - 2 * MARGIN, 1_828_800, s.lines.joinToString("") { para(it, 2000, MUTED, align = "ctr") })

    private fun bullets(items: List<Bullet>, ids: Ids): String {
        val body = items.joinToString("") { b ->
            "<a:p><a:pPr marL=\"342900\" indent=\"-342900\"><a:buFont typeface=\"Arial\"/><a:buChar char=\"•\"/></a:pPr>${run(b.text, 2000, TEXT)}</a:p>" +
                (b.sub?.let { "<a:p><a:pPr marL=\"685800\" lvl=\"1\" indent=\"0\"><a:buNone/></a:pPr>${run(it, 1600, MUTED)}</a:p>" } ?: "")
        }
        return textBox(ids.next(), "Content", MARGIN, 1_371_600, W - 2 * MARGIN, H - 1_371_600 - MARGIN, body)
    }

    private fun table(s: TableSlide, ids: Ids): String {
        val cols = s.header.size.coerceAtLeast(1)
        val width = W - 2 * MARGIN
        val first = if (cols == 1) width else width * 55 / 100
        val rest = if (cols == 1) 0 else (width - first) / (cols - 1)
        val widths = List(cols) { if (it == 0) first else rest }
        val rowH = 457_200L
        fun cell(text: String, header: Boolean) = "<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>" +
            "<a:p>${run(text, if (header) 1600 else 1400, if (header) "FFFFFF" else TEXT, bold = header)}</a:p></a:txBody>" +
            "<a:tcPr><a:solidFill><a:srgbClr val=\"${if (header) DARK else "FFFFFF"}\"/></a:solidFill></a:tcPr></a:tc>"
        fun row(cells: List<String>, header: Boolean) = "<a:tr h=\"$rowH\">" + List(cols) { cell(cells.getOrElse(it) { "" }, header) }.joinToString("") + "</a:tr>"
        val id = ids.next()
        return "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"$id\" name=\"Table $id\"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>" +
            "<p:xfrm><a:off x=\"$MARGIN\" y=\"1371600\"/><a:ext cx=\"$width\" cy=\"${rowH * (s.rows.size + 1)}\"/></p:xfrm>" +
            "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr firstRow=\"1\" bandRow=\"1\"/>" +
            "<a:tblGrid>" + widths.joinToString("") { "<a:gridCol w=\"$it\"/>" } + "</a:tblGrid>" +
            row(s.header, true) + s.rows.joinToString("") { row(it, false) } +
            "</a:tbl></a:graphicData></a:graphic></p:graphicFrame>"
    }

    private class Box(val id: Int, val cx: Long, val cy: Long, val w: Long, val h: Long)

    private fun mindMap(s: MindMapSlide, ids: Ids): String {
        val out = StringBuilder()
        val midX = W / 2
        val midY = H / 2
        fun box(text: String, cx: Long, cy: Long, w: Long, h: Long, size: Int, fill: String, color: String, bold: Boolean): Box {
            val x = (cx - w / 2).coerceIn(MARGIN / 2, W - MARGIN / 2 - w)
            val y = (cy - h / 2).coerceIn(MARGIN / 2, H - MARGIN / 2 - h)
            val id = ids.next()
            val sp = textBox(id, "Mind map", x, y, w, h, para(text, size, color, bold, "ctr"), geom = "roundRect", fill = fill, anchor = "ctr")
            out.append(sp)
            return Box(id, x + w / 2, y + h / 2, w, h)
        }
        fun connect(a: Box, b: Box, sideways: Boolean = false) {
            // Connection sites of a rounded rectangle: 0 top, 1 left, 2 bottom, 3 right.
            val dx = b.cx - a.cx
            val dy = b.cy - a.cy
            val horizontal = sideways || abs(dx) * a.h >= abs(dy) * a.w
            val (sa, sb) = if (horizontal) (if (dx >= 0) 3 to 1 else 1 to 3) else (if (dy >= 0) 2 to 0 else 0 to 2)
            fun site(bx: Box, i: Int) = when (i) {
                0 -> bx.cx to bx.cy - bx.h / 2
                1 -> bx.cx - bx.w / 2 to bx.cy
                2 -> bx.cx to bx.cy + bx.h / 2
                else -> bx.cx + bx.w / 2 to bx.cy
            }
            val (x1, y1) = site(a, sa)
            val (x2, y2) = site(b, sb)
            val flip = (if (x2 < x1) " flipH=\"1\"" else "") + (if (y2 < y1) " flipV=\"1\"" else "")
            val id = ids.next()
            out.append(
                "<p:cxnSp><p:nvCxnSpPr><p:cNvPr id=\"$id\" name=\"Connector $id\"/><p:cNvCxnSpPr><a:stCxn id=\"${a.id}\" idx=\"$sa\"/><a:endCxn id=\"${b.id}\" idx=\"$sb\"/></p:cNvCxnSpPr><p:nvPr/></p:nvCxnSpPr>" +
                    "<p:spPr>${xfrm(minOf(x1, x2), minOf(y1, y2), abs(x2 - x1), abs(y2 - y1), flip)}<a:prstGeom prst=\"straightConnector1\"><a:avLst/></a:prstGeom>" +
                    "<a:ln w=\"19050\"><a:solidFill><a:srgbClr val=\"$DARK\"/></a:solidFill></a:ln></p:spPr></p:cxnSp>",
            )
        }
        val centre = box(s.centre, midX, midY, 2_560_320, 868_680, 2000, DARK, "FFFFFF", bold = true)
        val n = s.branches.size
        val leafW = 1_645_920L
        val leafH = 365_760L
        // Leaves of left and right branches go in one column per side, spaced so none overlap;
        // leaves of a branch at the top or bottom sit side by side above or below it.
        class Leaf(val branch: Box, val text: String, val wantedY: Long)
        val sideLeaves = mapOf(1 to mutableListOf<Leaf>(), -1 to mutableListOf())
        s.branches.forEachIndexed { i, b ->
            val angle = Math.toRadians(-90.0 + i * 360.0 / n.coerceAtLeast(1))
            val ux = cos(angle)
            val uy = sin(angle)
            val branch = box(b.topic, midX + (ux * 3_017_520).toLong(), midY + (uy * 1_737_360).toLong(), 2_103_120, 594_360, 1400, LIGHT, DARK, bold = true)
            connect(centre, branch)
            b.leaves.forEachIndexed { j, leaf ->
                val k = j - (b.leaves.size - 1) / 2.0
                if (abs(ux) > 0.3) {
                    sideLeaves.getValue(if (ux > 0) 1 else -1).add(Leaf(branch, leaf, branch.cy + (k * 457_200).toLong()))
                } else {
                    val lx = branch.cx + (k * 1_737_360).toLong()
                    val ly = branch.cy + (if (uy > 0) 1L else -1L) * 640_080
                    connect(branch, box(leaf, lx, ly, leafW, leafH, 1000, PALE, TEXT, bold = false))
                }
            }
        }
        val top = MARGIN / 2 + leafH / 2
        val bottom = H - MARGIN / 2 - leafH / 2
        for ((dir, entries) in sideLeaves) {
            if (entries.isEmpty()) continue
            val step = minOf(457_200L, (bottom - top) / (entries.size - 1).coerceAtLeast(1))
            val sorted = entries.sortedBy { it.wantedY }
            val ys = LongArray(sorted.size) { sorted[it].wantedY }
            for (i in ys.indices) ys[i] = maxOf(ys[i], if (i == 0) top else ys[i - 1] + step)
            val over = ys.last() - bottom
            if (over > 0) for (i in ys.indices) ys[i] -= over
            for (i in ys.indices.reversed()) ys[i] = maxOf(ys[i], top + i * step)
            val lx = if (dir > 0) W - MARGIN / 2 - leafW / 2 else MARGIN / 2 + leafW / 2
            sorted.forEachIndexed { i, leaf ->
                connect(leaf.branch, box(leaf.text, lx, ys[i], leafW, leafH, 1000, PALE, TEXT, bold = false), sideways = true)
            }
        }
        return out.toString()
    }

    private fun picture(s: PictureSlide, rel: String, ids: Ids): String {
        val areaX = MARGIN
        val areaY = 1_371_600L
        val areaW = W - 2 * MARGIN
        val areaH = H - areaY - 1_005_840
        val ratio = s.widthPx.coerceAtLeast(1).toDouble() / s.heightPx.coerceAtLeast(1)
        val (w, h) = if (areaW / ratio <= areaH) areaW to (areaW / ratio).toLong() else (areaH * ratio).toLong() to areaH
        val x = areaX + (areaW - w) / 2
        val y = areaY + (areaH - h) / 2
        val id = ids.next()
        return "<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"Picture $id\" descr=\"${esc(s.caption)}\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr><p:nvPr/></p:nvPicPr>" +
            "<p:blipFill><a:blip r:embed=\"$rel\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>" +
            "<p:spPr>${xfrm(x, y, w, h)}<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>" +
            textBox(ids.next(), "Caption", MARGIN, H - 914_400, W - 2 * MARGIN, 548_640, para(s.caption, 1600, MUTED, align = "ctr"))
    }

    /** Escapes XML and drops characters XML 1.0 does not allow (emoji and other non-BMP characters are kept). */
    fun esc(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            val allowed = cp == 0x9 || cp == 0xA || cp == 0xD || cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF
            if (!allowed) continue
            when (cp) {
                '&'.code -> append("&amp;")
                '<'.code -> append("&lt;")
                '>'.code -> append("&gt;")
                '"'.code -> append("&quot;")
                '\''.code -> append("&apos;")
                else -> appendCodePoint(cp)
            }
        }
    }
}
