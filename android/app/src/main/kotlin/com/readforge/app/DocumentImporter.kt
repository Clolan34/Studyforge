package com.readforge.app

import android.content.Context
import com.readforge.app.documents.EpubText
import com.readforge.app.documents.PageText
import com.readforge.app.documents.LocalOcr
import com.readforge.app.documents.OfficeText
import com.readforge.app.documents.PdfText
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CancellationException

/** A reading unit; PDF units deliberately retain original physical page numbers. */
data class ReadPage(val title: String, val text: String, val label: String)

class DocumentImportException(message: String) : IOException(message)

/**
 * Local-only extraction. Call on a worker thread using a private, complete copy
 * made by the SAF importer. This never modifies its original input.
 */
class DocumentImporter(context: Context, private val enableOcr: Boolean = true) {
    private val app = context.applicationContext

    fun extract(file: File, kind: String): List<ReadPage> = extract(file, kind) { _, _ -> }

    fun extract(file: File, kind: String, onProgress: (done: Int, total: Int) -> Unit): List<ReadPage> {
        if (!file.isFile || !file.canRead() || file.length() <= 0) throw DocumentImportException("This file is empty or could not be read.")
        if (file.length() > MAX_FILE_BYTES) throw DocumentImportException("This file is larger than the 50 MB import limit.")
        val supported = kind.trim().lowercase(Locale.ROOT).removePrefix(".")
        try {
            return when (supported) {
                "pdf", "application/pdf" -> {
                    if (!enableOcr) PdfText.read(app, file, onProgress)
                    else {
                        val pages = PdfText.read(app, file, { done, total -> onProgress((done * 60) / total.coerceAtLeast(1), 100) }, allowEmpty = true)
                        LocalOcr.missingPdfPages(file, pages, onProgress)
                    }
                }
                "txt", "text/plain" -> PageText.read(file, onProgress)
                "epub", "application/epub+zip" -> EpubText.read(file, onProgress)
                "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
                    OfficeText.read(file, "docx", onProgress)
                "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation" ->
                    OfficeText.read(file, "pptx", onProgress)
                "jpg", "jpeg", "png", "webp", "image/jpeg", "image/png", "image/webp" ->
                    if (enableOcr) LocalOcr.image(file, onProgress)
                    else throw DocumentImportException("Image OCR is not available in this version.")
                else -> throw DocumentImportException("Choose a PDF, TXT, EPUB, DOCX, PPTX, JPEG, PNG or WebP.")
            }
        } catch (e: DocumentImportException) {
            throw e
        } catch (_: IOException) {
            throw DocumentImportException("The document could not be read. Check that it opens in another reader and try again.")
        } catch (_: IllegalArgumentException) {
            throw DocumentImportException("This document has an unsupported or damaged structure.")
        } catch (e: IllegalStateException) {
            if (e is CancellationException) throw e
            throw DocumentImportException("This document has an unsupported or damaged structure.")
        }
    }

    /** Content-based ID. File names and provider URIs are intentionally not used. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_FILE_BYTES) throw DocumentImportException("This file is larger than the 50 MB import limit.")
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
    }

    companion object { const val MAX_FILE_BYTES = 50L * 1024L * 1024L }
}
