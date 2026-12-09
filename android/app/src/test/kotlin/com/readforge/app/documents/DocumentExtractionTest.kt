package com.readforge.app.documents

import com.readforge.app.DocumentImportException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentExtractionTest {
    @get:Rule val work = TemporaryFolder()

    @Test fun utf16PlainTextGetsHeadingTitlesAndPreservesCharacters() {
        val f = work.newFile("lecture.txt")
        f.writeBytes(byteArrayOf(0xff.toByte(), 0xfe.toByte()) +
            "# Lecture 1\r\nKwame and Aïsata.\r\n\r\nChapter II: Graphs\r\nEdges and vertices.".toByteArray(Charsets.UTF_16LE))
        val progress = ArrayList<Pair<Int, Int>>()
        val pages = PageText.read(f) { done, total -> progress.add(done to total) }
        assertEquals(listOf("Lecture 1", "Chapter II: Graphs"), pages.map { it.title })
        assertEquals(listOf("Section 1", "Section 2"), pages.map { it.label })
        assertTrue(pages[0].text.contains("Aïsata"))
        assertEquals(listOf(0 to 1, 1 to 1), progress)
    }

    @Test fun paragraphsAreBoundedAndSurrogatePairsRemainWhole() {
        val chars = "x".repeat(CHUNK_CHARS - 1) + "🚀" + "z".repeat(50)
        val parts = textChunks(chars)
        assertEquals(chars, parts.joinToString(""))
        assertTrue(parts.all { it.length <= CHUNK_CHARS })
        assertFalse(parts.first().last().isHighSurrogate())
        assertFalse(parts.last().first().isLowSurrogate())
    }

    @Test fun invalidAndEmptyTxtReportExplicitErrors() {
        val undecodable = work.newFile("bad.txt").apply { writeBytes(byteArrayOf(0xc3.toByte(), 0x28)) }
        assertTrue(failure { PageText.read(undecodable) { _, _ -> } }.contains("encoding"))
        val empty = work.newFile("blank.txt").apply { writeText("  \n") }
        assertTrue(failure { PageText.read(empty) { _, _ -> } }.contains("no readable text"))
    }

    @Test fun spineIsAuthoritativeAndMarkupIsNotExecutedOrReadAloud() {
        val e = book()
        val progress = ArrayList<Pair<Int, Int>>()
        val pages = EpubText.read(e) { done, total -> progress.add(done to total) }
        assertEquals(listOf("Second & first", "First chapter"), pages.map { it.title })
        assertEquals(listOf("Chapter 1", "Chapter 2"), pages.map { it.label })
        assertTrue(pages[0].text.contains("Observe finite sets."))
        assertFalse(pages[0].text.contains("DO NOT READ"))
        assertTrue(pages[1].text.contains("Kwame's book"))
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
    }

    @Test fun hrefsResolveInsideZipAndRejectExternalOrEscapingPaths() {
        assertEquals("lectures/Week 1.xhtml", EpubText.resolveHref("OPS/book.opf", "../lectures/Week%201.xhtml#part"))
        assertEquals("OPS/book+chapter.xhtml", EpubText.resolveHref("OPS/book.opf", "book+chapter.xhtml"))
        listOf("https://example.invalid/book.xhtml", "//example.invalid/book.xhtml", "../../escape.xhtml",
            "%2e%2e/%2e%2e/escape.xhtml", "book%5cproxy.xhtml", "test.xhtml?tracking=true").forEach { href ->
            failure { EpubText.resolveHref("OPS/book.opf", href) }
        }
    }

    @Test fun declaredXmlDoctypeIsRejectedBeforeChapterExtraction() {
        val docType = "<!DOCTYPE container><container><rootfiles><rootfile full-path=\"OPS/book.opf\"/></rootfiles></container>"
        assertTrue(failure { EpubText.read(book(container = docType)) { _, _ -> } }.contains("unsupported"))
    }

    @Test fun oversizedChapterFailsTheImportRatherThanSilentlyTruncating() {
        val e = book(second = "<html><body><p>" + "x".repeat(3 * 1024 * 1024) + "</p></body></html>")
        assertTrue(failure { EpubText.read(e) { _, _ -> } }.contains("safe import limit"))
    }

    private fun failure(call: () -> Unit): String {
        try {
            call()
        } catch (e: DocumentImportException) {
            return e.message ?: ""
        }
        throw AssertionError("Expected safe import rejection")
    }

    private fun book(
        container: String = """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles><rootfile full-path="OPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles>
          </container>""",
        second: String = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Fallback</title></head>
          <body><h1>Second &amp; first</h1><script>DO NOT READ</script><p hidden>DO NOT READ</p>
          <p>Observe finite sets.</p></body></html>""",
    ): File {
        val file = work.newFile()
        val packageData = """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Graphs &amp; Sets</dc:title></metadata>
              <manifest>
                <item id="first" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
                <item id="second" href="../sections/chapter2.xhtml#start" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="second"/><itemref idref="first"/></spine>
            </package>""".trimIndent()
        val entries = linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to container,
            "OPS/book.opf" to packageData,
            "OPS/chapter1.xhtml" to """<html><body><h1>First chapter</h1><p>Kwame's book</p></body></html>""",
            "sections/chapter2.xhtml" to second,
        )
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return file
    }
}
