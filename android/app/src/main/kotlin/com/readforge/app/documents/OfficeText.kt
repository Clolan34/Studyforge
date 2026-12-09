package com.readforge.app.documents

import com.readforge.app.DocumentImportException
import com.readforge.app.ReadPage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

internal object OfficeText {
    private const val MAX_TOTAL_DECLARED = 125L * 1024 * 1024
    private const val MAX_READ_BYTES = 42L * 1024 * 1024
    private const val MAX_ENTRIES = 3_000
    private const val MAX_SLIDES = 500
    private const val MAX_WORD_XML = 12 * 1024 * 1024
    private const val MAX_SLIDE_XML = 2 * 1024 * 1024
    private const val MAX_META_XML = 1024 * 1024
    private val wordNamespaces = setOf(
        "http://schemas.openxmlformats.org/wordprocessingml/2006/main", "http://purl.oclc.org/ooxml/wordprocessingml/main",
    )
    private val presentationNamespaces = setOf(
        "http://schemas.openxmlformats.org/presentationml/2006/main", "http://purl.oclc.org/ooxml/presentationml/main",
    )
    private val drawingNamespaces = setOf(
        "http://schemas.openxmlformats.org/drawingml/2006/main", "http://purl.oclc.org/ooxml/drawingml/main",
    )
    private val relationshipNamespaces = setOf(
        "http://schemas.openxmlformats.org/officeDocument/2006/relationships", "http://purl.oclc.org/ooxml/officeDocument/relationships",
    )
    private val packageRelationshipNamespaces = setOf(
        "http://schemas.openxmlformats.org/package/2006/relationships", "http://purl.oclc.org/ooxml/package/relationships",
    )
    private val headingStyle = Regex("(?i)heading[ _-]?[1-9]")

    private data class Paragraph(val text: String, val heading: Boolean)
    private data class Slide(val title: String?, val text: String)

    fun read(file: File, kind: String, progress: (Int, Int) -> Unit): List<ReadPage> {
        try {
            ZipFile(file).use { zip ->
                val archive = Archive(zip)
                if (!archive.contains("[Content_Types].xml")) invalid()
                return if (kind == "docx") word(archive, progress) else slides(archive, progress)
            }
        } catch (_: XmlPullParserException) {
            invalid()
        }
    }

    private fun word(archive: Archive, progress: (Int, Int) -> Unit): List<ReadPage> {
        progress(0, 1)
        val paragraphs = ArrayList<Paragraph>()
        var pDepth = -1
        var textDepth = -1
        var deletedDepth = -1
        var fieldDepth = -1
        var header = false
        var total = 0
        var visible = StringBuilder()
        fun append(s: String) {
            total += s.length
            if (total > MAX_DOCUMENT_CHARS) tooMuchText()
            visible.append(s)
        }
        xml(archive.read("word/document.xml", MAX_WORD_XML), 430_000) { p, event ->
            if (event in setOf(XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF)) {
                if (textDepth > 0 && deletedDepth < 0 && fieldDepth < 0) append(p.text.orEmpty())
            } else if (p.namespace in wordNamespaces) {
                if (event == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "p" -> if (pDepth < 0) { pDepth = p.depth; header = false; visible = StringBuilder() }
                        "del", "moveFrom" -> if (deletedDepth < 0) deletedDepth = p.depth
                        "instrText" -> if (fieldDepth < 0) fieldDepth = p.depth
                        "t" -> if (pDepth > 0 && deletedDepth < 0 && fieldDepth < 0) textDepth = p.depth
                        "pStyle" -> if (pDepth > 0 && deletedDepth < 0) {
                            val style = p.getAttributeValue(p.namespace, "val")
                            if (style == "Title" || style?.matches(headingStyle) == true) header = true
                        }
                        "tab" -> if (pDepth > 0 && deletedDepth < 0) append("\t")
                        "br", "cr" -> if (pDepth > 0 && deletedDepth < 0) append("\n")
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    when (p.name) {
                        "t" -> if (p.depth == textDepth) textDepth = -1
                        "del", "moveFrom" -> if (p.depth == deletedDepth) deletedDepth = -1
                        "instrText" -> if (p.depth == fieldDepth) fieldDepth = -1
                        "p" -> if (p.depth == pDepth) {
                            val content = cleanText(visible.toString())
                            if (content.isNotEmpty()) paragraphs.add(Paragraph(content, header))
                            pDepth = -1
                        }
                    }
                }
            }
        }
        if (paragraphs.isEmpty())
            throw DocumentImportException("This DOCX has no readable document text. Embedded pictures and text in unsupported objects are not extracted.")
        val pages = ArrayList<ReadPage>()
        var title: String? = null
        val section = StringBuilder()
        fun flush() {
            for ((part, text) in textChunks(section.toString()).withIndex()) {
                val label = "Section ${pages.size + 1}"
                val heading = cleanTitle(title.orEmpty(), label)
                pages.add(ReadPage(if (part == 0 || title == null) heading else "$heading · Part ${part + 1}", text, label))
                if (pages.size > MAX_READING_UNITS) tooMuchText()
            }
            section.setLength(0)
        }
        for (p in paragraphs) {
            if (p.heading) {
                if (section.isNotEmpty()) flush()
                title = p.text
            }
            if (section.isNotEmpty()) section.append("\n\n")
            section.append(p.text)
        }
        flush()
        progress(1, 1)
        return pages
    }

    private fun slides(archive: Archive, progress: (Int, Int) -> Unit): List<ReadPage> {
        val orderedIds = ArrayList<String>()
        val relationships = HashMap<String, String>()
        xml(archive.read("ppt/presentation.xml", MAX_META_XML), 120_000) { p, event ->
            if (event == XmlPullParser.START_TAG && p.namespace in presentationNamespaces && p.name == "sldId") {
                val id = relationshipNamespaces.firstNotNullOfOrNull { p.getAttributeValue(it, "id") } ?: invalid()
                if (id.length !in 1..256) invalid()
                orderedIds.add(id)
                if (orderedIds.size > MAX_SLIDES) tooLarge()
            }
        }
        xml(archive.read("ppt/_rels/presentation.xml.rels", MAX_META_XML), 120_000) { p, event ->
            if (event == XmlPullParser.START_TAG && p.namespace in packageRelationshipNamespaces && p.name == "Relationship" &&
                p.getAttributeValue(null, "Type")?.endsWith("/slide") == true &&
                !p.getAttributeValue(null, "TargetMode").orEmpty().equals("External", ignoreCase = true)) {
                val id = p.getAttributeValue(null, "Id")?.takeIf { it.length in 1..256 } ?: invalid()
                val target = p.getAttributeValue(null, "Target") ?: invalid()
                if (relationships.put(id, slidePath(target)) != null) invalid()
            }
        }
        if (orderedIds.isEmpty()) throw DocumentImportException("This PPTX contains no slides.")
        val output = ArrayList<ReadPage>()
        var total = 0
        progress(0, orderedIds.size)
        orderedIds.forEachIndexed { index, id ->
            val path = relationships[id] ?: invalid()
            val slide = slideText(archive.read(path, MAX_SLIDE_XML))
            total += slide.text.length
            if (total > MAX_DOCUMENT_CHARS) tooMuchText()
            val label = "Slide ${index + 1}"
            output.add(ReadPage(cleanTitle(slide.title.orEmpty(), label), slide.text, label))
            progress(index + 1, orderedIds.size)
        }
        if (output.all { it.text.isBlank() })
            throw DocumentImportException("This PPTX contains no readable slide text. Text in images and speaker notes is not extracted.")
        return output
    }

    private fun slideText(data: ByteArray): Slide {
        var bodyDepth = -1
        var textDepth = -1
        val result = StringBuilder()
        xml(data, 120_000) { p, event ->
            if (event in setOf(XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF)) {
                if (textDepth > 0) result.append(p.text.orEmpty())
            } else if (event == XmlPullParser.START_TAG) {
                if (p.namespace in presentationNamespaces && p.name == "cSld") bodyDepth = p.depth
                if (p.namespace in drawingNamespaces && bodyDepth > 0) when (p.name) {
                    "t" -> textDepth = p.depth
                    "br" -> result.append('\n')
                    "tab" -> result.append('\t')
                }
            } else if (event == XmlPullParser.END_TAG) {
                if (p.namespace in presentationNamespaces && p.name == "cSld" && bodyDepth == p.depth) bodyDepth = -1
                if (p.namespace in drawingNamespaces) {
                    if (p.name == "t" && p.depth == textDepth) textDepth = -1
                    if ((p.name == "p" || p.name == "tr") && bodyDepth > 0) result.append('\n')
                }
            }
            if (result.length > 150_000) tooMuchText()
        }
        val text = cleanText(result.toString())
        return Slide(text.lineSequence().firstOrNull { it.isNotBlank() }, text)
    }

    private fun slidePath(target: String): String {
        if (target.length !in 1..1024 || '\\' in target) invalid()
        val parsed = try { URI(target.replace(" ", "%20")) } catch (_: Exception) { invalid() }
        val path = parsed.path ?: invalid()
        if (parsed.isAbsolute || parsed.rawAuthority != null || parsed.rawQuery != null || parsed.rawFragment != null ||
            '\\' in path || path.any { it < ' ' || it == '\u007f' }) invalid()
        val canonical = if (path.startsWith('/')) path.removePrefix("/") else "ppt/$path"
        if (!validPath(canonical) || !canonical.startsWith("ppt/slides/") || !canonical.endsWith(".xml")) invalid()
        return canonical
    }

    private class Archive(private val zip: ZipFile) {
        private val members = HashMap<String, ZipEntry>()
        private var read = 0L
        init {
            val entries = zip.entries()
            var declared = 0L
            var count = 0
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (++count > MAX_ENTRIES) tooLarge()
                if (!validPath(e.name.removeSuffix("/"))) invalid()
                if (!e.isDirectory) {
                    if (e.size < 0 || e.size > MAX_TOTAL_DECLARED || members.put(e.name, e) != null) invalid()
                    declared += e.size
                    if (declared > MAX_TOTAL_DECLARED) tooLarge()
                }
            }
        }
        fun contains(name: String) = members.containsKey(name)
        fun read(name: String, cap: Int): ByteArray {
            val e = members[name] ?: invalid()
            if (e.size !in 0..cap.toLong()) tooLarge()
            return zip.getInputStream(e).use { input ->
                val data = ByteArrayOutputStream(minOf(16_384, e.size.toInt()))
                val buffer = ByteArray(8_192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    read += n
                    if (data.size() + n > cap || read > MAX_READ_BYTES) tooLarge()
                    data.write(buffer, 0, n)
                }
                data.toByteArray()
            }
        }
    }

    private fun validPath(path: String): Boolean =
        path.length in 1..1024 && !path.startsWith('/') && '\\' !in path &&
            path.none { it < ' ' || it == '\u007f' } &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun xml(data: ByteArray, max: Int, visit: (XmlPullParser, Int) -> Unit) =
        visitSafeXml(data, max, ::invalid, ::tooLarge, visit)

    private fun invalid(): Nothing = throw DocumentImportException("This Office document is not a supported, readable DOCX or PPTX package.")
    private fun tooLarge(): Nothing = throw DocumentImportException("This Office document expands beyond the safe import limit. Split it or import a smaller copy.")
}
