package com.bhuvan.dox.ui.reader

/**
 * Pure rich-text surgery and paragraph layout operations for [DocxBlock.TextSection],
 * enabling Google Docs-style continuous editing across paragraphs while preserving exact
 * local spans, headings, lists, and links for `.docx` serialization.
 */
object DocxSpanOps {

    /** Returns each paragraph's global `[start, endExclusive)` range in [DocxBlock.TextSection.combinedText]. */
    fun computeParagraphRanges(paragraphs: List<DocParagraph>): List<IntRange> {
        val result = ArrayList<IntRange>(paragraphs.size)
        var cursor = 0
        for (p in paragraphs) {
            val end = cursor + p.text.length
            result += cursor..end
            cursor = end + 1 // +1 for '\n'
        }
        return result
    }

    /** Returns indices of paragraphs intersecting or touched by `[selStart, selEnd]`. */
    fun paragraphsInRange(
        paragraphs: List<DocParagraph>,
        selStart: Int,
        selEnd: Int,
    ): List<Int> {
        val lo = minOf(selStart, selEnd)
        val hi = maxOf(selStart, selEnd)
        val ranges = computeParagraphRanges(paragraphs)
        if (ranges.isEmpty()) return emptyList()
        if (lo == hi) {
            val idx = ranges.indexOfFirst { lo in it.first..it.last }
                .takeIf { it >= 0 } ?: (ranges.size - 1)
            return listOf(idx)
        }
        val hit = mutableListOf<Int>()
        for (i in ranges.indices) {
            val r = ranges[i]
            val overlaps = lo < r.last && hi > r.first
            val collapsedOnEmptyPara = r.first == r.last && lo <= r.first && hi >= r.first
            if (overlaps || collapsedOnEmptyPara) {
                hit += i
            }
        }
        if (hit.isEmpty()) {
            val fallback = ranges.indexOfFirst { lo in it.first..it.last }
                .takeIf { it >= 0 } ?: (ranges.size - 1)
            hit += fallback
        }
        return hit
    }

    /** Resolves the effective character formatting at cursor/selection start inside [section]. */
    fun formattingAtCursor(section: DocxBlock.TextSection, offset: Int): DocCharFormatting {
        val ranges = computeParagraphRanges(section.paragraphs)
        val pIdx = ranges.indexOfFirst { offset in it.first..it.last }
            .takeIf { it >= 0 } ?: return DocCharFormatting()
        val p = section.paragraphs[pIdx]
        val local = (offset - ranges[pIdx].first).coerceIn(0, p.text.length)
        val probe = if (local > 0) local - 1 else 0
        return p.spans.lastOrNull { probe in it.start until it.endExclusive }?.format
            ?: DocCharFormatting()
    }

    /** Coalesces adjacent spans with identical formatting and strips empty/default spans. */
    fun coalesceSpans(spans: List<DocTextSpan>, textLength: Int): List<DocTextSpan> {
        if (spans.isEmpty() || textLength <= 0) return emptyList()
        val sorted = spans
            .mapNotNull { s ->
                val st = s.start.coerceIn(0, textLength)
                val en = s.endExclusive.coerceIn(0, textLength)
                if (en <= st || s.format.isDefault()) null
                else s.copy(start = st, endExclusive = en)
            }
            .sortedBy { it.start }

        if (sorted.isEmpty()) return emptyList()

        // Split into atomic boundaries to ensure non-overlapping clean intervals
        val pts = sortedSetOf<Int>()
        for (s in sorted) {
            pts += s.start
            pts += s.endExclusive
        }
        val boundaries = pts.toList()
        val merged = mutableListOf<DocTextSpan>()
        for (i in 0 until boundaries.size - 1) {
            val a = boundaries[i]
            val b = boundaries[i + 1]
            if (b <= a) continue
            val active = sorted.lastOrNull { it.start <= a && it.endExclusive >= b } ?: continue
            val prev = merged.lastOrNull()
            if (prev != null && prev.endExclusive == a && prev.format == active.format) {
                merged[merged.lastIndex] = prev.copy(endExclusive = b)
            } else {
                merged += DocTextSpan(a, b, active.format)
            }
        }
        return merged
    }

    /**
     * Applies a text edit from [oldSection] to [newText], adjusting all character spans
     * and preserving/splitting/merging paragraph metadata (headings, alignment, lists).
     */
    fun applyTextChange(
        oldSection: DocxBlock.TextSection,
        newText: String,
        typingFormat: DocCharFormatting?,
        nextId: () -> Long,
    ): DocxBlock.TextSection {
        val oldText = oldSection.combinedText
        if (oldText == newText) return oldSection

        val minLen = minOf(oldText.length, newText.length)
        var prefix = 0
        while (prefix < minLen && oldText[prefix] == newText[prefix]) {
            prefix++
        }
        var suffix = 0
        while (
            suffix < (minLen - prefix) &&
            oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
        ) {
            suffix++
        }

        val editStart = prefix
        val oldEditEnd = oldText.length - suffix
        val newEditEnd = newText.length - suffix
        val inserted = newText.substring(editStart, newEditEnd)
        val delta = newEditEnd - oldEditEnd

        val oldRanges = computeParagraphRanges(oldSection.paragraphs)

        // Collect all spans in global coordinates and adjust for [editStart, oldEditEnd) -> inserted
        val globalSpans = mutableListOf<DocTextSpan>()
        for (i in oldSection.paragraphs.indices) {
            val base = oldRanges[i].first
            for (s in oldSection.paragraphs[i].spans) {
                val gs = base + s.start
                val ge = base + s.endExclusive
                if (ge <= editStart) {
                    globalSpans += DocTextSpan(gs, ge, s.format)
                } else if (gs >= oldEditEnd) {
                    globalSpans += DocTextSpan(gs + delta, ge + delta, s.format)
                } else {
                    if (gs < editStart) {
                        globalSpans += DocTextSpan(gs, editStart, s.format)
                    }
                    if (ge > oldEditEnd) {
                        globalSpans += DocTextSpan(newEditEnd, ge + delta, s.format)
                    }
                }
            }
        }

        if (inserted.isNotEmpty() && typingFormat != null && !typingFormat.isDefault()) {
            // Apply typingFormat across non-newline runs inside inserted text
            var runStart = 0
            while (runStart < inserted.length) {
                if (inserted[runStart] == '\n') {
                    runStart++
                    continue
                }
                var runEnd = runStart
                while (runEnd < inserted.length && inserted[runEnd] != '\n') runEnd++
                globalSpans += DocTextSpan(editStart + runStart, editStart + runEnd, typingFormat)
                runStart = runEnd
            }
        }

        // Map surviving paragraph starts by tracing untouched newline offsets
        val survivingByNewStart = HashMap<Int, DocParagraph>()
        for (i in oldSection.paragraphs.indices) {
            val p = oldSection.paragraphs[i]
            val oldStart = oldRanges[i].first
            if (oldStart == 0) {
                survivingByNewStart[0] = p
            } else {
                val nlPos = oldStart - 1
                if (nlPos < editStart) {
                    survivingByNewStart[oldStart] = p
                } else if (nlPos >= oldEditEnd) {
                    survivingByNewStart[oldStart + delta] = p
                }
            }
        }

        // Split newText into lines and assign metadata + local spans
        val newParagraphs = mutableListOf<DocParagraph>()
        var lineStart = 0
        val singleNewlineEnter = inserted == "\n"

        fun finalizeLine(start: Int, end: Int) {
            val lineText = newText.substring(start, end)
            val localSpans = mutableListOf<DocTextSpan>()
            for (gs in globalSpans) {
                val overlapStart = maxOf(gs.start, start)
                val overlapEnd = minOf(gs.endExclusive, end)
                if (overlapEnd > overlapStart) {
                    localSpans += DocTextSpan(overlapStart - start, overlapEnd - start, gs.format)
                }
            }

            val surviving = survivingByNewStart[start]
            val p = if (surviving != null) {
                surviving.copy(
                    text = lineText,
                    spans = coalesceSpans(localSpans, lineText.length),
                )
            } else {
                val prev = newParagraphs.lastOrNull()
                if (prev != null) {
                    val prevWasEmptyList =
                        singleNewlineEnter && prev.listType != DocListType.NONE && prev.text.isEmpty()
                    val inheritedStyle = if (prev.style.isHeading) {
                        DocParagraphStyle.NORMAL
                    } else {
                        prev.style
                    }
                    DocParagraph(
                        id = nextId(),
                        text = lineText,
                        spans = coalesceSpans(localSpans, lineText.length),
                        style = inheritedStyle,
                        align = prev.align,
                        listType = if (prevWasEmptyList) DocListType.NONE else prev.listType,
                        checked = false,
                        indentLevel = if (prevWasEmptyList) 0 else prev.indentLevel,
                        lineSpacing = prev.lineSpacing,
                    )
                } else {
                    DocParagraph(
                        id = nextId(),
                        text = lineText,
                        spans = coalesceSpans(localSpans, lineText.length),
                    )
                }
            }
            newParagraphs += p
        }

        var idx = 0
        while (idx <= newText.length) {
            if (idx == newText.length || newText[idx] == '\n') {
                finalizeLine(lineStart, idx)
                lineStart = idx + 1
            }
            idx++
        }

        return oldSection.copy(paragraphs = newParagraphs)
    }

    /**
     * Transforms character formatting across `[selStart, selEnd)` within [section].
     */
    fun applySpanFormatting(
        section: DocxBlock.TextSection,
        selStart: Int,
        selEnd: Int,
        transform: (DocCharFormatting) -> DocCharFormatting,
    ): DocxBlock.TextSection {
        val lo = minOf(selStart, selEnd)
        val hi = maxOf(selStart, selEnd)
        if (hi <= lo) return section

        val ranges = computeParagraphRanges(section.paragraphs)
        val updated = section.paragraphs.mapIndexed { idx, p ->
            val r = ranges[idx]
            val localLo = (lo - r.first).coerceIn(0, p.text.length)
            val localHi = (hi - r.first).coerceIn(0, p.text.length)
            if (localHi <= localLo) return@mapIndexed p

            // Slice existing spans cleanly at [localLo, localHi) boundaries
            val pts = sortedSetOf(0, localLo, localHi, p.text.length)
            for (s in p.spans) {
                pts += s.start.coerceIn(0, p.text.length)
                pts += s.endExclusive.coerceIn(0, p.text.length)
            }
            val bounds = pts.toList()
            val rebuilt = mutableListOf<DocTextSpan>()
            for (k in 0 until bounds.size - 1) {
                val a = bounds[k]
                val b = bounds[k + 1]
                if (b <= a) continue
                val existing = p.spans.lastOrNull { it.start <= a && it.endExclusive >= b }?.format
                    ?: DocCharFormatting()
                val nextFmt = if (a >= localLo && b <= localHi) transform(existing) else existing
                if (!nextFmt.isDefault()) {
                    rebuilt += DocTextSpan(a, b, nextFmt)
                }
            }
            p.copy(spans = coalesceSpans(rebuilt, p.text.length))
        }
        return section.copy(paragraphs = updated)
    }

    /**
     * Applies a paragraph-level transformation to every paragraph intersecting `[selStart, selEnd]`.
     */
    fun updateParagraphsInRange(
        section: DocxBlock.TextSection,
        selStart: Int,
        selEnd: Int,
        transform: (DocParagraph) -> DocParagraph,
    ): DocxBlock.TextSection {
        val hitSet = paragraphsInRange(section.paragraphs, selStart, selEnd).toHashSet()
        if (hitSet.isEmpty()) return section
        val updated = section.paragraphs.mapIndexed { idx, p ->
            if (idx in hitSet) transform(p) else p
        }
        return section.copy(paragraphs = updated)
    }

    /**
     * Splits [section] at paragraph [paragraphIndex] so a Table, Image, Rule, or PageBreak can be
     * cleanly inserted between two rich text sections.
     */
    fun splitSectionForInsertion(
        section: DocxBlock.TextSection,
        cursorOffset: Int,
        insertedBlock: DocxBlock,
        nextId: () -> Long,
    ): List<DocxBlock> {
        val ranges = computeParagraphRanges(section.paragraphs)
        val pIdx = ranges.indexOfFirst { cursorOffset in it.first..it.last }
            .takeIf { it >= 0 } ?: section.paragraphs.lastIndex
        val beforeParas = section.paragraphs.subList(0, pIdx + 1)
        val afterParas = if (pIdx + 1 < section.paragraphs.size) {
            section.paragraphs.subList(pIdx + 1, section.paragraphs.size)
        } else {
            listOf(DocParagraph(id = nextId()))
        }
        return buildList {
            if (beforeParas.isNotEmpty()) {
                add(DocxBlock.TextSection(id = section.id, paragraphs = beforeParas.toList()))
            }
            add(insertedBlock)
            add(DocxBlock.TextSection(id = nextId(), paragraphs = afterParas.toList()))
        }
    }

    /** Returns sequential 1-based numbering index for each paragraph inside numbered lists. */
    fun computeListNumbers(paragraphs: List<DocParagraph>): List<Int> {
        val counters = IntArray(7)
        val out = ArrayList<Int>(paragraphs.size)
        for (p in paragraphs) {
            val lvl = p.indentLevel.coerceIn(0, 6)
            if (p.listType == DocListType.NUMBER) {
                for (d in (lvl + 1)..6) counters[d] = 0
                counters[lvl]++
                out += counters[lvl]
            } else {
                for (d in lvl..6) counters[d] = 0
                out += 0
            }
        }
        return out
    }

    /** Computes document outline entries from Headings, Titles, and Subtitles. */
    fun extractOutline(document: DocxDocument): List<DocOutlineEntry> = buildList {
        for (block in document.blocks) {
            if (block is DocxBlock.TextSection) {
                for (p in block.paragraphs) {
                    if (p.style.isHeading && p.text.isNotBlank()) {
                        add(
                            DocOutlineEntry(
                                blockId = block.id,
                                paragraphId = p.id,
                                title = p.text.trim(),
                                style = p.style,
                            ),
                        )
                    }
                }
            }
        }
    }

    /** Computes live Google Docs Word Count dialog metrics. */
    fun computeStats(document: DocxDocument): DocStats {
        var words = 0
        var chars = 0
        var charsNoSpaces = 0
        var paragraphs = 0
        val wordRegex = Regex("\\S+")

        for (block in document.blocks) {
            when (block) {
                is DocxBlock.TextSection -> {
                    paragraphs += block.paragraphs.size
                    for (p in block.paragraphs) {
                        chars += p.text.length
                        charsNoSpaces += p.text.count { !it.isWhitespace() }
                        words += wordRegex.findAll(p.text).count()
                    }
                }
                is DocxBlock.TableBlock -> {
                    for (row in block.rows) {
                        for (cell in row) {
                            chars += cell.text.length
                            charsNoSpaces += cell.text.count { !it.isWhitespace() }
                            words += wordRegex.findAll(cell.text).count()
                        }
                    }
                }
                else -> Unit
            }
        }
        return DocStats(
            words = words,
            characters = chars,
            charactersNoSpaces = charsNoSpaces,
            paragraphs = paragraphs,
            sections = document.blocks.count { it is DocxBlock.PageBreak } + 1,
        )
    }

    /** Searches text sections and tables for [query]. */
    fun searchDocument(
        document: DocxDocument,
        query: String,
        caseSensitive: Boolean,
    ): List<DocSearchMatch> {
        if (query.isEmpty()) return emptyList()
        val results = mutableListOf<DocSearchMatch>()
        for (block in document.blocks) {
            when (block) {
                is DocxBlock.TextSection -> {
                    val text = block.combinedText
                    var idx = 0
                    while (idx <= text.length - query.length) {
                        val found = text.indexOf(query, idx, ignoreCase = !caseSensitive)
                        if (found < 0) break
                        results += DocSearchMatch(
                            blockId = block.id,
                            startInSection = found,
                            endInSection = found + query.length,
                        )
                        idx = found + query.length.coerceAtLeast(1)
                    }
                }
                is DocxBlock.TableBlock -> {
                    block.rows.forEachIndexed { r, row ->
                        row.forEachIndexed { c, cell ->
                            var idx = 0
                            while (idx <= cell.text.length - query.length) {
                                val found = cell.text.indexOf(query, idx, ignoreCase = !caseSensitive)
                                if (found < 0) break
                                results += DocSearchMatch(
                                    blockId = block.id,
                                    startInSection = found,
                                    endInSection = found + query.length,
                                    tableRow = r,
                                    tableCol = c,
                                )
                                idx = found + query.length.coerceAtLeast(1)
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        return results
    }
}
