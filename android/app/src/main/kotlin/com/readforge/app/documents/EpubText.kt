package com.readforge.app.documents

import com.readforge.app.DocumentImportException
import com.readforge.app.ReadPage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

internal object EpubText {
    private const val MAX_ARCHIVE_ENTRIES = 2500
    private const val MAX_UNPACKED_BYTES = 120L * 1024 * 1024
    private const val MAX_SELECTED_BYTES = 36L * 1024 * 1024
    private const val MAX_XML_BYTES = 1 * 1024 * 1024
    private const val MAX_CHAPTER_BYTES = 3 * 1024 * 1024
    private const val MAX_CHAPTERS = 800

    private data class Member(val href: String, val mime: String)
    private data class Package(val manifest: Map<String, Member>, val spine: List<String>)

    fun read(file: File, progress: (Int, Int) -> Unit): List<ReadPage> {
        try {
            ZipFile(file).use { zip ->
                val index = index(zip)
                val container = index["META-INF/container.xml"] ?: invalid()
                val budget = ReadBudget()
                index["mimetype"]?.let { entry ->
                    val type = memberBytes(zip, entry, 128, budget).toString(Charsets.US_ASCII).trim()
                    if (type != "application/epub+zip") invalid()
                }
                val opfName = rootFile(memberBytes(zip, container, MAX_XML_BYTES, budget))
                val opfEntry = index[opfName] ?: invalid()
                val packageData = parsePackage(memberBytes(zip, opfEntry, MAX_XML_BYTES, budget))
                val ordered = packageData.spine.mapNotNull { ref ->
                    val member = packageData.manifest[ref] ?: invalid()
                    if (member.mime != "application/xhtml+xml" && member.mime != "text/html") null
                    else {
                        val chapterFile = resolveHref(opfName, member.href)
                        index[chapterFile] ?: invalid()
                    }
                }
                if (ordered.isEmpty()) throw DocumentImportException("This EPUB has no readable text chapters. Image OCR is not available.")
                val pages = ArrayList<ReadPage>()
                var totalChars = 0
                progress(0, ordered.size)
                for ((indexInBook, entry) in ordered.withIndex()) {
                    val number = indexInBook + 1
                    val markup = memberBytes(zip, entry, MAX_CHAPTER_BYTES, budget)
                    val (title, text) = chapterText(markup, "Chapter $number")
                    totalChars += text.length
                    if (totalChars > MAX_DOCUMENT_CHARS) tooMuchText()
                    val parts = textChunks(text)
                    for ((part, textPart) in parts.withIndex()) {
                        val label = if (parts.size == 1) "Chapter $number" else "Chapter $number · Part ${part + 1}"
                        val name = if (part == 0) title else "$title · Part ${part + 1}"
                        pages.add(ReadPage(name, textPart, label))
                        if (pages.size > MAX_READING_UNITS) tooMuchText()
                    }
                    progress(number, ordered.size)
                }
                if (pages.isEmpty()) throw DocumentImportException(
                    "This EPUB has no accessible text. Image-only or DRM-protected books are not supported."
                )
                return pages
            }
        } catch (_: XmlPullParserException) {
            invalid()
        }
    }

    private fun index(zip: ZipFile): Map<String, ZipEntry> {
        val result = HashMap<String, ZipEntry>()
        val entries = zip.entries()
        var declaredSize = 0L
        var count = 0
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (++count > MAX_ARCHIVE_ENTRIES) tooLarge()
            val check = entry.name.removeSuffix("/")
            if (!isPath(check)) invalid()
            if (entry.isDirectory) continue
            if (result.put(entry.name, entry) != null) invalid()
            if (entry.size < 0 || entry.size > MAX_UNPACKED_BYTES) tooLarge()
            declaredSize += entry.size
            if (declaredSize > MAX_UNPACKED_BYTES) tooLarge()
        }
        return result
    }

    private class ReadBudget(var used: Long = 0L)

    private fun memberBytes(zip: ZipFile, entry: ZipEntry, cap: Int, budget: ReadBudget): ByteArray {
        if (entry.size !in 0..cap.toLong()) tooLarge()
        if (entry.size > 2_000_000 && entry.compressedSize > 0 && entry.size / entry.compressedSize > 200)
            tooLarge()
        return zip.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream(minOf(entry.size.toInt(), 16_384))
            val chunk = ByteArray(8192)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                budget.used += read
                if (out.size() + read > cap || budget.used > MAX_SELECTED_BYTES) tooLarge()
                out.write(chunk, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun rootFile(data: ByteArray): String {
        var first: String? = null
        var preferred: String? = null
        xml(data) { parser, type ->
            if (type == XmlPullParser.START_TAG && parser.name == "rootfile") {
                val path = parser.getAttributeValue(null, "full-path")?.takeIf(::isPath) ?: invalid()
                if (first == null) first = path
                if (preferred == null && parser.getAttributeValue(null, "media-type") == "application/oebps-package+xml")
                    preferred = path
            }
        }
        return preferred ?: first ?: invalid()
    }

    private fun parsePackage(data: ByteArray): Package {
        val manifest = LinkedHashMap<String, Member>()
        val spine = ArrayList<String>()
        var manifestDepth = -1
        var spineDepth = -1
        xml(data) { parser, type ->
            if (type == XmlPullParser.START_TAG) when (parser.name) {
                "manifest" -> manifestDepth = parser.depth
                "spine" -> spineDepth = parser.depth
                "item" -> if (manifestDepth > 0 && parser.depth == manifestDepth + 1) {
                    val id = parser.getAttributeValue(null, "id")?.takeIf { it.length in 1..256 } ?: invalid()
                    val href = parser.getAttributeValue(null, "href")?.takeIf { it.length in 1..1024 } ?: invalid()
                    val mime = parser.getAttributeValue(null, "media-type") ?: invalid()
                    if (manifest.put(id, Member(href, mime)) != null) invalid()
                    if (manifest.size > MAX_ARCHIVE_ENTRIES) tooLarge()
                }
                "itemref" -> if (spineDepth > 0 && parser.depth == spineDepth + 1) {
                    val id = parser.getAttributeValue(null, "idref")?.takeIf { it.length in 1..256 } ?: invalid()
                    spine.add(id)
                    if (spine.size > MAX_CHAPTERS) tooLarge()
                }
            } else if (type == XmlPullParser.END_TAG) {
                if (parser.name == "manifest" && parser.depth == manifestDepth) manifestDepth = -1
                if (parser.name == "spine" && parser.depth == spineDepth) spineDepth = -1
            }
        }
        if (manifest.isEmpty() || spine.isEmpty()) invalid()
        return Package(manifest, spine)
    }

    private fun xml(data: ByteArray, visit: (XmlPullParser, Int) -> Unit) =
        visitSafeXml(data, 80_000, ::invalid, ::tooLarge, visit)

    internal fun resolveHref(packagePath: String, href: String): String {
        if (!isPath(packagePath) || href.length !in 1..1024 || '\\' in href) invalid()
        val parsed = try { URI(href.replace(" ", "%20")) } catch (_: Exception) { invalid() }
        val path = parsed.path ?: invalid()
        if (parsed.isAbsolute || parsed.rawAuthority != null || parsed.rawQuery != null ||
            path.startsWith('/') || '\\' in path || path.any { it < ' ' || it == '\u007f' }) invalid()
        val segments = packagePath.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }.toMutableList()
        for (segment in path.split('/')) {
            when (segment) {
                "" -> invalid()
                "." -> Unit
                ".." -> if (segments.isEmpty()) invalid() else segments.removeAt(segments.lastIndex)
                else -> segments.add(segment)
            }
        }
        return segments.joinToString("/").takeIf(::isPath) ?: invalid()
    }

    private fun isPath(path: String): Boolean =
        path.length in 1..1024 && !path.startsWith('/') && !path.contains('\\') &&
            path.none { it < ' ' || it == '\u007f' } &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun chapterText(markup: ByteArray, fallback: String): Pair<String, String> {
        if (markup.isEmpty()) return fallback to ""
        val doc = Jsoup.parse(ByteArrayInputStream(markup), null, "")
        val body = doc.body()
        // Parsing only: Jsoup has no browser/webview, and no network fetch is invoked.
        body.select("script, style, svg, math annotation, iframe, object, embed, audio, video, noscript, [hidden], [aria-hidden=true]").remove()
        val name = body.selectFirst("h1,h2,h3,h4")?.text()?.takeIf { it.isNotBlank() } ?: doc.title()
        val text = StringBuilder()
        fun boundary() { if (text.isNotEmpty() && text.last() != '\n') text.append('\n') }
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (depth > 100) tooLarge()
                when (node) {
                    is TextNode -> {
                        text.append(node.wholeText)
                        if (text.length > MAX_DOCUMENT_CHARS) tooMuchText()
                    }
                    is Element -> if (node.tag().isBlock || node.normalName() == "br") boundary()
                }
            }
            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.tag().isBlock) boundary()
                else if (node is Element && node.normalName() in setOf("td", "th")) text.append(' ')
            }
        }, body)
        return cleanTitle(name, fallback) to cleanText(text.toString().replace(Regex("[ \\t]+(?=\\r?\\n)"), ""))
    }

    private fun invalid(): Nothing = throw DocumentImportException("This EPUB is damaged, unsupported or DRM-protected.")
    private fun tooLarge(): Nothing = throw DocumentImportException("This EPUB expands beyond the safe import limit. Split it or import a smaller copy.")
}
