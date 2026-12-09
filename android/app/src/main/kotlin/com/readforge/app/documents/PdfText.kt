package com.readforge.app.documents

import android.content.Context
import com.readforge.app.DocumentImportException
import com.readforge.app.ReadPage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.File
import java.io.Writer

internal object PdfText {
    private const val MAX_PDF_PAGES = 900
    private const val MAX_PAGE_CHARS = 100_000
    private const val MAX_PAGE_GLYPHS = 220_000

    fun read(context: Context, file: File, progress: (Int, Int) -> Unit, allowEmpty: Boolean = false): List<ReadPage> {
        val validHeader = file.inputStream().use { input ->
            val header = ByteArray(1024)
            val count = input.read(header)
            count > 4 && String(header, 0, count, Charsets.ISO_8859_1).contains("%PDF-")
        }
        if (!validHeader) throw DocumentImportException("This file does not have a valid PDF header.")
        PDFBoxResourceLoader.init(context)
        val memory = MemoryUsageSetting.setupMixed(16L * 1024 * 1024, 120L * 1024 * 1024)
            .setTempDir(context.cacheDir)
        try {
            PDDocument.load(file, memory).use { pdf ->
                if (!pdf.currentAccessPermission.canExtractContent())
                    throw DocumentImportException("This PDF does not permit text extraction. Import an accessible copy.")
                val count = pdf.numberOfPages
                if (count <= 0) throw DocumentImportException("This PDF has no pages.")
                if (count > MAX_PDF_PAGES)
                    throw DocumentImportException("This PDF exceeds the 900-page import limit. Split it into smaller files.")
                progress(0, count)
                val collector = LimitedPageWriter()
                val pages = Array(count) { "" }
                val extractor = object : PDFTextStripper() {
                    private var glyphs = 0
                    override fun startPage(page: PDPage) {
                        glyphs = 0
                        collector.resetPage()
                        super.startPage(page)
                    }
                    override fun processTextPosition(text: TextPosition) {
                        if (++glyphs > MAX_PAGE_GLYPHS) tooMuchText()
                        super.processTextPosition(text)
                    }
                    override fun endPage(page: PDPage) {
                        super.endPage(page)
                        val n = currentPageNo
                        if (n in 1..count) pages[n - 1] = cleanText(collector.page.toString())
                        progress(n, count)
                    }
                }
                extractor.sortByPosition = true
                extractor.writeText(pdf, collector)
                // Empty-image pages and physically empty pages keep their original positions.
                if (!allowEmpty && pages.all { it.isBlank() }) throw DocumentImportException(
                    "This PDF has no accessible text layer. It may be scanned or image-only. OCR is not available in this version."
                )
                progress(count, count)
                return pages.mapIndexed { i, text ->
                    val label = "Page ${i + 1}"
                    ReadPage(label, text, label)
                }
            }
        } catch (_: InvalidPasswordException) {
            throw DocumentImportException("This PDF is password-protected. Import an unlocked copy you are allowed to read.")
        }
    }

    private class LimitedPageWriter : Writer() {
        var page = StringBuilder()
            private set
        private var total = 0
        fun resetPage() { page = StringBuilder() }
        override fun write(cbuf: CharArray, off: Int, len: Int) {
            if (page.length + len > MAX_PAGE_CHARS || total + len > MAX_DOCUMENT_CHARS) tooMuchText()
            total += len
            page.append(cbuf, off, len)
        }
        override fun flush() {}
        override fun close() {}
    }
}
