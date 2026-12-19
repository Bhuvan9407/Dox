package com.bhuvan.dox.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PptxReaderTests {

    private fun corpusFile(name: String): File {
        val url = requireNotNull(javaClass.classLoader?.getResource("pptx-corpus/$name")) {
            "Missing test resource pptx-corpus/$name"
        }
        return File(url.toURI())
    }

    @Test
    fun parsesThemeInheritanceAndMasterDecor() {
        val pres = PptxDocumentEngine.openSync(corpusFile("01_basic_theme_inheritance.pptx"))
        assertEquals(1, pres.slides.size)
        assertEquals(0xFF2563EB.toInt(), pres.theme.resolveSchemeColor("accent1"))
        assertEquals("Calibri Light", pres.theme.resolveFontName("+mj-lt"))
        assertEquals("Calibri", pres.theme.resolveFontName("+mn-lt"))

        val s = PptxDocumentEngine.loadSlideSync(pres, 0)
        // Background inherited from master bg1 -> lt1 (#FFFFFF)
        assertEquals(PptxFill.Solid(0xFFFFFFFF.toInt()), s.background)
        // Master accent bar + Title + Body
        assertEquals(3, s.shapes.size)
        val masterBar = s.shapes[0] as PptxShape.AutoShape
        assertEquals("MasterAccent", masterBar.name)
        assertEquals(PptxFill.Solid(0xFF2563EB.toInt()), masterBar.fill)

        val title = s.shapes[1] as PptxShape.AutoShape
        assertEquals(600_000.0, title.transform.x, 1.0) // inherited from layout!
        val titleRun = title.textBody!!.paragraphs[0].runs[0]
        assertEquals("Inherited Title & Color", titleRun.text)
        assertEquals(36f, titleRun.fontSizePt, 0.01f)
        assertTrue(titleRun.bold)
        assertEquals(0xFF2563EB.toInt(), titleRun.colorArgb)
        assertEquals("Calibri Light", titleRun.fontFamily)

        val body = s.shapes[2] as PptxShape.AutoShape
        val p0 = body.textBody!!.paragraphs[0]
        val p1 = body.textBody!!.paragraphs[1]
        assertEquals(22f, p0.runs[0].fontSizePt, 0.01f)
        assertTrue(p0.bullet is PptxBullet.Char)
        assertEquals(18f, p1.runs[0].fontSizePt, 0.01f)
    }

    @Test
    fun parsesPythonPptxPresetsAndGroups() {
        val pres = PptxDocumentEngine.openSync(corpusFile("02_shapes_and_presets.pptx"))
        val s = PptxDocumentEngine.loadSlideSync(pres, 0)
        val autoShapes = s.shapes.filterIsInstance<PptxShape.AutoShape>()
        assertEquals(8, autoShapes.size)
        assertTrue(autoShapes.any { it.presetGeom == "roundRect" })
        assertTrue(autoShapes.any { it.presetGeom == "star5" })
        assertTrue(autoShapes.any { it.presetGeom == "rightArrow" })

        val grpPres = PptxDocumentEngine.openSync(corpusFile("03_transforms_and_groups.pptx"))
        val gs = PptxDocumentEngine.loadSlideSync(grpPres, 0)
        val grp = gs.shapes.filterIsInstance<PptxShape.GroupShape>().single()
        assertEquals(15f, grp.transform.rotDeg, 0.01f)
        assertEquals(2, grp.children.size)
        val flipped = grp.children[1] as PptxShape.AutoShape
        assertTrue(flipped.transform.flipH && flipped.transform.flipV)
    }

    @Test
    fun parsesGradientsCustomGeomLinesAndShadows() {
        val pres = PptxDocumentEngine.openSync(corpusFile("04_fills_and_lines.pptx"))
        val s = PptxDocumentEngine.loadSlideSync(pres, 0)
        val box = s.shapes.first { it.name == "GradientBox" } as PptxShape.AutoShape
        assertTrue(box.fill is PptxFill.Gradient)
        assertNotNull(box.shadow)
        assertEquals(12_000f, box.adjusts["adj"]!!, 1f)

        val custom = s.shapes.first { it.name == "CustomShape" } as PptxShape.AutoShape
        assertEquals(1, custom.customPaths.size)
        assertEquals(4, custom.customPaths[0].commands.size)
        assertEquals(PptxDashStyle.DASH, custom.line.dash)

        val conn = s.shapes.first { it.name == "ArrowLine" } as PptxShape.AutoShape
        assertTrue(conn.isConnector)
        assertEquals(PptxArrowType.OVAL, conn.line.headEnd.type)
        assertEquals(PptxArrowType.TRIANGLE, conn.line.tailEnd.type)
    }

    @Test
    fun parsesImageCropTableSmartArtAndPlaceholders() {
        val picPres = PptxDocumentEngine.openSync(corpusFile("05_images_and_crop.pptx"))
        val picSlide = PptxDocumentEngine.loadSlideSync(picPres, 0)
        val pic = picSlide.shapes.filterIsInstance<PptxShape.PictureShape>().single()
        assertEquals("ppt/media/image1.png", pic.mediaPath)
        assertEquals(0.1f, pic.cropL, 0.001f)
        assertEquals(0.1f, pic.cropR, 0.001f)

        val tblPres = PptxDocumentEngine.openSync(corpusFile("06_tables_and_merges.pptx"))
        val tblSlide = PptxDocumentEngine.loadSlideSync(tblPres, 0)
        val tbl = tblSlide.shapes.filterIsInstance<PptxShape.TableShape>().single().table
        assertEquals(3, tbl.colWidthsEmu.size)
        assertEquals(2, tbl.rows.size)
        assertEquals(2, tbl.rows[0].cells[0].gridSpan)
        assertTrue(tbl.rows[0].cells[1].hMerge)
        assertEquals("Merged Header", tbl.rows[0].cells[0].textBody?.plainText)

        val saPres = PptxDocumentEngine.openSync(corpusFile("07_smartart_and_placeholders.pptx"))
        val saSlide = PptxDocumentEngine.loadSlideSync(saPres, 0)
        val smartArt = saSlide.shapes.filterIsInstance<PptxShape.SmartArtShape>().single()
        assertEquals(2, smartArt.cachedShapes.size)
        val chartPh = saSlide.shapes.filterIsInstance<PptxShape.PlaceholderShape>().single()
        assertEquals("Chart", chartPh.kind)
    }

    @Test
    fun parsesTransitionsHiddenSlidesNotesAutofitAndRtl() {
        val pres = PptxDocumentEngine.openSync(corpusFile("08_transitions_hidden_notes.pptx"))
        assertEquals(3, pres.slides.size)
        assertEquals(PptxTransitionType.FADE, pres.slides[0].transition.type)
        assertEquals(3000, pres.slides[0].transition.advanceAfterMs)
        assertTrue(pres.slides[1].isHidden)
        assertFalse(pres.slides[0].isHidden)
        assertEquals(PptxTransitionType.PUSH, pres.slides[2].transition.type)

        val s0 = PptxDocumentEngine.loadSlideSync(pres, 0)
        assertEquals("Remember to mention Dox native rendering!", s0.notesText)
        assertTrue(s0.searchableText.contains("native rendering"))

        val txtPres = PptxDocumentEngine.openSync(corpusFile("09_text_autofit_rtl.pptx"))
        val ts = PptxDocumentEngine.loadSlideSync(txtPres, 0)
        val box = ts.shapes.first { it.name == "AutofitBox" } as PptxShape.AutoShape
        val tb = box.textBody!!
        assertEquals(0.8f, tb.fontScale, 0.001f)
        assertEquals(0.1f, tb.lineSpaceReduction, 0.001f)
        assertEquals(PptxTextAnchor.CENTER, tb.anchor)
        assertTrue(tb.paragraphs[0].bullet is PptxBullet.AutoNum)
        assertEquals("https://example.com", tb.paragraphs[1].runs[0].hyperlink)
        assertTrue(tb.paragraphs[2].rtl)
        assertEquals("1", tb.paragraphs[3].runs[0].text) // slidenum field resolved
    }

    @Test
    fun parsesAllCorpusFilesCleanly() {
        val dir = corpusFile("01_basic_theme_inheritance.pptx").parentFile!!
        val files = dir.listFiles { f -> f.extension == "pptx" }!!.sortedBy { it.name }
        assertEquals(9, files.size)
        for (f in files) {
            val pres = PptxDocumentEngine.openSync(f)
            assertTrue("${f.name} has slides", pres.slides.isNotEmpty())
            for (i in pres.slides.indices) {
                val s = PptxDocumentEngine.loadSlideSync(pres, i)
                assertNotNull(s.background)
            }
        }
        assertEquals("Carlito-Bold.ttf", OfficeFonts.assetFileName("Calibri", true, false))
        assertEquals("LiberationSans-Regular.ttf", OfficeFonts.assetFileName("Arial", false, false))
    }

    @Test
    fun legacyGroupChildScaleMapsCoordinatesWithoutScalingEmu() {
        // Exact values from a PowerPoint 97-2003 1/576" group (e.g., slide 8: 2110x / 3897x)
        val emuToPx = 1080f / 12_192_000f
        val groupPixelW = (2_641_922.0 * emuToPx).toFloat()
        val groupPixelH = (2_860_362.0 * emuToPx).toFloat()

        val (sx, sy) = SlideRenderer.groupChildScale(
            groupPixelW = groupPixelW,
            groupPixelH = groupPixelH,
            chExtX = 1252.0,
            chExtY = 734.0,
            parentScaleX = emuToPx,
            parentScaleY = emuToPx,
        )

        // Child covering [chOff..chOff+chExt] maps exactly to [0..groupPixelW/H]
        assertEquals(groupPixelW, (1252.0 * sx).toFloat(), 0.01f)
        assertEquals(groupPixelH, (734.0 * sy).toFloat(), 0.01f)
        // Missing/zero chExt falls back to parent scale without division by zero
        val (fx, fy) = SlideRenderer.groupChildScale(groupPixelW, groupPixelH, 0.0, 0.0, emuToPx, emuToPx)
        assertEquals(emuToPx, fx, 1e-9f)
        assertEquals(emuToPx, fy, 1e-9f)
    }

    @Test
    fun createBlankPptxEditUndoRedoSlideOpsAndSaveRoundTrip() {
        val src = File.createTempFile("dox_blank_", ".pptx")
        val saved = File.createTempFile("dox_saved_", ".pptx")
        try {
            PptxXml.createBlankPptx(src)
            val pres = PptxDocumentEngine.openSync(src)
            assertEquals(1, pres.slides.size)

            val session = PptxEditorSession(pres)
            assertFalse(session.isDirty)

            // Insert text box + edit + undo/redo
            val boxId = session.insertTextBox(0, "Hello Dox")
            assertTrue(session.isDirty)
            assertTrue(session.canUndo)
            val sEdited = PptxDocumentEngine.loadSlideSync(pres, 0, session)
            assertTrue(sEdited.searchableText.contains("Hello Dox"))

            session.updateShapeText(0, boxId, "Updated Title", bold = true, fontSizePt = 32f, align = PptxTextAlign.RIGHT, bullets = true)
            val sUpdated = PptxDocumentEngine.loadSlideSync(pres, 0, session)
            val updatedShape = sUpdated.shapes.first { it.id == boxId } as PptxShape.AutoShape
            assertEquals("Updated Title", updatedShape.textBody?.plainText)
            assertTrue(updatedShape.textBody!!.paragraphs[0].runs[0].bold)
            assertEquals(32f, updatedShape.textBody!!.paragraphs[0].runs[0].fontSizePt, 0.01f)
            assertEquals(PptxTextAlign.RIGHT, updatedShape.textBody!!.paragraphs[0].align)
            assertTrue(updatedShape.textBody!!.paragraphs[0].bullet is PptxBullet.Char)

            assertTrue(session.undo())
            assertTrue(PptxDocumentEngine.loadSlideSync(pres, 0, session).searchableText.contains("Hello Dox"))
            assertTrue(session.redo())
            assertTrue(PptxDocumentEngine.loadSlideSync(pres, 0, session).searchableText.contains("Updated Title"))

            // Slide management: add blank, duplicate, reorder, hide, delete
            val addedIdx = session.addBlankSlide(0)
            assertEquals(1, addedIdx)
            assertEquals(2, pres.slides.size)
            session.setSlideBackground(1, 0xFFDBEAFE.toInt())
            val dupIdx = session.duplicateSlide(0)
            assertEquals(1, dupIdx)
            assertEquals(3, pres.slides.size)
            session.setSlideHidden(2, true)
            assertTrue(pres.slides[2].isHidden)
            assertTrue(session.moveSlide(0, 2))
            assertTrue(session.deleteSlide(1))
            assertEquals(2, pres.slides.size)

            // Save-back round-trip opens cleanly
            PptxXml.saveToFileSync(src, saved, session)
            val reopened = PptxDocumentEngine.openSync(saved)
            assertEquals(2, reopened.slides.size)
            val texts = reopened.slides.indices.joinToString("\n") {
                PptxDocumentEngine.loadSlideSync(reopened, it).searchableText
            }
            assertTrue(texts.contains("Updated Title"))
        } finally {
            src.delete()
            saved.delete()
        }
    }

    @Test
    fun deleteShapeCleansTimingAndBldLstAndParsesClickSteps() {
        val xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
       xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld><p:spTree>
    <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
    <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
    <p:sp><p:nvSpPr><p:cNvPr id="10" name="A"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="100" cy="100"/></a:xfrm></p:spPr></p:sp>
    <p:sp><p:nvSpPr><p:cNvPr id="20" name="B"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="100" cy="100"/></a:xfrm></p:spPr></p:sp>
  </p:spTree></p:cSld>
  <p:timing>
    <p:tnLst><p:par><p:cTn id="1" dur="indefinite" nodeType="tmRoot"><p:childTnLst>
      <p:seq concurrent="1"><p:cTn id="2" nodeType="mainSeq"><p:childTnLst>
        <p:par><p:cTn id="3" nodeType="clickEffect" presetID="10" presetClass="entr" dur="500">
          <p:childTnLst><p:animEffect filter="fade"><p:cBhvr><p:tgtEl><p:spTgt spid="10"/></p:tgtEl></p:cBhvr></p:animEffect></p:childTnLst>
        </p:cTn></p:par>
        <p:par><p:cTn id="4" nodeType="clickEffect" presetID="2" presetClass="entr" dur="400">
          <p:childTnLst><p:animEffect filter="wipe(right)"><p:cBhvr><p:tgtEl><p:spTgt spid="20"/></p:tgtEl></p:cBhvr></p:animEffect></p:childTnLst>
        </p:cTn></p:par>
      </p:childTnLst></p:cTn></p:seq>
    </p:childTnLst></p:cTn></p:par></p:tnLst>
    <p:bldLst>
      <p:bldP spid="10" grpId="0"/>
      <p:bldP spid="20" grpId="0"/>
    </p:bldLst>
  </p:timing>
</p:sld>"""
        val doc = PptxXml.parseDom(xml.toByteArray(Charsets.UTF_8))
        val stepsBefore = PptxDocumentEngine.parseTiming(doc.documentElement)
        assertEquals(2, stepsBefore.size)
        assertEquals(PptxAnimationEffectType.FADE, stepsBefore[0].effects[0].type)
        assertEquals("10", stepsBefore[0].effects[0].shapeId)
        assertEquals(PptxAnimationEffectType.FLY_IN, stepsBefore[1].effects[0].type)
        assertEquals("20", stepsBefore[1].effects[0].shapeId)

        // Delete shape 10: its timing & bldLst entries must be stripped, shape 20 kept
        assertTrue(PptxXml.deleteShapeAndCleanTiming(doc, "10"))
        val serialized = String(PptxXml.serializeDom(doc), Charsets.UTF_8)
        assertFalse(serialized.contains("""spid="10""""))
        assertTrue(serialized.contains("""spid="20""""))

        val stepsAfter = PptxDocumentEngine.parseTiming(doc.documentElement)
        assertEquals(1, stepsAfter.size)
        assertEquals("20", stepsAfter[0].effects[0].shapeId)
    }

    @Test
    fun compactRangeLabelFormatsSingleAndRangeHorizontally() {
        assertEquals("2", formatCompactRangeLabel(1..1, 10))
        assertEquals("2–3", formatCompactRangeLabel(1..2, 10))
        assertEquals("5", formatCompactRangeLabel(null, 9, 0.5f))
    }

    @Test
    fun parsesChartsAltTextAndSnapGuides() {
        val chartXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart"
              xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
  <c:chart>
    <c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:t>Sales</a:t></a:r></a:p></c:rich></c:tx></c:title>
    <c:plotArea>
      <c:barChart>
        <c:barDir val="col"/>
        <c:ser>
          <c:idx val="0"/><c:order val="0"/>
          <c:tx><c:strRef><c:strCache><c:pt idx="0"><c:v>Q1</c:v></c:pt></c:strCache></c:strRef></c:tx>
          <c:cat><c:strRef><c:strCache>
            <c:pt idx="0"><c:v>A</c:v></c:pt>
            <c:pt idx="1"><c:v>B</c:v></c:pt>
          </c:strCache></c:strRef></c:cat>
          <c:val><c:numRef><c:numCache>
            <c:pt idx="0"><c:v>10</c:v></c:pt>
            <c:pt idx="1"><c:v>25</c:v></c:pt>
          </c:numCache></c:numRef></c:val>
        </c:ser>
      </c:barChart>
    </c:plotArea>
  </c:chart>
</c:chartSpace>"""
        val chartDoc = PptxXml.parseDom(chartXml.toByteArray(Charsets.UTF_8))
        val chart = PptxDocumentEngine.parseChartDom(chartDoc.documentElement, OoxmlTheme(), OoxmlTheme.DEFAULT_CLR_MAP)
        assertNotNull(chart)
        assertEquals(PptxChartType.COLUMN, chart!!.type)
        assertEquals("Sales", chart.title)
        assertEquals(listOf("A", "B"), chart.categories)
        assertEquals(listOf(10.0, 25.0), chart.series[0].values)

        // Snap guide centers shape within tolerance
        val snapped = computeSnapGuides(x = 395f, y = 100f, w = 200f, h = 100f, slideW = 1000f, slideH = 600f)
        assertEquals(400f, snapped.x, 0.01f)
        assertEquals(500f, snapped.guideX!!, 0.01f)
        assertEquals(100f, snapped.y, 0.01f)

        // Alt-text read & write round-trip
        val src = File.createTempFile("dox_alt_", ".pptx")
        try {
            PptxXml.createBlankPptx(src)
            val pres = PptxDocumentEngine.openSync(src)
            val session = PptxEditorSession(pres)
            val id = session.insertShape(0, "ellipse")
            assertTrue(session.updateShapeAltText(0, id, "Blue company badge"))
            val reloaded = PptxDocumentEngine.loadSlideSync(pres, 0, session)
            val sh = reloaded.shapes.first { it.id == id }
            assertEquals("Blue company badge", sh.altText)
        } finally {
            src.delete()
        }
    }

    @Test
    fun normalizesSymbolAndWingdingsPrivateUseGlyphs() {
        assertEquals("AR ← M[AR]", PptxDocumentEngine.normalizeSymbolPua("AR \uF0AC M[AR]"))
        assertEquals("PC ← PC+1 → AC ∧ DR", PptxDocumentEngine.normalizeSymbolPua("PC \uF0DF PC+1 \uF0E0 AC \uF0D9 DR"))
        assertEquals("• ✓", PptxDocumentEngine.normalizeSymbolPua("\uF0B7\uF020\uF0FC"))
        assertEquals("Plain ASCII", PptxDocumentEngine.normalizeSymbolPua("Plain ASCII"))
    }
}
