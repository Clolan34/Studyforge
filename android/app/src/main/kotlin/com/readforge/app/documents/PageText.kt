package com.readforge.app.documents

import com.readforge.app.DocumentImportException
import com.readforge.app.ReadPage
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal const val MAX_DOCUMENT_CHARS = 3_000_000
internal const val MAX_READING_UNITS = 1_200
internal const val CHUNK_CHARS = 10_000

internal fun tooMuchText(): Nothing = throw DocumentImportException(
    "This document contains too much text for an offline import. Split it into smaller files and try again."
)

internal fun cleanText(text: String): String = text
    .replace("\r\n", "\n").replace('\r', '\n')
    .filter { it == '\n' || it == '\t' || (it >= ' ' && it != '\u007f') }
    .trim()

internal fun cleanTitle(text: String, fallback: String): String {
    val compact = text.replace(Regex("\\s+"), " ").trim()
    val title = compact.take(180).dropLastWhile(Char::isHighSurrogate).trim()
    return title.ifBlank { fallback }
}

internal fun textChunks(text: String): List<String> {
    val answer = ArrayList<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(text.length, start + CHUNK_CHARS)
        if (end < text.length) {
            val minimum = start + CHUNK_CHARS * 3 / 5
            val paragraph = text.lastIndexOf("\n\n", end - 1).takeIf { it >= minimum }
            val line = text.lastIndexOf('\n', end - 1).takeIf { it >= minimum }
            val space = text.lastIndexOf(' ', end - 1).takeIf { it >= minimum }
            end = paragraph ?: line ?: space ?: end
            if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        }
        val part = text.substring(start, end).trim()
        if (part.isNotBlank()) answer.add(part)
        start = end
    }
    return answer
}

internal object PageText {
    private val heading = Regex(
        """(?m)^[ \t]*(?:#{1,4}[ \t]+[^\n]{1,150}|(?:chapter|lecture|lesson|unit|part)[ \t]+(?:\d+|[IVXLCDM]{1,9})(?:[ \t.:—-]+[^\n]{1,135})?)[ \t]*$""",
        RegexOption.IGNORE_CASE,
    )

    fun read(file: File, progress: (Int, Int) -> Unit): List<ReadPage> {
        progress(0, 1)
        val text = try {
            file.inputStream().buffered().use { input ->
                input.mark(3)
                val a = input.read()
                val b = input.read()
                val c = input.read()
                input.reset()
                val charset = when {
                    a == 0xef && b == 0xbb && c == 0xbf -> Charsets.UTF_8.also { repeat(3) { input.read() } }
                    a == 0xff && b == 0xfe -> Charsets.UTF_16LE.also { repeat(2) { input.read() } }
                    a == 0xfe && b == 0xff -> Charsets.UTF_16BE.also { repeat(2) { input.read() } }
                    else -> Charsets.UTF_8
                }
                val decoder = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                val body = StringBuilder()
                InputStreamReader(input, decoder).use { reader ->
                    val chunk = CharArray(8192)
                    while (true) {
                        val count = reader.read(chunk)
                        if (count < 0) break
                        if (body.length + count > MAX_DOCUMENT_CHARS) tooMuchText()
                        if ((0 until count).any { chunk[it] == '\u0000' })
                            throw DocumentImportException("This does not look like a plain-text file. Save it as UTF-8 text and try again.")
                        body.append(chunk, 0, count)
                    }
                }
                cleanText(body.toString())
            }
        } catch (_: CharacterCodingException) {
            throw DocumentImportException("This TXT file uses an unsupported encoding. Save a UTF-8 copy and try again.")
        }
        if (text.isBlank()) throw DocumentImportException("This TXT file contains no readable text.")
        val headings = heading.findAll(text).take(MAX_READING_UNITS + 1).toList()
        if (headings.size > MAX_READING_UNITS) tooMuchText()
        val boundaries = (listOf(0) + headings.map { it.range.first }).distinct()
        val titles = headings.associateBy({ it.range.first }, { it.value.trim().trimStart('#').trim() })
        val pages = ArrayList<ReadPage>()
        for ((index, start) in boundaries.withIndex()) {
            val end = boundaries.getOrNull(index + 1) ?: text.length
            val parts = textChunks(text.substring(start, end))
            for ((part, body) in parts.withIndex()) {
                val label = "Section ${pages.size + 1}"
                val name = titles[start]?.let { cleanTitle(it, label) } ?: label
                pages.add(ReadPage(if (part == 0 || name == label) name else "$name · Part ${part + 1}", body, label))
                if (pages.size > MAX_READING_UNITS) tooMuchText()
            }
        }
        progress(1, 1)
        return pages
    }
}
