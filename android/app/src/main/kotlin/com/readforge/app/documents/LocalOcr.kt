package com.readforge.app.documents

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.readforge.app.DocumentImportException
import com.readforge.app.ReadPage
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Bundled Latin-script OCR. Never accesses a network, provider URL, or WebView. */
internal object LocalOcr {
    private const val OCR_SCAN_PAGES = 12
    private const val IMAGE_MAX_EDGE = 2200
    private const val PDF_MAX_EDGE = 1850
    private const val IMAGE_SCAN_TIMEOUT_MS = 18_000L
    private const val PDF_SCAN_BUDGET_MS = 55_000L
    private val inlineExecutor = Executor { it.run() }

    fun image(file: File, progress: (Int, Int) -> Unit): List<ReadPage> {
        ensureWorker()
        progress(0, 1)
        val bitmap = decodeImage(file)
        val recognizer = try { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
        catch (_: RuntimeException) {
            bitmap.recycle()
            throw DocumentImportException("On-device text recognition is unavailable on this device.")
        }
        val text = try { recognize(recognizer, bitmap, IMAGE_SCAN_TIMEOUT_MS) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            throw DocumentImportException("The image could not be scanned on this device. Try a clear, well-lit Latin-script image.")
        } finally { recognizer.close() }
        if (text.isBlank()) throw DocumentImportException("No readable Latin-script text was found in this image.")
        progress(1, 1)
        val parts = textChunks(text)
        return parts.mapIndexed { i, body ->
            val name = if (parts.size == 1) "Recognized image text" else "Image text · Part ${i + 1}"
            ReadPage(name, body, name)
        }
    }

    fun missingPdfPages(file: File, pages: List<ReadPage>, progress: (Int, Int) -> Unit): List<ReadPage> {
        val missing = pages.indices.filter { pages[it].text.isBlank() }.take(OCR_SCAN_PAGES)
        if (missing.isEmpty()) { progress(100, 100); return pages }
        ensureWorker()
        val output = pages.toMutableList()
        try {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try { PdfRenderer(descriptor) }
            catch (e: Exception) { runCatching { descriptor.close() }; throw e }
            renderer.use { pdf ->
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val stopAt = SystemClock.elapsedRealtime() + PDF_SCAN_BUDGET_MS
                    var totalChars = pages.sumOf { it.text.length }
                    for ((tested, index) in missing.withIndex()) {
                        val available = stopAt - SystemClock.elapsedRealtime()
                        if (available <= 0) break
                        if (index !in 0 until pdf.pageCount) continue
                        val bitmap = pdf.openPage(index).use(::renderPage)
                        val text = recognize(recognizer, bitmap, minOf(available, 13_000L))
                        totalChars += text.length
                        if (totalChars > MAX_DOCUMENT_CHARS) tooMuchText()
                        if (text.isNotBlank()) output[index] = output[index].copy(text = text)
                        progress(60 + ((tested + 1) * 40 / missing.size), 100)
                    }
                } finally { recognizer.close() }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: DocumentImportException) { throw e }
        catch (_: Exception) {
            // An unreadable page or unavailable OCR service is not synthetic text, and
            // must not discard supported pages already extracted from a mixed PDF.
        }
        if (output.all { it.text.isBlank() }) throw DocumentImportException(
            "This PDF has no readable text layer, and local OCR found no text in the first 12 scanned pages. Try a clearer or smaller Latin-script scan."
        )
        progress(100, 100)
        return output
    }

    private fun ensureWorker() {
        if (Looper.myLooper() == Looper.getMainLooper())
            throw DocumentImportException("Text recognition needs a background import. Please reopen the file from the library.")
    }

    private fun decodeImage(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth !in 1..20_000 || bounds.outHeight !in 1..20_000 ||
            bounds.outMimeType !in setOf("image/jpeg", "image/png", "image/webp"))
            throw DocumentImportException("Choose a readable JPEG, PNG or WebP image under 20,000 pixels per side.")
        var sample = 1
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        while ((largest + sample - 1) / sample > IMAGE_MAX_EDGE) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: throw DocumentImportException("This image could not be decoded.")
        val code = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (code) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        }
        if (matrix.isIdentity) return bitmap
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        } catch (e: RuntimeException) {
            bitmap.recycle()
            throw e
        }
    }

    private fun renderPage(page: PdfRenderer.Page): Bitmap {
        val largest = maxOf(page.width, page.height)
        if (largest <= 0) throw IOException("Invalid scanned page")
        val scale = minOf(3.0, PDF_MAX_EDGE.toDouble() / largest)
        val width = (page.width * scale).roundToInt().coerceIn(1, PDF_MAX_EDGE)
        val height = (page.height * scale).roundToInt().coerceIn(1, PDF_MAX_EDGE)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        } catch (e: RuntimeException) {
            bitmap.recycle()
            throw e
        }
        return bitmap
    }

    private fun recognize(recognizer: TextRecognizer, bitmap: Bitmap, budgetMs: Long): String {
        val task = try { recognizer.process(InputImage.fromBitmap(bitmap, 0)) }
        catch (e: RuntimeException) { bitmap.recycle(); throw e }
        // Tying lifetime to completion also covers a task that outlives our wait.
        task.addOnCompleteListener(inlineExecutor) { bitmap.recycle() }
        return try {
            val text = Tasks.await(task, budgetMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS).text
            if (text.length > MAX_DOCUMENT_CHARS) tooMuchText()
            cleanText(text)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException("Text recognition interrupted")
        }
    }
}
