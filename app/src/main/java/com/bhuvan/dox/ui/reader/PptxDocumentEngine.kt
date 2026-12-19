package com.bhuvan.dox.ui.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * DOM-backed OOXML (`.pptx`) reader with full style inheritance:
 * `slide -> layout -> master -> presentation.defaultTextStyle`.
 *
 * Resolves `clrMap`, `a:theme` fonts & color modifiers, backgrounds, `p:grpSp` trees,
 * preset/custom geometry, gradients/patterns/pictures, lines/arrowheads/shadows,
 * tables with merges, SmartArt cached drawings, placeholders, notes, and transitions
 * (both plain `<p:transition>` and `<mc:AlternateContent>` forms).
 */
object PptxDocumentEngine {

    private val OLE_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
    )

    private fun parseDom(stream: InputStream): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        return factory.newDocumentBuilder().parse(stream)
    }

    suspend fun open(file: File): Result<PptxPresentation> = withContext(Dispatchers.IO) {
        runCatching { openSync(file) }
    }

    fun openSync(file: File): PptxPresentation {
        if (!file.exists() || file.length() < 4L) {
            throw PptxOpenException.InvalidArchive("File is empty or unreadable.")
        }

        val header = ByteArray(8)
        file.inputStream().use { it.read(header) }
        if (header.contentEquals(OLE_MAGIC)) {
            val sample = file.inputStream().use { inp ->
                val cap = minOf(file.length(), 131_072L).toInt()
                ByteArray(cap).also { buf -> inp.read(buf) }
            }
            val utf16 = String(sample, Charsets.UTF_16LE)
            if (utf16.contains("EncryptedPackage", ignoreCase = true) ||
                utf16.contains("EncryptionInfo", ignoreCase = true)
            ) {
                throw PptxOpenException.EncryptedFile()
            }
            throw PptxOpenException.LegacyPpt()
        }

        try {
            OoxmlPackage(file).use { pkg ->
                val presPath = "ppt/presentation.xml"
                val presStream = pkg.openStream(presPath)
                    ?: throw PptxOpenException.InvalidArchive("Missing ppt/presentation.xml — not a valid .pptx file.")
                val presDoc = presStream.use(::parseDom)
                val presRoot = presDoc.documentElement

                val sldSz = presRoot.firstChildLocal("sldSz")
                val cx = sldSz?.getAttribute("cx")?.toLongOrNull() ?: PptxUnits.DEFAULT_SLIDE_CX
                val cy = sldSz?.getAttribute("cy")?.toLongOrNull() ?: PptxUnits.DEFAULT_SLIDE_CY

                val presRels = pkg.relationships(presPath)
                val themePath = presRels.values.firstOrNull { it.shortType == "theme" }?.let {
                    OoxmlPackage.resolveRelative(presPath, it.target)
                } ?: "ppt/theme/theme1.xml"
                val theme = pkg.openStream(themePath)?.use { OoxmlTheme.parse(it) } ?: OoxmlTheme()

                val slideMetas = ArrayList<PptxSlideMeta>()
                val sldIdLst = presRoot.firstChildLocal("sldIdLst")
                if (sldIdLst != null) {
                    sldIdLst.childElements("sldId").forEach { sldIdElem ->
                        val id = sldIdElem.getAttribute("id").toIntOrNull() ?: (256 + slideMetas.size)
                        val rId = sldIdElem.attrRelId() ?: return@forEach
                        val xmlPath = pkg.resolveTarget(presPath, rId) ?: return@forEach
                        if (!pkg.hasEntry(xmlPath)) return@forEach

                        val (isHidden, transition, titleHint) = peekSlideMeta(pkg, xmlPath)
                        val notesPath = pkg.relationships(xmlPath).values
                            .firstOrNull { it.shortType == "notesSlide" }
                            ?.let { OoxmlPackage.resolveRelative(xmlPath, it.target) }
                            ?.takeIf { pkg.hasEntry(it) }

                        slideMetas.add(
                            PptxSlideMeta(
                                index = slideMetas.size,
                                slideId = id,
                                xmlPath = xmlPath,
                                isHidden = isHidden,
                                titleHint = titleHint.ifBlank { "Slide ${slideMetas.size + 1}" },
                                notesPath = notesPath,
                                transition = transition,
                            ),
                        )
                    }
                }

                return PptxPresentation(
                    sourcePath = file.absolutePath,
                    slideWidthEmu = cx,
                    slideHeightEmu = cy,
                    theme = theme,
                    slides = slideMetas,
                )
            }
        } catch (e: PptxOpenException) {
            throw e
        } catch (e: Exception) {
            throw PptxOpenException.InvalidArchive("Unable to read PowerPoint archive: ${e.message}", e)
        }
    }

    suspend fun loadSlide(pres: PptxPresentation, slideIndex: Int): Result<PptxSlide> =
        withContext(Dispatchers.IO) {
            runCatching { loadSlideSync(pres, slideIndex) }
        }

    fun loadSlideSync(pres: PptxPresentation, slideIndex: Int, session: PptxEditorSession? = null): PptxSlide {
        if (session == null) {
            pres.getCachedSlide(slideIndex)?.let { return it }
        }
        val meta = pres.slides.getOrNull(slideIndex)
            ?: throw PptxOpenException.InvalidArchive("Slide index $slideIndex out of range.")

        OoxmlPackage(File(pres.sourcePath)).use { pkg ->
            val presDefaultTextStyle = pkg.openStream("ppt/presentation.xml")?.use {
                parseDom(it).documentElement.firstChildLocal("defaultTextStyle")
            }

            val modifiedSlideBytes = session?.getModifiedSlideBytes(meta.xmlPath)
            val slideDoc = if (modifiedSlideBytes != null) {
                PptxXml.parseDom(modifiedSlideBytes)
            } else {
                pkg.openStream(meta.xmlPath)?.use(::parseDom)
                    ?: throw PptxOpenException.InvalidArchive("Missing slide entry: ${meta.xmlPath}")
            }
            val slideRoot = slideDoc.documentElement
            val modifiedRelsBytes = session?.getModifiedRelsBytes(OoxmlPackage.relsPathFor(meta.xmlPath))
            val slideRels = if (modifiedRelsBytes != null) {
                parseRelationshipsBytes(modifiedRelsBytes)
            } else {
                pkg.relationships(meta.xmlPath)
            }

            // Resolve slide -> layout -> master chain
            val layoutPath = slideRels.values.firstOrNull { it.shortType == "slideLayout" }
                ?.let { OoxmlPackage.resolveRelative(meta.xmlPath, it.target) }
            val layoutRoot = layoutPath?.let { lp -> pkg.openStream(lp)?.use { parseDom(it).documentElement } }
            val layoutRels = layoutPath?.let { pkg.relationships(it) } ?: emptyMap()

            val masterPath = if (layoutPath != null) {
                layoutRels.values.firstOrNull { it.shortType == "slideMaster" }
                    ?.let { OoxmlPackage.resolveRelative(layoutPath, it.target) }
            } else {
                null
            }
            val masterRoot = masterPath?.let { mp -> pkg.openStream(mp)?.use { parseDom(it).documentElement } }

            // Theme override if master points to its own theme
            val masterTheme = masterPath?.let { mp ->
                pkg.relationships(mp).values.firstOrNull { it.shortType == "theme" }
                    ?.let { OoxmlPackage.resolveRelative(mp, it.target) }
                    ?.let { tp -> pkg.openStream(tp)?.use { OoxmlTheme.parse(it) } }
            } ?: pres.theme

            // Build effective clrMap: master clrMap overridden by slide clrMapOvr if present
            val clrMap = OoxmlTheme.DEFAULT_CLR_MAP.toMutableMap()
            masterRoot?.firstChildLocal("clrMap")?.let { cm ->
                cm.attributes?.let { attrs ->
                    for (i in 0 until attrs.length) {
                        val a = attrs.item(i)
                        clrMap[a.localName ?: a.nodeName] = a.nodeValue
                    }
                }
            }
            slideRoot.firstChildLocal("clrMapOvr")?.firstChildLocal("overrideClrMapping")?.let { cm ->
                cm.attributes?.let { attrs ->
                    for (i in 0 until attrs.length) {
                        val a = attrs.item(i)
                        clrMap[a.localName ?: a.nodeName] = a.nodeValue
                    }
                }
            }

            // Background inheritance: slide -> layout -> master -> white
            val slideBg = parseBackground(slideRoot.firstChildLocal("cSld"), meta.xmlPath, slideRels, masterTheme, clrMap)
                ?: (if (layoutPath != null) layoutRoot?.firstChildLocal("cSld")?.let { parseBackground(it, layoutPath, layoutRels, masterTheme, clrMap) } else null)
                ?: (if (masterPath != null) masterRoot?.firstChildLocal("cSld")?.let { parseBackground(it, masterPath, pkg.relationships(masterPath), masterTheme, clrMap) } else null)
                ?: PptxFill.Solid(0xFFFFFFFF.toInt())

            val masterTxStyles = masterRoot?.firstChildLocal("txStyles")
            val ctx = ParseCtx(
                pkg = pkg,
                partPath = meta.xmlPath,
                rels = slideRels,
                theme = masterTheme,
                clrMap = clrMap,
                slideNumber = slideIndex + 1,
                masterTxStyles = masterTxStyles,
                presDefaultTextStyle = presDefaultTextStyle,
                layoutSpTree = layoutRoot?.firstChildLocal("cSld")?.firstChildLocal("spTree"),
                masterSpTree = masterRoot?.firstChildLocal("cSld")?.firstChildLocal("spTree"),
            )

            val shapes = ArrayList<PptxShape>()
            // Render non-placeholder background decor shapes from master -> layout first
            val showMasterSp = slideRoot.getAttribute("showMasterSp").let { it != "0" && it != "false" }
            if (showMasterSp && masterRoot != null) {
                val masterCtx = ctx.copy(partPath = masterPath, rels = pkg.relationships(masterPath))
                masterRoot.firstChildLocal("cSld")?.firstChildLocal("spTree")?.let { tree ->
                    parseSpTree(tree, masterCtx, skipPlaceholders = true, out = shapes)
                }
            }
            if (layoutRoot != null) {
                val layoutCtx = ctx.copy(partPath = layoutPath, rels = pkg.relationships(layoutPath))
                layoutRoot.firstChildLocal("cSld")?.firstChildLocal("spTree")?.let { tree ->
                    parseSpTree(tree, layoutCtx, skipPlaceholders = true, out = shapes)
                }
            }

            // Slide shapes on top
            slideRoot.firstChildLocal("cSld")?.firstChildLocal("spTree")?.let { tree ->
                parseSpTree(tree, ctx, skipPlaceholders = false, out = shapes)
            }

            // Speaker notes text
            val notesText = meta.notesPath?.let { np ->
                val nb = session?.getModifiedNotesBytes(np)
                if (nb != null) parseNotesText(nb.inputStream())
                else pkg.openStream(np)?.use { parseNotesText(it) }
            }.orEmpty()

            val transition = parseTransition(slideRoot)
            val animations = parseTiming(slideRoot)
            val slide = PptxSlide(
                meta = meta,
                background = slideBg,
                shapes = shapes,
                notesText = notesText,
                transition = transition,
                animations = animations,
            )
            if (session == null) {
                pres.putCachedSlide(slideIndex, slide)
            }
            return slide
        }
    }

    private data class ParseCtx(
        val pkg: OoxmlPackage,
        val partPath: String,
        val rels: Map<String, OoxmlRelationship>,
        val theme: OoxmlTheme,
        val clrMap: Map<String, String>,
        val slideNumber: Int,
        val masterTxStyles: Element?,
        val presDefaultTextStyle: Element?,
        val layoutSpTree: Element?,
        val masterSpTree: Element?,
        val groupFill: PptxFill? = null,
    )

    private fun peekSlideMeta(pkg: OoxmlPackage, xmlPath: String): Triple<Boolean, PptxTransition, String> =
        runCatching {
            pkg.openStream(xmlPath)?.use { stream ->
                val doc = parseDom(stream)
                val root = doc.documentElement
                val hidden = root.getAttribute("show").let { it == "0" || it == "false" }
                val transition = parseTransition(root)
                val title = extractTitleHint(root)
                Triple(hidden, transition, title)
            } ?: Triple(false, PptxTransition(), "")
        }.getOrDefault(Triple(false, PptxTransition(), ""))

    private fun extractTitleHint(slideRoot: Element): String {
        val spTree = slideRoot.firstChildLocal("cSld")?.firstChildLocal("spTree") ?: return ""
        val shapes = spTree.childElements("sp")
        // Prefer title/ctrTitle placeholder, fallback to first non-empty text shape
        val titleSp = shapes.firstOrNull { sp ->
            val phType = sp.firstChildLocal("nvSpPr")?.firstChildLocal("nvPr")?.firstChildLocal("ph")?.getAttribute("type")
            phType == "title" || phType == "ctrTitle"
        } ?: shapes.firstOrNull { it.firstChildLocal("txBody") != null }
        val text = titleSp?.firstChildLocal("txBody")?.childElements("p")
            ?.joinToString(" ") { p -> p.childElements("r").joinToString("") { it.firstChildLocal("t")?.textContent.orEmpty() } }
            ?.trim()
            .orEmpty()
        return text.take(80)
    }

    private fun parseNotesText(stream: InputStream): String = runCatching {
        val doc = parseDom(stream)
        val spTree = doc.documentElement.firstChildLocal("cSld")?.firstChildLocal("spTree") ?: return ""
        val bodySp = spTree.childElements("sp").firstOrNull { sp ->
            val ph = sp.firstChildLocal("nvSpPr")?.firstChildLocal("nvPr")?.firstChildLocal("ph")
            ph?.getAttribute("type") == "body"
        } ?: return ""
        bodySp.firstChildLocal("txBody")?.childElements("p")
            ?.joinToString("\n") { p ->
                p.childElements("r").joinToString("") { it.firstChildLocal("t")?.textContent.orEmpty() }
            }
            ?.trim()
            .orEmpty()
    }.getOrDefault("")

    internal fun parseTransition(slideRoot: Element): PptxTransition {
        var transElem = slideRoot.firstChildLocal("transition")
        if (transElem == null) {
            val alt = slideRoot.firstChildLocal("AlternateContent")
            if (alt != null) {
                transElem = alt.firstChildLocal("Choice")?.firstChildLocal("transition")
                    ?: alt.firstChildLocal("Fallback")?.firstChildLocal("transition")
            }
        }
        if (transElem == null) return PptxTransition(PptxTransitionType.NONE)

        val advTm = transElem.getAttribute("advTm").toIntOrNull()
        val spd = transElem.getAttribute("spd")
        val duration = when (spd) {
            "fast" -> 280
            "slow" -> 750
            else -> 450
        }
        val effectChild = transElem.firstElementChild()
        val local = effectChild?.localNameOrTag().orEmpty()
        val dir = effectChild?.getAttribute("dir").orEmpty().ifBlank { "l" }
        val type = when (local) {
            "fade" -> PptxTransitionType.FADE
            "push" -> PptxTransitionType.PUSH
            "wipe" -> PptxTransitionType.WIPE
            "split" -> PptxTransitionType.SPLIT
            "cover" -> PptxTransitionType.COVER
            "uncover" -> PptxTransitionType.UNCOVER
            "zoom" -> PptxTransitionType.ZOOM
            "" -> PptxTransitionType.NONE
            else -> PptxTransitionType.FADE // Fallback per plan
        }
        return PptxTransition(type = type, durationMs = duration, direction = dir, advanceAfterMs = advTm)
    }

    private fun parseBackground(
        cSld: Element?,
        partPath: String,
        rels: Map<String, OoxmlRelationship>,
        theme: OoxmlTheme,
        clrMap: Map<String, String>,
    ): PptxFill? {
        val bg = cSld?.firstChildLocal("bg") ?: return null
        val bgPr = bg.firstChildLocal("bgPr")
        if (bgPr != null) {
            return parseFill(bgPr, rels, partPath, theme, clrMap)
        }
        val bgRef = bg.firstChildLocal("bgRef")
        if (bgRef != null) {
            val c = OoxmlTheme.resolveDomColor(bgRef, theme, clrMap)
            if (c != null) return PptxFill.Solid(c)
        }
        return null
    }

    private fun parseRelationshipsBytes(bytes: ByteArray): Map<String, OoxmlRelationship> = runCatching {
        val doc = PptxXml.parseDom(bytes)
        val out = LinkedHashMap<String, OoxmlRelationship>()
        val nl = doc.documentElement.childNodes
        for (i in 0 until nl.length) {
            val el = nl.item(i) as? Element ?: continue
            if (el.localNameOrTag() != "Relationship") continue
            val id = el.getAttribute("Id")
            val type = el.getAttribute("Type")
            val target = el.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                out[id] = OoxmlRelationship(id = id, type = type, target = target)
            }
        }
        out
    }.getOrDefault(emptyMap())

    /**
     * Parses `<p:timing>` into ordered click steps for slideshow playback (P9).
     * Each click step groups parallel entrance/exit effects triggered by the same tap/click.
     * Unrecognized effects safely fall back to `FADE` or `APPEAR` at the same step.
     */
    internal fun parseTiming(slideRoot: Element): List<PptxAnimationStep> {
        val timing = slideRoot.firstChildLocal("timing") ?: return emptyList()
        val tnLst = timing.firstChildLocal("tnLst") ?: return emptyList()
        val steps = ArrayList<PptxAnimationStep>()

        fun collectEffects(node: Element, out: MutableList<PptxAnimationEffect>) {
            val tag = node.localNameOrTag()
            if (tag == "cTn") {
                val presetClass = node.getAttribute("presetClass")
                val presetId = node.getAttribute("presetID").toIntOrNull() ?: 0
                val isExit = presetClass == "exit"
                val dur = node.getAttribute("dur").toIntOrNull()?.coerceIn(100, 3000) ?: 400
                if (presetClass == "entr" || presetClass == "exit") {
                    val animEffect = node.firstChildLocal("childTnLst")?.firstChildLocal("animEffect")
                    val filter = animEffect?.getAttribute("filter").orEmpty()
                    val spTgt = findFirstDescendantLocal(node, "spTgt")
                    val spid = spTgt?.getAttribute("spid").orEmpty()
                    if (spid.isNotBlank()) {
                        val type = when {
                            presetId == 1 -> PptxAnimationEffectType.APPEAR
                            presetId == 10 || filter.contains("fade", true) -> PptxAnimationEffectType.FADE
                            presetId == 2 -> if (isExit) PptxAnimationEffectType.FLY_OUT else PptxAnimationEffectType.FLY_IN
                            presetId == 22 || filter.contains("wipe", true) -> PptxAnimationEffectType.WIPE
                            presetId == 23 || presetId == 53 -> PptxAnimationEffectType.ZOOM
                            presetId == 42 || presetId == 47 -> PptxAnimationEffectType.FLOAT
                            presetId == 16 || filter.contains("split", true) || filter.contains("barn", true) -> PptxAnimationEffectType.SPLIT
                            else -> if (isExit) PptxAnimationEffectType.FADE else PptxAnimationEffectType.APPEAR
                        }
                        val dir = when {
                            filter.contains("left", true) -> "l"
                            filter.contains("right", true) -> "r"
                            filter.contains("up", true) -> "t"
                            else -> "b"
                        }
                        if (out.none { it.shapeId == spid && it.isExit == isExit }) {
                            out.add(PptxAnimationEffect(shapeId = spid, type = type, isExit = isExit, direction = dir, durationMs = dur))
                        }
                        return
                    }
                }
            }
            val nl = node.childNodes
            for (i in 0 until nl.length) {
                val child = nl.item(i) as? Element ?: continue
                collectEffects(child, out)
            }
        }

        // Find every clickEffect cTn node and group its parallel descendant effects
        fun walkForClickGroups(el: Element) {
            if (el.localNameOrTag() == "cTn" && el.getAttribute("nodeType") == "clickEffect") {
                val effects = ArrayList<PptxAnimationEffect>()
                collectEffects(el, effects)
                if (effects.isNotEmpty()) {
                    steps.add(PptxAnimationStep(effects))
                }
                return
            }
            val nl = el.childNodes
            for (i in 0 until nl.length) {
                val child = nl.item(i) as? Element ?: continue
                walkForClickGroups(child)
            }
        }

        walkForClickGroups(tnLst)
        return steps
    }

    private fun findFirstDescendantLocal(el: Element, localName: String): Element? {
        val nl = el.childNodes
        for (i in 0 until nl.length) {
            val child = nl.item(i) as? Element ?: continue
            if (child.localNameOrTag() == localName) return child
            findFirstDescendantLocal(child, localName)?.let { return it }
        }
        return null
    }

    private fun parseSpTree(
        spTree: Element,
        ctx: ParseCtx,
        skipPlaceholders: Boolean,
        out: MutableList<PptxShape>,
    ) {
        val children = spTree.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            when (el.localNameOrTag()) {
                "sp" -> parseAutoShape(el, ctx, skipPlaceholders, isConnector = false)?.let(out::add)
                "cxnSp" -> parseAutoShape(el, ctx, skipPlaceholders, isConnector = true)?.let(out::add)
                "pic" -> parsePicture(el, ctx)?.let(out::add)
                "grpSp" -> parseGroup(el, ctx, skipPlaceholders)?.let(out::add)
                "graphicFrame" -> parseGraphicFrame(el, ctx)?.let(out::add)
            }
        }
    }

    private fun parseGroup(el: Element, ctx: ParseCtx, skipPlaceholders: Boolean): PptxShape.GroupShape? {
        val nv = el.firstChildLocal("nvGrpSpPr")?.firstChildLocal("cNvPr")
        val id = nv?.getAttribute("id").orEmpty()
        val name = nv?.getAttribute("name").orEmpty()
        val altText = nv?.getAttribute("descr").orEmpty()
        val grpSpPr = el.firstChildLocal("grpSpPr")
        val xfrm = parseTransform(grpSpPr?.firstChildLocal("xfrm"))
        val grpFill = parseFill(grpSpPr, ctx.rels, ctx.partPath, ctx.theme, ctx.clrMap, ctx.groupFill) ?: ctx.groupFill
        val children = ArrayList<PptxShape>()
        parseSpTree(el, ctx.copy(groupFill = grpFill), skipPlaceholders, children)
        return PptxShape.GroupShape(id = id, name = name, transform = xfrm, altText = altText, children = children)
    }

    private fun parseAutoShape(
        el: Element,
        ctx: ParseCtx,
        skipPlaceholders: Boolean,
        isConnector: Boolean,
    ): PptxShape.AutoShape? {
        val nvPrContainer = el.firstChildLocal(if (isConnector) "nvCxnSpPr" else "nvSpPr")
        val cNvPr = nvPrContainer?.firstChildLocal("cNvPr")
        val id = cNvPr?.getAttribute("id").orEmpty()
        val name = cNvPr?.getAttribute("name").orEmpty()
        val altText = cNvPr?.getAttribute("descr").orEmpty()
        val ph = nvPrContainer?.firstChildLocal("nvPr")?.firstChildLocal("ph")
        val phType = ph?.getAttribute("type")?.takeIf { it.isNotBlank() }
        val phIdx = ph?.getAttribute("idx")?.takeIf { it.isNotBlank() }

        if (skipPlaceholders && (phType != null || phIdx != null)) return null

        val spPr = el.firstChildLocal("spPr")
        val layoutPh = findPlaceholder(ctx.layoutSpTree, phType, phIdx)
        val masterPh = findPlaceholder(ctx.masterSpTree, phType, phIdx)

        val xfrm = parseTransform(
            spPr?.firstChildLocal("xfrm")
                ?: layoutPh?.firstChildLocal("spPr")?.firstChildLocal("xfrm")
                ?: masterPh?.firstChildLocal("spPr")?.firstChildLocal("xfrm"),
        )
        if (!xfrm.isValid && !isConnector) return null

        val prstGeomEl = spPr?.firstChildLocal("prstGeom")
            ?: layoutPh?.firstChildLocal("spPr")?.firstChildLocal("prstGeom")
        val preset = prstGeomEl?.getAttribute("prst")?.takeIf { it.isNotBlank() } ?: if (isConnector) "line" else "rect"
        val adjusts = HashMap<String, Float>()
        prstGeomEl?.firstChildLocal("avLst")?.childElements("gd")?.forEach { gd ->
            val n = gd.getAttribute("name")
            val fmla = gd.getAttribute("fmla")
            if (fmla.startsWith("val ")) {
                fmla.substring(4).trim().toFloatOrNull()?.let { adjusts[n] = it }
            }
        }

        val customPaths = spPr?.firstChildLocal("custGeom")?.let(::parseCustomGeom).orEmpty()

        val styleEl = el.firstChildLocal("style")
        val fillRefColor = styleEl?.firstChildLocal("fillRef")?.let { OoxmlTheme.resolveDomColor(it, ctx.theme, ctx.clrMap) }
        val lnRefColor = styleEl?.firstChildLocal("lnRef")?.let { OoxmlTheme.resolveDomColor(it, ctx.theme, ctx.clrMap) }

        val fill = parseFill(spPr, ctx.rels, ctx.partPath, ctx.theme, ctx.clrMap, ctx.groupFill)
            ?: fillRefColor?.takeIf { !isConnector && styleEl?.firstChildLocal("fillRef")?.getAttribute("idx")?.toIntOrNull() != 0 }?.let { PptxFill.Solid(it) }
            ?: PptxFill.None

        val line = parseLine(spPr?.firstChildLocal("ln"), ctx.theme, ctx.clrMap)
            ?: lnRefColor?.takeIf { styleEl?.firstChildLocal("lnRef")?.getAttribute("idx")?.toIntOrNull() != 0 }?.let {
                PptxLine(widthEmu = 12_700.0, fill = PptxFill.Solid(it))
            }
            ?: PptxLine()

        val effectLst = spPr?.firstChildLocal("effectLst")
        val shadow = parseShadow(effectLst, ctx.theme, ctx.clrMap)
        val glow = parseGlow(effectLst, ctx.theme, ctx.clrMap)
        val reflection = parseReflection(effectLst)

        val txBodyEl = el.firstChildLocal("txBody")
        val textBody = if (txBodyEl != null) {
            parseTextBody(txBodyEl, ctx, phType, phIdx, layoutPh, masterPh, styleEl)
        } else null

        return PptxShape.AutoShape(
            id = id,
            name = name,
            transform = xfrm,
            phType = phType,
            phIdx = phIdx,
            altText = altText,
            presetGeom = preset,
            adjusts = adjusts,
            customPaths = customPaths,
            fill = fill,
            line = line,
            shadow = shadow,
            glow = glow,
            reflection = reflection,
            textBody = textBody,
            isConnector = isConnector,
        )
    }

    private fun parsePicture(el: Element, ctx: ParseCtx): PptxShape.PictureShape? {
        val cNvPr = el.firstChildLocal("nvPicPr")?.firstChildLocal("cNvPr")
        val id = cNvPr?.getAttribute("id").orEmpty()
        val name = cNvPr?.getAttribute("name").orEmpty()
        val altText = cNvPr?.getAttribute("descr").orEmpty()
        val blipFill = el.firstChildLocal("blipFill") ?: return null
        val blip = blipFill.firstChildLocal("blip") ?: return null
        val rId = blip.attrRel("embed") ?: return null
        val mediaPath = ctx.rels[rId]?.target?.let { OoxmlPackage.resolveRelative(ctx.partPath, it) }
            ?: ctx.pkg.resolveTarget(ctx.partPath, rId)
            ?: return null
        if (mediaPath.endsWith(".emf", true) || mediaPath.endsWith(".wmf", true)) {
            return null // Fallback handled gracefully if needed
        }

        val srcRect = blipFill.firstChildLocal("srcRect")
        val cropL = (srcRect?.getAttribute("l")?.toFloatOrNull() ?: 0f) / 100_000f
        val cropT = (srcRect?.getAttribute("t")?.toFloatOrNull() ?: 0f) / 100_000f
        val cropR = (srcRect?.getAttribute("r")?.toFloatOrNull() ?: 0f) / 100_000f
        val cropB = (srcRect?.getAttribute("b")?.toFloatOrNull() ?: 0f) / 100_000f
        val alphaMod = blip.firstChildLocal("alphaModFix")?.getAttribute("amt")?.toFloatOrNull()?.div(100_000f) ?: 1f

        val spPr = el.firstChildLocal("spPr")
        val xfrm = parseTransform(spPr?.firstChildLocal("xfrm"))
        if (!xfrm.isValid) return null
        val preset = spPr?.firstChildLocal("prstGeom")?.getAttribute("prst")?.takeIf { it.isNotBlank() } ?: "rect"
        val line = parseLine(spPr?.firstChildLocal("ln"), ctx.theme, ctx.clrMap) ?: PptxLine()
        val effectLst = spPr?.firstChildLocal("effectLst")
        val shadow = parseShadow(effectLst, ctx.theme, ctx.clrMap)
        val glow = parseGlow(effectLst, ctx.theme, ctx.clrMap)
        val reflection = parseReflection(effectLst)

        return PptxShape.PictureShape(
            id = id,
            name = name,
            transform = xfrm,
            altText = altText,
            mediaPath = mediaPath,
            cropL = cropL,
            cropT = cropT,
            cropR = cropR,
            cropB = cropB,
            alpha = alphaMod.coerceIn(0f, 1f),
            presetGeom = preset,
            line = line,
            shadow = shadow,
            glow = glow,
            reflection = reflection,
        )
    }

    private fun parseGraphicFrame(el: Element, ctx: ParseCtx): PptxShape? {
        val cNvPr = el.firstChildLocal("nvGraphicFramePr")?.firstChildLocal("cNvPr")
        val id = cNvPr?.getAttribute("id").orEmpty()
        val name = cNvPr?.getAttribute("name").orEmpty()
        val altText = cNvPr?.getAttribute("descr").orEmpty()
        val xfrm = parseTransform(el.firstChildLocal("xfrm"))
        val graphicData = el.firstChildLocal("graphic")?.firstChildLocal("graphicData") ?: return null
        val uri = graphicData.getAttribute("uri")

        return when {
            uri.contains("table", ignoreCase = true) -> {
                val tbl = graphicData.firstChildLocal("tbl") ?: return null
                PptxShape.TableShape(id = id, name = name, transform = xfrm, altText = altText, table = parseTable(tbl, ctx))
            }
            uri.contains("diagram", ignoreCase = true) -> {
                // SmartArt via its cached drawing XML if present
                val drawingPath = ctx.rels.values.firstOrNull { it.shortType == "diagramDrawing" }
                    ?.let { OoxmlPackage.resolveRelative(ctx.partPath, it.target) }
                if (drawingPath != null && ctx.pkg.hasEntry(drawingPath)) {
                    val cached = parseDiagramDrawing(drawingPath, ctx)
                    PptxShape.SmartArtShape(id = id, name = name, transform = xfrm, altText = altText, cachedShapes = cached)
                } else {
                    PptxShape.PlaceholderShape(id, name, xfrm, altText = altText, kind = "SmartArt", label = name.ifBlank { "SmartArt Diagram" })
                }
            }
            uri.contains("chart", ignoreCase = true) -> {
                val chartRId = graphicData.firstChildLocal("chart")?.attrRelId()
                val chartPath = chartRId?.let { ctx.rels[it]?.target }?.let { OoxmlPackage.resolveRelative(ctx.partPath, it) }
                val parsed = chartPath?.let { parseChartPart(it, ctx) }
                if (parsed != null && parsed.series.isNotEmpty()) {
                    PptxShape.ChartShape(id = id, name = name, transform = xfrm, altText = altText, chart = parsed)
                } else {
                    PptxShape.PlaceholderShape(id, name, xfrm, altText = altText, kind = "Chart", label = name.ifBlank { "Chart" })
                }
            }
            uri.contains("ole", ignoreCase = true) ->
                PptxShape.PlaceholderShape(id, name, xfrm, altText = altText, kind = "OLE Object", label = name.ifBlank { "Embedded Object" })
            else ->
                PptxShape.PlaceholderShape(id, name, xfrm, altText = altText, kind = "Graphic", label = name.ifBlank { "Embedded Content" })
        }
    }

    /** Parses DrawingML chart XML for basic bar, column, line, and pie charts. */
    private fun parseChartPart(chartPath: String, ctx: ParseCtx): PptxChart? = runCatching {
        val doc = ctx.pkg.openStream(chartPath)?.use(::parseDom) ?: return@runCatching null
        val root = doc.documentElement
        parseChartDom(root, ctx.theme, ctx.clrMap)
    }.getOrNull()

    internal fun parseChartDom(chartRoot: Element, theme: OoxmlTheme, clrMap: Map<String, String>): PptxChart? {
        val chartEl = chartRoot.firstChildLocal("chart") ?: return null
        val titleText = findFirstDescendantLocal(chartEl.firstChildLocal("title") ?: chartEl, "t")
            ?.takeIf { chartEl.firstChildLocal("title") != null }
            ?.textContent
            ?.trim()
            .orEmpty()
        val plotArea = chartEl.firstChildLocal("plotArea") ?: return null

        val accentKeys = arrayOf("accent1", "accent2", "accent3", "accent4", "accent5", "accent6")
        val chartTypeNode = plotArea.firstChildLocal("barChart")
            ?: plotArea.firstChildLocal("bar3DChart")
            ?: plotArea.firstChildLocal("lineChart")
            ?: plotArea.firstChildLocal("line3DChart")
            ?: plotArea.firstChildLocal("pieChart")
            ?: plotArea.firstChildLocal("pie3DChart")
            ?: plotArea.firstChildLocal("doughnutChart")
            ?: return null

        val type = when (chartTypeNode.localNameOrTag()) {
            "barChart", "bar3DChart" -> {
                val barDir = chartTypeNode.firstChildLocal("barDir")?.getAttribute("val")
                if (barDir == "bar") PptxChartType.BAR else PptxChartType.COLUMN
            }
            "lineChart", "line3DChart" -> PptxChartType.LINE
            else -> PptxChartType.PIE
        }

        val serNodes = chartTypeNode.childElements("ser")
        if (serNodes.isEmpty()) return null

        val categories = ArrayList<String>()
        val seriesList = ArrayList<PptxChartSeries>()

        serNodes.forEachIndexed { idx, ser ->
            val name = ser.firstChildLocal("tx")?.let { tx ->
                findFirstDescendantLocal(tx, "v")?.textContent?.trim()
            }.orEmpty().ifBlank { "Series ${idx + 1}" }

            if (categories.isEmpty()) {
                ser.firstChildLocal("cat")?.let { cat ->
                    val cache = findFirstDescendantLocal(cat, "strCache") ?: findFirstDescendantLocal(cat, "numCache")
                    cache?.childElements("pt")
                        ?.sortedBy { it.getAttribute("idx").toIntOrNull() ?: 0 }
                        ?.forEach { pt ->
                            categories.add(pt.firstChildLocal("v")?.textContent.orEmpty())
                        }
                }
            }

            val values = ArrayList<Double>()
            ser.firstChildLocal("val")?.let { vNode ->
                val numCache = findFirstDescendantLocal(vNode, "numCache")
                numCache?.childElements("pt")
                    ?.sortedBy { it.getAttribute("idx").toIntOrNull() ?: 0 }
                    ?.forEach { pt ->
                        values.add(pt.firstChildLocal("v")?.textContent?.toDoubleOrNull() ?: 0.0)
                    }
            }
            val color = ser.firstChildLocal("spPr")?.firstChildLocal("solidFill")
                ?.let { OoxmlTheme.resolveDomColor(it, theme, clrMap) }
                ?: theme.resolveSchemeColor(accentKeys[idx % accentKeys.size], clrMap)
            if (values.isNotEmpty()) {
                seriesList.add(PptxChartSeries(name = name, values = values, colorArgb = color))
            }
        }
        return if (seriesList.isEmpty()) null else PptxChart(type = type, title = titleText, categories = categories, series = seriesList)
    }

    private fun parseDiagramDrawing(drawingPath: String, ctx: ParseCtx): List<PptxShape> {
        val out = ArrayList<PptxShape>()
        runCatching {
            val doc = ctx.pkg.openStream(drawingPath)?.use(::parseDom) ?: return emptyList()
            val tree = doc.documentElement.firstChildLocal("spTree") ?: return emptyList()
            val diagCtx = ctx.copy(partPath = drawingPath, rels = ctx.pkg.relationships(drawingPath))
            parseSpTree(tree, diagCtx, skipPlaceholders = false, out = out)
        }
        return out
    }

    private fun parseTable(tbl: Element, ctx: ParseCtx): PptxTable {
        val tblPr = tbl.firstChildLocal("tblPr")
        val firstRow = tblPr?.getAttribute("firstRow").let { it == "1" || it == "true" }
        val bandRow = tblPr?.getAttribute("bandRow").let { it == "1" || it == "true" }

        val gridCols = tbl.firstChildLocal("tblGrid")?.childElements("gridCol").orEmpty()
        val colWidths = DoubleArray(gridCols.size) { i ->
            gridCols[i].getAttribute("w").toDoubleOrNull() ?: 1_000_000.0
        }

        val rows = tbl.childElements("tr").mapIndexed { rIdx, tr ->
            val h = tr.getAttribute("h").toDoubleOrNull() ?: 400_000.0
            val cells = tr.childElements("tc").map { tc ->
                val tcPr = tc.firstChildLocal("tcPr")
                val fill = parseFill(tcPr, ctx.rels, ctx.partPath, ctx.theme, ctx.clrMap)
                    ?: if (firstRow && rIdx == 0) PptxFill.Solid(ctx.theme.resolveSchemeColor("accent1", ctx.clrMap))
                    else if (bandRow && rIdx % 2 == 1) PptxFill.Solid(OoxmlTheme.applyHslTint(ctx.theme.resolveSchemeColor("accent1", ctx.clrMap), 0.85))
                    else PptxFill.None

                val gridSpan = tc.getAttribute("gridSpan").toIntOrNull()?.coerceAtLeast(1) ?: 1
                val rowSpan = tc.getAttribute("rowSpan").toIntOrNull()?.coerceAtLeast(1) ?: 1
                val hMerge = tc.getAttribute("hMerge").let { it == "1" || it == "true" }
                val vMerge = tc.getAttribute("vMerge").let { it == "1" || it == "true" }

                val anchor = when (tcPr?.getAttribute("anchor")) {
                    "ctr" -> PptxTextAnchor.CENTER
                    "b" -> PptxTextAnchor.BOTTOM
                    else -> PptxTextAnchor.TOP
                }
                val defaultBorder = PptxLine(widthEmu = 6_350.0, fill = PptxFill.Solid(0xFFCBD5E1.toInt()))
                val bL = parseLine(tcPr?.firstChildLocal("lnL"), ctx.theme, ctx.clrMap) ?: defaultBorder
                val bR = parseLine(tcPr?.firstChildLocal("lnR"), ctx.theme, ctx.clrMap) ?: defaultBorder
                val bT = parseLine(tcPr?.firstChildLocal("lnT"), ctx.theme, ctx.clrMap) ?: defaultBorder
                val bB = parseLine(tcPr?.firstChildLocal("lnB"), ctx.theme, ctx.clrMap) ?: defaultBorder

                val txBody = tc.firstChildLocal("txBody")?.let {
                    parseTextBody(it, ctx, null, null, null, null, null)
                }

                PptxTableCell(
                    textBody = txBody,
                    fill = fill,
                    borderL = bL,
                    borderR = bR,
                    borderT = bT,
                    borderB = bB,
                    gridSpan = gridSpan,
                    rowSpan = rowSpan,
                    hMerge = hMerge,
                    vMerge = vMerge,
                    insetLeftEmu = tcPr?.getAttribute("marL")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_LR_EMU,
                    insetRightEmu = tcPr?.getAttribute("marR")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_LR_EMU,
                    insetTopEmu = tcPr?.getAttribute("marT")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_TB_EMU,
                    insetBottomEmu = tcPr?.getAttribute("marB")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_TB_EMU,
                    anchor = anchor,
                )
            }
            PptxTableRow(heightEmu = h, cells = cells)
        }
        return PptxTable(colWidthsEmu = colWidths, rows = rows, firstRow = firstRow, bandRow = bandRow)
    }

    private fun parseTextBody(
        txBody: Element,
        ctx: ParseCtx,
        phType: String?,
        phIdx: String?,
        layoutPh: Element?,
        masterPh: Element?,
        styleEl: Element?,
    ): PptxTextBody {
        val bodyPr = txBody.firstChildLocal("bodyPr")
        val anchor = when (bodyPr?.getAttribute("anchor")) {
            "ctr" -> PptxTextAnchor.CENTER
            "b" -> PptxTextAnchor.BOTTOM
            else -> PptxTextAnchor.TOP
        }
        val normAutofit = bodyPr?.firstChildLocal("normAutofit")
        val fontScale = (normAutofit?.getAttribute("fontScale")?.toFloatOrNull() ?: 100_000f) / 100_000f
        val lnSpcReduction = (normAutofit?.getAttribute("lnSpcReduction")?.toFloatOrNull() ?: 0f) / 100_000f
        val wrap = bodyPr?.getAttribute("wrap") != "none"

        val localLstStyle = txBody.firstChildLocal("lstStyle")
        val layoutLstStyle = layoutPh?.firstChildLocal("txBody")?.firstChildLocal("lstStyle")
        val masterStyleBlock = when (phType) {
            "title", "ctrTitle" -> ctx.masterTxStyles?.firstChildLocal("titleStyle")
            "body", "subTitle", "obj" -> ctx.masterTxStyles?.firstChildLocal("bodyStyle")
            else -> if (phIdx != null) ctx.masterTxStyles?.firstChildLocal("bodyStyle")
            else ctx.masterTxStyles?.firstChildLocal("otherStyle")
        }
        val styleFontColor = styleEl?.firstChildLocal("fontRef")?.let { OoxmlTheme.resolveDomColor(it, ctx.theme, ctx.clrMap) }

        val paragraphs = txBody.childElements("p").map { p ->
            val pPr = p.firstChildLocal("pPr")
            val lvl = (pPr?.getAttribute("lvl")?.toIntOrNull() ?: 0).coerceIn(0, 8)
            val lvlTag = "lvl${lvl + 1}pPr"

            // Inheritance stack from lowest -> highest priority
            val lvlChain = listOfNotNull(
                ctx.presDefaultTextStyle?.firstChildLocal(lvlTag),
                masterStyleBlock?.firstChildLocal(lvlTag),
                masterPh?.firstChildLocal("txBody")?.firstChildLocal("lstStyle")?.firstChildLocal(lvlTag),
                layoutLstStyle?.firstChildLocal(lvlTag),
                localLstStyle?.firstChildLocal(lvlTag),
                pPr,
            )

            var algn = PptxTextAlign.LEFT
            var rtl = false
            var marL = 0.0
            var indent = 0.0
            var spcBefPt = 0f
            var spcAftPt = 0f
            var lnSpcPct = 100f
            var lnSpcFixed: Float? = null
            var bullet: PptxBullet = PptxBullet.None

            var baseBold = false
            var baseItalic = false
            var baseUnderline = false
            var baseStrike = false
            var baseSizePt = 18f
            var baseFont = ctx.theme.minorLatin
            var baseColor = styleFontColor ?: ctx.theme.resolveSchemeColor("tx1", ctx.clrMap)

            for (lvlPr in lvlChain) {
                when (lvlPr.getAttribute("algn")) {
                    "l" -> algn = PptxTextAlign.LEFT
                    "ctr" -> algn = PptxTextAlign.CENTER
                    "r" -> algn = PptxTextAlign.RIGHT
                    "just" -> algn = PptxTextAlign.JUSTIFY
                    "dist" -> algn = PptxTextAlign.DISTRIBUTED
                }
                if (lvlPr.hasAttribute("rtl")) rtl = lvlPr.getAttribute("rtl").let { it == "1" || it == "true" }
                lvlPr.getAttribute("marL").toDoubleOrNull()?.let { marL = it }
                lvlPr.getAttribute("indent").toDoubleOrNull()?.let { indent = it }
                lvlPr.firstChildLocal("spcBef")?.let { s ->
                    s.firstChildLocal("spcPts")?.getAttribute("val")?.toFloatOrNull()?.let { spcBefPt = it / 100f }
                }
                lvlPr.firstChildLocal("spcAft")?.let { s ->
                    s.firstChildLocal("spcPts")?.getAttribute("val")?.toFloatOrNull()?.let { spcAftPt = it / 100f }
                }
                lvlPr.firstChildLocal("lnSpc")?.let { l ->
                    l.firstChildLocal("spcPct")?.getAttribute("val")?.toFloatOrNull()?.let { lnSpcPct = it / 1000f }
                    l.firstChildLocal("spcPts")?.getAttribute("val")?.toFloatOrNull()?.let { lnSpcFixed = it / 100f }
                }
                when {
                    lvlPr.firstChildLocal("buNone") != null -> bullet = PptxBullet.None
                    lvlPr.firstChildLocal("buChar") != null -> {
                        val sym = normalizeSymbolPua(lvlPr.firstChildLocal("buChar")!!.getAttribute("char").ifEmpty { "•" })
                        val bColor = lvlPr.firstChildLocal("buClr")?.let { OoxmlTheme.resolveDomColor(it, ctx.theme, ctx.clrMap) }
                        val bSz = lvlPr.firstChildLocal("buSzPct")?.getAttribute("val")?.toFloatOrNull()?.div(1000f) ?: 100f
                        bullet = PptxBullet.Char(sym, bColor, bSz)
                    }
                    lvlPr.firstChildLocal("buAutoNum") != null -> {
                        val bn = lvlPr.firstChildLocal("buAutoNum")!!
                        val bColor = lvlPr.firstChildLocal("buClr")?.let { OoxmlTheme.resolveDomColor(it, ctx.theme, ctx.clrMap) }
                        val bSz = lvlPr.firstChildLocal("buSzPct")?.getAttribute("val")?.toFloatOrNull()?.div(1000f) ?: 100f
                        bullet = PptxBullet.AutoNum(
                            type = bn.getAttribute("type").ifEmpty { "arabicPeriod" },
                            startAt = bn.getAttribute("startAt").toIntOrNull() ?: 1,
                            colorArgb = bColor,
                            sizePct = bSz,
                        )
                    }
                }
                lvlPr.firstChildLocal("defRPr")?.let { rPr ->
                    if (rPr.hasAttribute("b")) baseBold = rPr.getAttribute("b").let { it == "1" || it == "true" }
                    if (rPr.hasAttribute("i")) baseItalic = rPr.getAttribute("i").let { it == "1" || it == "true" }
                    if (rPr.hasAttribute("u")) baseUnderline = rPr.getAttribute("u").let { it.isNotEmpty() && it != "none" }
                    if (rPr.hasAttribute("strike")) baseStrike = rPr.getAttribute("strike").let { it.isNotEmpty() && it != "noStrike" }
                    rPr.getAttribute("sz").toFloatOrNull()?.let { baseSizePt = it / 100f }
                    rPr.firstChildLocal("latin")?.getAttribute("typeface")?.takeIf { it.isNotBlank() }?.let {
                        baseFont = ctx.theme.resolveFontName(it)
                    }
                    rPr.firstChildLocal("solidFill")?.let { sf ->
                        OoxmlTheme.resolveDomColor(sf, ctx.theme, ctx.clrMap)?.let { baseColor = it }
                    }
                }
            }

            val runs = ArrayList<PptxTextRun>()
            val pChildren = p.childNodes
            for (ci in 0 until pChildren.length) {
                val cn = pChildren.item(ci) as? Element ?: continue
                when (cn.localNameOrTag()) {
                    "r", "fld" -> {
                        val isSlideNum = cn.localNameOrTag() == "fld" && cn.getAttribute("type") == "slidenum"
                        val rawText = if (isSlideNum) ctx.slideNumber.toString() else cn.firstChildLocal("t")?.textContent.orEmpty()
                        val text = normalizeSymbolPua(rawText).replace("\t", "    ")
                        val rPr = cn.firstChildLocal("rPr")
                        val b = rPr?.takeIf { it.hasAttribute("b") }?.getAttribute("b")?.let { it == "1" || it == "true" } ?: baseBold
                        val itl = rPr?.takeIf { it.hasAttribute("i") }?.getAttribute("i")?.let { it == "1" || it == "true" } ?: baseItalic
                        val u = rPr?.takeIf { it.hasAttribute("u") }?.getAttribute("u")?.let { it.isNotEmpty() && it != "none" } ?: baseUnderline
                        val st = rPr?.takeIf { it.hasAttribute("strike") }?.getAttribute("strike")?.let { it.isNotEmpty() && it != "noStrike" } ?: baseStrike
                        val sz = rPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f) ?: baseSizePt
                        val font = rPr?.firstChildLocal("latin")?.getAttribute("typeface")?.takeIf { it.isNotBlank() }
                            ?.let { ctx.theme.resolveFontName(it) } ?: baseFont
                        val hlinkRId = rPr?.firstChildLocal("hlinkClick")?.attrRelId()
                        val hlink = hlinkRId?.let { ctx.rels[it]?.target }
                        val color = rPr?.firstChildLocal("solidFill")?.let { OoxmlTheme.resolveDomColor(it, ctx.theme, ctx.clrMap) }
                            ?: if (hlink != null) ctx.theme.resolveSchemeColor("hlink", ctx.clrMap) else baseColor
                        runs.add(PptxTextRun(text, b, itl, u || hlink != null, st, sz, font, color, hlink))
                    }
                    "br" -> runs.add(PptxTextRun("\n", fontSizePt = baseSizePt, isBreak = true))
                }
            }

            PptxParagraph(
                level = lvl,
                align = algn,
                rtl = rtl,
                marginLeftEmu = marL,
                indentEmu = indent,
                spaceBeforePt = spcBefPt,
                spaceAfterPt = spcAftPt,
                lineSpacingPct = (lnSpcPct * (1f - lnSpcReduction)).coerceAtLeast(50f),
                lineSpacingFixedPt = lnSpcFixed,
                bullet = bullet,
                runs = runs,
            )
        }

        return PptxTextBody(
            anchor = anchor,
            insetLeftEmu = bodyPr?.getAttribute("lIns")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_LR_EMU,
            insetRightEmu = bodyPr?.getAttribute("rIns")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_LR_EMU,
            insetTopEmu = bodyPr?.getAttribute("tIns")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_TB_EMU,
            insetBottomEmu = bodyPr?.getAttribute("bIns")?.toDoubleOrNull() ?: PptxUnits.DEFAULT_INSET_TB_EMU,
            fontScale = fontScale.coerceIn(0.25f, 1.5f),
            lineSpaceReduction = lnSpcReduction.coerceIn(0f, 0.5f),
            wrap = wrap,
            vertical = bodyPr?.getAttribute("vert"),
            numColumns = bodyPr?.getAttribute("numCol")?.toIntOrNull()?.coerceIn(1, 6) ?: 1,
            paragraphs = paragraphs,
        )
    }

    private fun findPlaceholder(spTree: Element?, phType: String?, phIdx: String?): Element? {
        if (spTree == null || (phType == null && phIdx == null)) return null
        val shapes = spTree.childElements("sp")
        if (phIdx != null) {
            shapes.firstOrNull {
                it.firstChildLocal("nvSpPr")?.firstChildLocal("nvPr")?.firstChildLocal("ph")?.getAttribute("idx") == phIdx
            }?.let { return it }
        }
        if (phType != null) {
            shapes.firstOrNull {
                it.firstChildLocal("nvSpPr")?.firstChildLocal("nvPr")?.firstChildLocal("ph")?.getAttribute("type") == phType
            }?.let { return it }
        }
        return null
    }

    private fun parseTransform(xfrm: Element?): PptxTransform {
        if (xfrm == null) return PptxTransform()
        val off = xfrm.firstChildLocal("off")
        val ext = xfrm.firstChildLocal("ext")
        val chOff = xfrm.firstChildLocal("chOff")
        val chExt = xfrm.firstChildLocal("chExt")
        return PptxTransform(
            x = off?.getAttribute("x")?.toDoubleOrNull() ?: 0.0,
            y = off?.getAttribute("y")?.toDoubleOrNull() ?: 0.0,
            cx = ext?.getAttribute("cx")?.toDoubleOrNull() ?: 0.0,
            cy = ext?.getAttribute("cy")?.toDoubleOrNull() ?: 0.0,
            rotDeg = ((xfrm.getAttribute("rot").toDoubleOrNull() ?: 0.0) / PptxUnits.ANGLE_UNIT_PER_DEG).toFloat(),
            flipH = xfrm.getAttribute("flipH").let { it == "1" || it == "true" },
            flipV = xfrm.getAttribute("flipV").let { it == "1" || it == "true" },
            chOffX = chOff?.getAttribute("x")?.toDoubleOrNull() ?: 0.0,
            chOffY = chOff?.getAttribute("y")?.toDoubleOrNull() ?: 0.0,
            chExtX = chExt?.getAttribute("cx")?.toDoubleOrNull() ?: 0.0,
            chExtY = chExt?.getAttribute("cy")?.toDoubleOrNull() ?: 0.0,
        )
    }

    private fun parseFill(
        container: Element?,
        rels: Map<String, OoxmlRelationship>,
        partPath: String,
        theme: OoxmlTheme,
        clrMap: Map<String, String>,
        groupFill: PptxFill? = null,
    ): PptxFill? {
        if (container == null) return null
        val children = container.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            when (el.localNameOrTag()) {
                "noFill" -> return PptxFill.None
                "grpFill" -> return groupFill ?: PptxFill.None
                "solidFill" -> OoxmlTheme.resolveDomColor(el, theme, clrMap)?.let { return PptxFill.Solid(it) }
                "gradFill" -> {
                    val stops = el.firstChildLocal("gsLst")?.childElements("gs")?.mapNotNull { gs ->
                        val pos = (gs.getAttribute("pos").toFloatOrNull() ?: 0f) / 100_000f
                        val c = OoxmlTheme.resolveDomColor(gs, theme, clrMap) ?: return@mapNotNull null
                        pos.coerceIn(0f, 1f) to c
                    }?.sortedBy { it.first }.orEmpty()
                    if (stops.isNotEmpty()) {
                        val lin = el.firstChildLocal("lin")
                        val path = el.firstChildLocal("path")
                        val angDeg = ((lin?.getAttribute("ang")?.toDoubleOrNull() ?: 5_400_000.0) / PptxUnits.ANGLE_UNIT_PER_DEG).toFloat()
                        return PptxFill.Gradient(stops, angDeg, radial = path != null)
                    }
                }
                "pattFill" -> {
                    val prst = el.getAttribute("prst")
                    val fg = OoxmlTheme.resolveDomColor(el.firstChildLocal("fgClr"), theme, clrMap) ?: 0xFF000000.toInt()
                    val bg = OoxmlTheme.resolveDomColor(el.firstChildLocal("bgClr"), theme, clrMap) ?: 0xFFFFFFFF.toInt()
                    return PptxFill.Pattern(prst, fg, bg)
                }
                "blipFill" -> {
                    val rId = el.firstChildLocal("blip")?.attrRel("embed") ?: return null
                    val target = rels[rId]?.target ?: return null
                    val mediaPath = OoxmlPackage.resolveRelative(partPath, target)
                    val sr = el.firstChildLocal("srcRect")
                    return PptxFill.Picture(
                        mediaPath = mediaPath,
                        cropL = (sr?.getAttribute("l")?.toFloatOrNull() ?: 0f) / 100_000f,
                        cropT = (sr?.getAttribute("t")?.toFloatOrNull() ?: 0f) / 100_000f,
                        cropR = (sr?.getAttribute("r")?.toFloatOrNull() ?: 0f) / 100_000f,
                        cropB = (sr?.getAttribute("b")?.toFloatOrNull() ?: 0f) / 100_000f,
                    )
                }
            }
        }
        return null
    }

    private fun parseLine(ln: Element?, theme: OoxmlTheme, clrMap: Map<String, String>): PptxLine? {
        if (ln == null) return null
        val width = ln.getAttribute("w").toDoubleOrNull() ?: 12_700.0
        val fill = parseFill(ln, emptyMap(), "", theme, clrMap) ?: PptxFill.None
        val dash = when (ln.firstChildLocal("prstDash")?.getAttribute("val")) {
            "dot" -> PptxDashStyle.DOT
            "dash" -> PptxDashStyle.DASH
            "dashDot" -> PptxDashStyle.DASH_DOT
            "lgDash" -> PptxDashStyle.LG_DASH
            "lgDashDot" -> PptxDashStyle.LG_DASH_DOT
            "sysDot" -> PptxDashStyle.SYS_DOT
            "sysDash" -> PptxDashStyle.SYS_DASH
            else -> PptxDashStyle.SOLID
        }
        fun parseEnd(tag: String): PptxArrowEnd {
            val e = ln.firstChildLocal(tag) ?: return PptxArrowEnd()
            val t = when (e.getAttribute("type")) {
                "triangle" -> PptxArrowType.TRIANGLE
                "stealth" -> PptxArrowType.STEALTH
                "diamond" -> PptxArrowType.DIAMOND
                "oval" -> PptxArrowType.OVAL
                "arrow" -> PptxArrowType.ARROW
                else -> PptxArrowType.NONE
            }
            return PptxArrowEnd(t, e.getAttribute("w").ifBlank { "med" }, e.getAttribute("len").ifBlank { "med" })
        }
        return PptxLine(widthEmu = width, fill = fill, dash = dash, headEnd = parseEnd("headEnd"), tailEnd = parseEnd("tailEnd"))
    }

    /**
     * Maps common Windows `Symbol` / `Wingdings` Private Use Area codepoints (`U+F0xx`)
     * to standard Unicode equivalents so bundled fonts don't render tofu `□` boxes.
     */
    internal fun normalizeSymbolPua(text: String): String {
        if (text.none { it in '\uF000'..'\uF0FF' }) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(
                when (ch) {
                    '\uF0AC', '\uF0DF' -> '\u2190' // ←
                    '\uF0AE', '\uF0E0' -> '\u2192' // →
                    '\uF0AD', '\uF0E1' -> '\u2191' // ↑
                    '\uF0AF', '\uF0E2' -> '\u2193' // ↓
                    '\uF0AB', '\uF0E4' -> '\u2194' // ↔
                    '\uF0D9' -> '\u2227'           // ∧ (logical AND)
                    '\uF0DA' -> '\u2228'           // ∨ (logical OR)
                    '\uF0B7' -> '\u2022'           // •
                    '\uF0D8' -> '\u27A2'           // ➢
                    '\uF0A7' -> '\u25AA'           // ▪
                    '\uF0FC' -> '\u2713'           // ✓
                    '\uF020' -> ' '
                    else -> ch
                },
            )
        }
        return sb.toString()
    }

    private fun parseShadow(effectLst: Element?, theme: OoxmlTheme, clrMap: Map<String, String>): PptxShadow? {
        val shdw = effectLst?.firstChildLocal("outerShdw") ?: return null
        val blur = shdw.getAttribute("blurRad").toDoubleOrNull() ?: 50_800.0
        val dist = shdw.getAttribute("dist").toDoubleOrNull() ?: 38_100.0
        val dir = ((shdw.getAttribute("dir").toDoubleOrNull() ?: 2_700_000.0) / PptxUnits.ANGLE_UNIT_PER_DEG).toFloat()
        val color = OoxmlTheme.resolveDomColor(shdw, theme, clrMap) ?: 0x55000000
        return PptxShadow(blur, dist, dir, color)
    }

    private fun parseGlow(effectLst: Element?, theme: OoxmlTheme, clrMap: Map<String, String>): PptxGlow? {
        val glow = effectLst?.firstChildLocal("glow") ?: return null
        val rad = glow.getAttribute("rad").toDoubleOrNull() ?: 63_500.0
        val color = OoxmlTheme.resolveDomColor(glow, theme, clrMap) ?: 0x882563EB.toInt()
        return PptxGlow(radiusEmu = rad, colorArgb = color)
    }

    private fun parseReflection(effectLst: Element?): PptxReflection? {
        val refl = effectLst?.firstChildLocal("reflection") ?: return null
        val blur = refl.getAttribute("blurRad").toDoubleOrNull() ?: 6_350.0
        val stA = (refl.getAttribute("stA").toFloatOrNull() ?: 45_000f) / 100_000f
        val endA = (refl.getAttribute("endA").toFloatOrNull() ?: 0f) / 100_000f
        val dist = refl.getAttribute("dist").toDoubleOrNull() ?: 0.0
        return PptxReflection(blurRadEmu = blur, startAlpha = stA.coerceIn(0f, 1f), endAlpha = endA.coerceIn(0f, 1f), distEmu = dist)
    }

    private fun parseCustomGeom(custGeom: Element): List<PptxCustomPath> {
        val pathLst = custGeom.firstChildLocal("pathLst") ?: return emptyList()
        return pathLst.childElements("path").map { pathEl ->
            val w = pathEl.getAttribute("w").toFloatOrNull() ?: 100f
            val h = pathEl.getAttribute("h").toFloatOrNull() ?: 100f
            val cmds = ArrayList<PptxPathCmd>()
            val children = pathEl.childNodes
            for (i in 0 until children.length) {
                val c = children.item(i) as? Element ?: continue
                when (c.localNameOrTag()) {
                    "moveTo" -> c.firstChildLocal("pt")?.let {
                        cmds.add(PptxPathCmd.MoveTo(it.getAttribute("x").toFloatOrNull() ?: 0f, it.getAttribute("y").toFloatOrNull() ?: 0f))
                    }
                    "lnTo" -> c.firstChildLocal("pt")?.let {
                        cmds.add(PptxPathCmd.LineTo(it.getAttribute("x").toFloatOrNull() ?: 0f, it.getAttribute("y").toFloatOrNull() ?: 0f))
                    }
                    "cubicBezTo" -> {
                        val pts = c.childElements("pt")
                        if (pts.size >= 3) {
                            cmds.add(
                                PptxPathCmd.CubicTo(
                                    pts[0].getAttribute("x").toFloatOrNull() ?: 0f, pts[0].getAttribute("y").toFloatOrNull() ?: 0f,
                                    pts[1].getAttribute("x").toFloatOrNull() ?: 0f, pts[1].getAttribute("y").toFloatOrNull() ?: 0f,
                                    pts[2].getAttribute("x").toFloatOrNull() ?: 0f, pts[2].getAttribute("y").toFloatOrNull() ?: 0f,
                                ),
                            )
                        }
                    }
                    "quadBezTo" -> {
                        val pts = c.childElements("pt")
                        if (pts.size >= 2) {
                            cmds.add(
                                PptxPathCmd.QuadTo(
                                    pts[0].getAttribute("x").toFloatOrNull() ?: 0f, pts[0].getAttribute("y").toFloatOrNull() ?: 0f,
                                    pts[1].getAttribute("x").toFloatOrNull() ?: 0f, pts[1].getAttribute("y").toFloatOrNull() ?: 0f,
                                ),
                            )
                        }
                    }
                    "close" -> cmds.add(PptxPathCmd.Close)
                }
            }
            PptxCustomPath(
                w = w,
                h = h,
                commands = cmds,
                fill = pathEl.getAttribute("fill") != "none",
                stroke = pathEl.getAttribute("stroke") != "0" && pathEl.getAttribute("stroke") != "false",
            )
        }
    }
}

private fun Element.firstElementChild(): Element? {
    val nl = childNodes
    for (i in 0 until nl.length) {
        val n = nl.item(i)
        if (n is Element) return n
    }
    return null
}

private fun Element.firstChildLocal(localName: String): Element? {
    val nl = childNodes
    for (i in 0 until nl.length) {
        val n = nl.item(i)
        if (n is Element && n.localNameOrTag() == localName) return n
    }
    return null
}

private fun Element.childElements(localName: String): List<Element> {
    val out = ArrayList<Element>()
    val nl = childNodes
    for (i in 0 until nl.length) {
        val n = nl.item(i)
        if (n is Element && n.localNameOrTag() == localName) out.add(n)
    }
    return out
}

private fun Element.attrRelId(): String? = attrRel("id")

private fun Element.attrRel(local: String): String? {
    val attrs = attributes ?: return null
    for (i in 0 until attrs.length) {
        val a = attrs.item(i)
        val ln = a.localName ?: a.nodeName.substringAfter(':')
        val ns = a.namespaceURI.orEmpty()
        val pfx = a.prefix.orEmpty()
        if (ln == local && (pfx == "r" || ns.contains("relationships", ignoreCase = true) || a.nodeName == "r:$local")) {
            return a.nodeValue
        }
    }
    return null
}
