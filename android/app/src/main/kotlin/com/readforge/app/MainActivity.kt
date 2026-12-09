package com.readforge.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.readforge.app.narration.NarrationBridge
import com.readforge.app.live.LiveAudioBridge
import com.readforge.app.ai.AiAudioBridge
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private object ReaderState {
    @Volatile private var instance: LibraryStore? = null
    fun store(context: Context): LibraryStore = instance ?: synchronized(this) {
        instance ?: LibraryStore(context.applicationContext).also { instance = it }
    }
}
private class ReaderError(val code: String, msg: String) : IOException(msg)

class MainActivity : FlutterActivity() {
    private var libraryChannel: MethodChannel? = null
    private var narration: NarrationBridge? = null
    private var credentials: CredentialsBridge? = null
    private var liveAudio: LiveAudioBridge? = null
    private var aiAudio: AiAudioBridge? = null
    private var study: StudyStore? = null
    private var pendingImport: MethodChannel.Result? = null
    private val importing = AtomicBoolean()
    private val storageIo = Executors.newSingleThreadExecutor()
    private val importIo = Executors.newSingleThreadExecutor()
    private val store by lazy { ReaderState.store(applicationContext) }
    private val originals by lazy { File(filesDir, "originals").apply { mkdirs() } }

    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        val messenger = engine.dartExecutor.binaryMessenger
        libraryChannel = MethodChannel(messenger, "readforge/library").also {
            it.setMethodCallHandler(::onLibraryCall)
        }
        if(BuildConfig.READFORGE_EDITION >= 2) credentials=CredentialsBridge(applicationContext,messenger)
        if(BuildConfig.READFORGE_EDITION >= 3) {
            liveAudio=LiveAudioBridge(this,messenger)
            aiAudio=AiAudioBridge(this,messenger)
        }
        if(BuildConfig.READFORGE_EDITION >= 2) study=StudyStore(applicationContext).also { it.register(messenger) }
        // Capture the process-wide store, not the Activity, in service callbacks.
        val localStore = store
        narration = NarrationBridge(this, messenger,
            pageProvider = { id, index -> localStore.page(id, index)?.get("text") as? String },
            progressSink = { id, page, sentence -> localStore.setProgress(id, page, sentence) })
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        libraryChannel?.setMethodCallHandler(null)
        libraryChannel = null
        narration?.dispose()
        narration = null
        credentials?.dispose(); credentials=null
        liveAudio?.dispose(); liveAudio=null
        aiAudio?.dispose(); aiAudio=null
        study?.dispose(); study=null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onDestroy() {
        pendingImport?.success(null)
        pendingImport = null
        storageIo.shutdown()
        importIo.shutdown()
        super.onDestroy()
    }

    private fun onLibraryCall(call: MethodCall, reply: MethodChannel.Result) {
        if (call.method == "importBook") {
            beginPick(reply)
            return
        }
        val methods = setOf("list", "page", "contents", "search", "setProgress", "rename",
            "setFavorite", "delete", "marks", "addMark", "removeMark", "preferences", "savePreferences",
            "folders", "createFolder", "moveToFolder", "deleteFolder")
        if (call.method !in methods) { reply.notImplemented(); return }
        try {
            storageIo.execute {
                runCatching { process(call) }.fold(
                    onSuccess = { value -> runOnUiThread { reply.success(value) } },
                    onFailure = { error -> runOnUiThread { report(reply, error) } }
                )
            }
        } catch (e: RuntimeException) { report(reply,e) }
    }
    private fun process(call: MethodCall): Any? {
        fun id() = call.argument<String>("id")?.takeIf { it.matches(BOOK_ID) }
            ?: throw ReaderError("invalid-book","This document could not be identified.")
        fun n(name: String) = call.argument<Number>(name)?.toInt() ?: 0
        fun s(name: String) = call.argument<String>(name).orEmpty()
        return when (call.method) {
            "list" -> store.list()
            "page" -> store.page(id(),n("index")) ?: throw ReaderError("missing-page","This page is no longer available.")
            "contents" -> store.contents(id())
            "search" -> s("query").trim().take(160).let { if (it.isBlank()) emptyList<Any>() else store.search(id(),it) }
            "setProgress" -> { store.setProgress(id(),n("page"),n("sentence")); null }
            "rename" -> {
                val title = cleanTitle(s("title"))
                if(title.isEmpty()) throw ReaderError("empty-title","Enter a document name.")
                store.rename(id(),title); null
            }
            "setFavorite" -> { store.setFavorite(id(),call.argument<Boolean>("enabled") == true); null }
            "delete" -> {
                store.delete(id())?.takeIf { it.matches(STORED_NAME) }?.let { File(originals,it).delete() }
                null
            }
            "marks" -> store.marks(id())
            "addMark" -> { store.addMark(id(),n("page"),n("sentence"),s("note").take(4_000)); null }
            "removeMark" -> { store.removeMark(id(),call.argument<Number>("mark")?.toLong() ?: -1L); null }
            "folders" -> store.folders()
            "createFolder" -> {
                val label=cleanTitle(s("name")).take(64)
                if(label.isEmpty())throw ReaderError("empty-folder","Enter a folder name.")
                store.createFolder(label)
            }
            "moveToFolder" -> { store.moveToFolder(id(),call.argument<Number>("folderId")?.toLong()); null }
            "deleteFolder" -> { store.deleteFolder(call.argument<Number>("folderId")?.toLong() ?: -1L); null }
            "preferences" -> getSharedPreferences("readforge-preferences",Context.MODE_PRIVATE).let {
                mapOf("theme" to it.getString("theme","system"), "reduceMotion" to it.getBoolean("reduceMotion",false),
                    "onboarded" to it.getBoolean("onboarded",false))
            }
            "savePreferences" -> {
                val theme = s("theme").takeIf { it in listOf("system","light","dark") } ?: "system"
                getSharedPreferences("readforge-preferences",Context.MODE_PRIVATE).edit().apply {
                    putString("theme",theme); putBoolean("reduceMotion",call.argument<Boolean>("reduceMotion") == true)
                    putBoolean("onboarded",call.argument<Boolean>("onboarded") == true)
                }.apply()
                null
            }
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun beginPick(reply: MethodChannel.Result) {
        if (pendingImport != null || importing.get()) {
            reply.error("busy","An import is already in progress.",null); return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            val base=arrayOf("application/pdf","text/plain","application/epub+zip","application/octet-stream")
            putExtra(Intent.EXTRA_MIME_TYPES,if(BuildConfig.READFORGE_EDITION<2) base else base+arrayOf(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "image/jpeg","image/png","image/webp"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        pendingImport = reply
        try { startActivityForResult(intent, IMPORT_REQUEST) }
        catch (e: RuntimeException) {
            pendingImport = null
            reply.error("picker-unavailable","Android could not open the document picker.",null)
        }
    }
    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        liveAudio?.onRequestPermissionsResult(requestCode,grantResults)
    }
    @Deprecated("Android system document picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (aiAudio?.onActivityResult(requestCode,resultCode,data)==true) return
        if (requestCode != IMPORT_REQUEST) return
        val reply = pendingImport ?: return
        pendingImport = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) { reply.success(null); return }
        if (uri.scheme != "content") { reply.error("unsupported-source","Select a document from Android Files.",null); return }
        importing.set(true)
        try {
            importIo.execute {
                runCatching { importDocument(uri) }.fold(
                    onSuccess = { value -> runOnUiThread { reply.success(value) } },
                    onFailure = { error -> runOnUiThread { report(reply,error) } }
                )
                importing.set(false)
            }
        } catch (e: RuntimeException) { importing.set(false); report(reply,e) }
    }
    private fun importDocument(uri: Uri): Map<String, Any?> {
        var name = ""
        var claimedSize: Long? = null
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if(nameColumn>=0) name=cursor.getString(nameColumn).orEmpty()
                val sizeColumn=cursor.getColumnIndex(OpenableColumns.SIZE)
                if(sizeColumn>=0 && !cursor.isNull(sizeColumn)) claimedSize=cursor.getLong(sizeColumn)
            }
        }
        if ((claimedSize ?: 0)>MAX_BYTES) throw ReaderError("too-large","This file is bigger than 50 MB.")
        val suffix=name.substringAfterLast('.',"").lowercase(Locale.ROOT)
        val supported=if(BuildConfig.READFORGE_EDITION<2) BASE_KINDS else BASE_KINDS+EXTRA_KINDS
        val formatHint=if(BuildConfig.READFORGE_EDITION<2) "Choose a PDF, EPUB or TXT document." else "Choose a PDF, EPUB, TXT, DOCX, PPTX, JPG, PNG or WebP file."
        val kind=when {
            suffix in supported -> suffix
            suffix.isNotEmpty() -> throw ReaderError("unsupported",formatHint)
            else -> when(contentResolver.getType(uri)?.lowercase(Locale.ROOT)) {
                "application/pdf" -> "pdf"; "application/epub+zip" -> "epub"; "text/plain" -> "txt"
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
                "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"
                else -> throw ReaderError("unsupported",formatHint)
            }
        }
        if(kind !in supported) throw ReaderError("unsupported",formatHint)
        val id=UUID.randomUUID().toString()
        val file=File(originals,"$id.$kind")
        var retained=false
        try {
            val digest=MessageDigest.getInstance("SHA-256")
            var bytes=0L
            val source=contentResolver.openInputStream(uri) ?: throw ReaderError("unreadable","Android could not read this document.")
            source.use { input -> file.outputStream().buffered().use { output ->
                val buffer=ByteArray(64*1024)
                while(true) {
                    val count=input.read(buffer)
                    if(count<0)break
                    if(count==0)continue
                    bytes+=count
                    if(bytes>MAX_BYTES)throw ReaderError("too-large","This file is bigger than 50 MB.")
                    digest.update(buffer,0,count)
                    output.write(buffer,0,count)
                }
            } }
            if(bytes==0L)throw ReaderError("empty","The selected document is empty.")
            val sha=digest.digest().joinToString(""){ "%02x".format(it) }
            store.duplicate(sha)?.let { return it + ("duplicate" to true) }
            val pages=DocumentImporter(applicationContext, enableOcr=BuildConfig.READFORGE_EDITION >= 2).extract(file,kind)
            if(pages.isEmpty() || pages.none { it.text.isNotBlank() }) throw ReaderError("no-text","No readable text was found.")
            val title=cleanTitle(name.substringBeforeLast('.',name)).ifEmpty { "Untitled document" }
            val record=store.insert(id,title,kind,file.name,bytes,sha,pages)
            retained=(record["id"]==id)
            return record
        } finally { if(!retained) file.delete() }
    }
    private fun report(result: MethodChannel.Result, error: Throwable) {
        when (error) {
            is ReaderError -> result.error(error.code,error.message,null)
            is DocumentImportException -> result.error("document",error.message ?: "This document could not be read.",null)
            is SecurityException -> result.error("access","Android denied access to the file.",null)
            else -> result.error("storage","ReadForge could not finish this action. Check local storage and try again.",null)
        }
    }
    private fun cleanTitle(value: String) = value.replace(Regex("[\\p{Cntrl}]")," ").trim().take(180)
    companion object {
        private const val IMPORT_REQUEST=4073
        private const val MAX_BYTES=50L*1024*1024
        private val BASE_KINDS=setOf("pdf","txt","epub")
        private val EXTRA_KINDS=setOf("docx","pptx","jpg","jpeg","png","webp")
        private val BOOK_ID=Regex("[a-f0-9-]{36}")
        private val STORED_NAME=Regex("[a-f0-9-]{36}\\.(?:pdf|txt|epub|docx|pptx|jpg|jpeg|png|webp)")
    }
}
