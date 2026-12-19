package com.bhuvan.dox

import com.bhuvan.dox.ui.reader.DocCharFormatting
import com.bhuvan.dox.ui.reader.DocImageAsset
import com.bhuvan.dox.ui.reader.DocListType
import com.bhuvan.dox.ui.reader.DocParagraph
import com.bhuvan.dox.ui.reader.DocParagraphStyle
import com.bhuvan.dox.ui.reader.DocTableCell
import com.bhuvan.dox.ui.reader.DocTextAlign
import com.bhuvan.dox.ui.reader.DocTextSpan
import com.bhuvan.dox.ui.reader.DocxBlock
import com.bhuvan.dox.ui.reader.DocxDocument
import com.bhuvan.dox.ui.reader.DocxDocumentEngine
import com.bhuvan.dox.ui.reader.DocxSpanOps
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxEngineAndSpanTests {

    @Test
    fun emptyBytesOpensCleanlyAndSerializesValidArchive() {
        val engine = DocxDocumentEngine()
        val emptyDoc = engine.parseBytes(ByteArray(0)).getOrThrow()
        assertEquals(1, emptyDoc.blocks.size)
        val firstSection = emptyDoc.blocks.first() as DocxBlock.TextSection
        assertEquals(1, firstSection.paragraphs.size)
        assertEquals("", firstSection.paragraphs.first().text)

        val serialized = engine.serializeToBytes(emptyDoc)
        assertTrue(serialized.size > 100)
        // ZIP header "PK"
        assertEquals(0x50.toByte(), serialized[0])
        assertEquals(0x4B.toByte(), serialized[1])
    }

    @Test
    fun nonZipBytesFailsWithHelpfulMessage() {
        val engine = DocxDocumentEngine()
        val result = engine.parseBytes(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains(".docx"))
    }

    @Test
    fun roundTripRichTextListsChecklistsTablesImagesAndLinks() {
        val writer = DocxDocumentEngine()
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)

        val original = DocxDocument(
            blocks = listOf(
                DocxBlock.TextSection(
                    id = writer.nextId(),
                    paragraphs = listOf(
                        DocParagraph(
                            id = writer.nextId(),
                            text = "Quarterly Plan",
                            style = DocParagraphStyle.TITLE,
                            align = DocTextAlign.CENTER,
                        ),
                        DocParagraph(
                            id = writer.nextId(),
                            text = "Bold Italic Link Text",
                            spans = listOf(
                                DocTextSpan(0, 4, DocCharFormatting(bold = true, colorArgb = 0xFFC5221F.toInt())),
                                DocTextSpan(5, 11, DocCharFormatting(italic = true, highlightArgb = 0xFFFFF176.toInt())),
                                DocTextSpan(12, 16, DocCharFormatting(underline = true, linkUrl = "https://example.com")),
                                DocTextSpan(17, 21, DocCharFormatting(superscript = true, fontSizeSp = 18f)),
                            ),
                            style = DocParagraphStyle.NORMAL,
                            align = DocTextAlign.JUSTIFY,
                            lineSpacing = 1.5f,
                        ),
                        DocParagraph(
                            id = writer.nextId(),
                            text = "Bullet item",
                            listType = DocListType.BULLET,
                            indentLevel = 1,
                        ),
                        DocParagraph(
                            id = writer.nextId(),
                            text = "Step one",
                            listType = DocListType.NUMBER,
                            indentLevel = 0,
                        ),
                        DocParagraph(
                            id = writer.nextId(),
                            text = "Done task",
                            listType = DocListType.CHECKLIST,
                            checked = true,
                        ),
                    ),
                ),
                DocxBlock.HorizontalRule(id = writer.nextId()),
                DocxBlock.TableBlock(
                    id = writer.nextId(),
                    rows = listOf(
                        listOf(
                            DocTableCell(id = writer.nextId(), text = "Owner", bold = true, isHeader = true),
                            DocTableCell(id = writer.nextId(), text = "Status", bold = true, isHeader = true),
                        ),
                        listOf(
                            DocTableCell(id = writer.nextId(), text = "Bhuvan"),
                            DocTableCell(id = writer.nextId(), text = "Shipped"),
                        ),
                    ),
                ),
                DocxBlock.ImageBlock(
                    id = writer.nextId(),
                    asset = DocImageAsset(
                        mediaPath = "word/media/pic1.png",
                        mimeType = "image/png",
                        bytes = fakePng,
                        widthEmu = 2_000_000L,
                        heightEmu = 1_000_000L,
                    ),
                ),
                DocxBlock.PageBreak(id = writer.nextId()),
                DocxBlock.TextSection(
                    id = writer.nextId(),
                    paragraphs = listOf(
                        DocParagraph(
                            id = writer.nextId(),
                            text = "Appendix",
                            style = DocParagraphStyle.HEADING_1,
                        ),
                    ),
                ),
            ),
        )

        val bytes = writer.serializeToBytes(original)
        val reader = DocxDocumentEngine()
        val parsed = reader.parseBytes(bytes).getOrThrow()

        assertTrue(parsed.blocks.any { it is DocxBlock.HorizontalRule })
        assertTrue(parsed.blocks.any { it is DocxBlock.PageBreak })

        val sec1 = parsed.blocks.first() as DocxBlock.TextSection
        assertEquals(5, sec1.paragraphs.size)
        assertEquals(DocParagraphStyle.TITLE, sec1.paragraphs[0].style)
        assertEquals(DocTextAlign.CENTER, sec1.paragraphs[0].align)

        val p2 = sec1.paragraphs[1]
        assertEquals("Bold Italic Link Text", p2.text)
        assertEquals(DocTextAlign.JUSTIFY, p2.align)
        assertEquals(1.5f, p2.lineSpacing, 0.05f)
        assertTrue(p2.spans.any { it.format.bold && it.format.colorArgb == 0xFFC5221F.toInt() })
        assertTrue(p2.spans.any { it.format.italic && it.format.highlightArgb == 0xFFFFF176.toInt() })
        assertTrue(p2.spans.any { it.format.linkUrl == "https://example.com" })
        assertTrue(p2.spans.any { it.format.superscript && it.format.fontSizeSp == 18f })

        assertEquals(DocListType.BULLET, sec1.paragraphs[2].listType)
        assertEquals(1, sec1.paragraphs[2].indentLevel)
        assertEquals(DocListType.NUMBER, sec1.paragraphs[3].listType)
        assertEquals(DocListType.CHECKLIST, sec1.paragraphs[4].listType)
        assertTrue(sec1.paragraphs[4].checked)

        val table = parsed.blocks.filterIsInstance<DocxBlock.TableBlock>().single()
        assertEquals(2, table.rows.size)
        assertEquals("Owner", table.rows[0][0].text)
        assertEquals("Shipped", table.rows[1][1].text)

        val img = parsed.blocks.filterIsInstance<DocxBlock.ImageBlock>().single()
        assertArrayEquals(fakePng, img.asset.bytes)
        assertEquals(2_000_000L, img.asset.widthEmu)

        val appendixSec = parsed.blocks.filterIsInstance<DocxBlock.TextSection>().last()
        assertEquals(DocParagraphStyle.HEADING_1, appendixSec.paragraphs.first().style)
    }

    @Test
    fun spanOpsSplitAndMergeParagraphsCleanly() {
        var nextId = 10L
        val sec = DocxBlock.TextSection(
            id = 1L,
            paragraphs = listOf(
                DocParagraph(
                    id = 2L,
                    text = "TitleLine",
                    style = DocParagraphStyle.HEADING_1,
                    spans = listOf(DocTextSpan(0, 5, DocCharFormatting(bold = true))),
                ),
            ),
        )

        // Pressing Enter at end of Heading resets new paragraph to Normal while keeping Heading spans intact
        val afterEnter = DocxSpanOps.applyTextChange(
            oldSection = sec,
            newText = "TitleLine\n",
            typingFormat = null,
            nextId = { nextId++ },
        )
        assertEquals(2, afterEnter.paragraphs.size)
        assertEquals(DocParagraphStyle.HEADING_1, afterEnter.paragraphs[0].style)
        assertEquals(DocParagraphStyle.NORMAL, afterEnter.paragraphs[1].style)

        // Typing with active Italic formatting creates an italic span on the second line
        val afterTyping = DocxSpanOps.applyTextChange(
            oldSection = afterEnter,
            newText = "TitleLine\nbody",
            typingFormat = DocCharFormatting(italic = true),
            nextId = { nextId++ },
        )
        assertEquals("body", afterTyping.paragraphs[1].text)
        assertTrue(afterTyping.paragraphs[1].spans.single().format.italic)

        // Backspacing newline merges paragraph 1 into paragraph 0 preserving both bold and italic spans!
        val afterMerge = DocxSpanOps.applyTextChange(
            oldSection = afterTyping,
            newText = "TitleLinebody",
            typingFormat = null,
            nextId = { nextId++ },
        )
        assertEquals(1, afterMerge.paragraphs.size)
        val merged = afterMerge.paragraphs[0]
        assertEquals("TitleLinebody", merged.text)
        assertEquals(2, merged.spans.size)
        assertTrue(merged.spans[0].format.bold)
        assertEquals(0 until 5, merged.spans[0].start until merged.spans[0].endExclusive)
        assertTrue(merged.spans[1].format.italic)
        assertEquals(9 until 13, merged.spans[1].start until merged.spans[1].endExclusive)
    }

    @Test
    fun spanOpsEmptyListItemEnterExitsList() {
        var nextId = 1L
        val sec = DocxBlock.TextSection(
            id = nextId++,
            paragraphs = listOf(
                DocParagraph(id = nextId++, text = "", listType = DocListType.BULLET, indentLevel = 1),
            ),
        )
        val afterEnter = DocxSpanOps.applyTextChange(
            oldSection = sec,
            newText = "\n",
            typingFormat = null,
            nextId = { nextId++ },
        )
        assertEquals(2, afterEnter.paragraphs.size)
        assertFalse(afterEnter.paragraphs[1].listType == DocListType.BULLET)
        assertEquals(0, afterEnter.paragraphs[1].indentLevel)
    }
}
