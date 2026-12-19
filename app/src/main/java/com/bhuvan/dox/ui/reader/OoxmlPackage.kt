package com.bhuvan.dox.ui.reader

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Shared OOXML zip-package helper used by both Excel (`.xlsx`) and PowerPoint (`.pptx`).
 *
 * Handles relationship resolution (`_rels`), `[Content_Types].xml` lookups,
 * relative path normalization, and namespace-agnostic XML pull parsing.
 */
class OoxmlPackage(val file: File) : AutoCloseable {
    private val zip = ZipFile(file)
    private val relsCache = HashMap<String, Map<String, OoxmlRelationship>>()

    fun hasEntry(path: String): Boolean = zip.getEntry(normalize(path)) != null

    fun openStream(path: String): InputStream? {
        val entry = zip.getEntry(normalize(path)) ?: return null
        return zip.getInputStream(entry)
    }

    fun readBytes(path: String): ByteArray? = openStream(path)?.use { it.readBytes() }

    fun readText(path: String): String? = readBytes(path)?.toString(Charsets.UTF_8)

    fun listEntries(prefix: String = ""): List<String> {
        val norm = if (prefix.isEmpty()) "" else normalize(prefix)
        val out = ArrayList<String>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (norm.isEmpty() || name.startsWith(norm)) out.add(name)
        }
        return out
    }

    /** Returns relationships defined for [partPath] (e.g. `""` for `_rels/.rels`, `"ppt/presentation.xml"` for `ppt/_rels/presentation.xml.rels`). */
    fun relationships(
        partPath: String,
        parserFactory: () -> XmlPullParser = ::newPullParser,
    ): Map<String, OoxmlRelationship> {
        val norm = normalize(partPath)
        relsCache[norm]?.let { return it }
        val relsPath = relsPathFor(norm)
        val parsed = openStream(relsPath)?.use { parseRels(it, parserFactory) } ?: emptyMap()
        relsCache[norm] = parsed
        return parsed
    }

    /** Resolves a relationship ID on [partPath] to a normalized zip path (or raw URL if External). */
    fun resolveTarget(
        partPath: String,
        rId: String,
        parserFactory: () -> XmlPullParser = ::newPullParser,
    ): String? {
        val rel = relationships(partPath, parserFactory)[rId] ?: return null
        return if (rel.isExternal) rel.target else resolveRelative(partPath, rel.target)
    }

    override fun close() {
        zip.close()
    }

    companion object {
        fun newPullParser(): XmlPullParser =
            XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }.newPullParser()

        fun normalize(path: String): String {
            val clean = path.replace('\\', '/').trimStart('/')
            val parts = clean.split('/')
            val stack = ArrayList<String>(parts.size)
            for (p in parts) {
                when (p) {
                    "", "." -> {}
                    ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
                    else -> stack.add(p)
                }
            }
            return stack.joinToString("/")
        }

        fun relsPathFor(partPath: String): String {
            val norm = normalize(partPath)
            if (norm.isEmpty()) return "_rels/.rels"
            val slash = norm.lastIndexOf('/')
            return if (slash < 0) {
                "_rels/$norm.rels"
            } else {
                norm.substring(0, slash) + "/_rels/" + norm.substring(slash + 1) + ".rels"
            }
        }

        fun resolveRelative(basePartPath: String, target: String): String {
            val clean = target.replace('\\', '/')
            if (clean.startsWith("/")) return normalize(clean)
            val normBase = normalize(basePartPath)
            val dir = normBase.substringBeforeLast('/', "")
            return if (dir.isEmpty()) normalize(clean) else normalize("$dir/$clean")
        }

        fun parseRels(
            input: InputStream,
            parserFactory: () -> XmlPullParser = ::newPullParser,
        ): Map<String, OoxmlRelationship> {
            val out = HashMap<String, OoxmlRelationship>()
            val parser = parserFactory()
            parser.setInput(input, "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.localNameOrRaw() == "Relationship") {
                    val id = parser.getAttributeValue(null, "Id")
                    val target = parser.getAttributeValue(null, "Target")
                    val type = parser.getAttributeValue(null, "Type").orEmpty()
                    val mode = parser.getAttributeValue(null, "TargetMode")
                    if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                        out[id] = OoxmlRelationship(
                            id = id,
                            type = type,
                            target = target,
                            isExternal = mode.equals("External", ignoreCase = true),
                        )
                    }
                }
                event = parser.next()
            }
            return out
        }

        fun parseXmlBytes(bytes: ByteArray): InputStream = ByteArrayInputStream(bytes)
    }
}

data class OoxmlRelationship(
    val id: String,
    val type: String,
    val target: String,
    val isExternal: Boolean = false,
) {
    val shortType: String get() = type.substringAfterLast('/')
}

/** Finds an attribute regardless of namespace prefix (`r:id`, `r:embed`, `r:link`, etc.). */
internal fun XmlPullParser.attrByLocalName(local: String): String? {
    getAttributeValue(null, local)?.let { return it }
    for (i in 0 until attributeCount) {
        val n = getAttributeName(i)
        if (n == local || n.endsWith(":$local")) return getAttributeValue(i)
    }
    return null
}
