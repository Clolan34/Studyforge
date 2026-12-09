package com.readforge.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import java.text.Normalizer
import java.util.Locale

/** Offline, app-private library. Call its synchronous methods off Android's main thread. */
class LibraryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "readforge-library.db", null, 1) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE folders (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                search_name TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE documents (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                search_title TEXT NOT NULL,
                kind TEXT NOT NULL,
                filename TEXT NOT NULL UNIQUE,
                size INTEGER NOT NULL CHECK (size >= 0),
                sha256 TEXT NOT NULL UNIQUE,
                page_count INTEGER NOT NULL CHECK (page_count > 0),
                current_page INTEGER NOT NULL DEFAULT 0 CHECK (current_page >= 0),
                current_sentence INTEGER NOT NULL DEFAULT 0 CHECK (current_sentence >= 0),
                favorite INTEGER NOT NULL DEFAULT 0 CHECK (favorite IN (0, 1)),
                folder_id INTEGER REFERENCES folders(id) ON DELETE SET NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE pages (
                document_id TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                page_index INTEGER NOT NULL CHECK (page_index >= 0),
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                label TEXT NOT NULL,
                search_title TEXT NOT NULL,
                search_body TEXT NOT NULL,
                PRIMARY KEY (document_id, page_index)
            ) WITHOUT ROWID
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE marks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                document_id TEXT NOT NULL,
                page_index INTEGER NOT NULL,
                sentence INTEGER NOT NULL CHECK (sentence >= 0),
                note TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                UNIQUE (document_id, page_index, sentence, note),
                FOREIGN KEY (document_id, page_index) REFERENCES pages(document_id, page_index) ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX documents_updated ON documents(updated_at DESC)")
        db.execSQL("CREATE INDEX documents_folder ON documents(folder_id)")
        db.execSQL("CREATE INDEX marks_order ON marks(document_id, page_index, sentence, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion != newVersion) throw SQLiteException("No library migration from $oldVersion to $newVersion")
    }

    fun list(): List<Map<String, Any?>> =
        readableDatabase.rawQuery(
            "$documentQuery ORDER BY d.updated_at DESC, d.id",
            null,
        ).rows { document(this) }

    fun duplicate(sha256: String): Map<String, Any?>? =
        findDocument(readableDatabase, "d.sha256 = ?", listOf(sha256.trim().lowercase(Locale.ROOT)))

    /**
     * Persist metadata and all pages as one transaction. A duplicate hash returns its existing
     * canonical entry. The caller owns staging and may discard a new staged file when IDs differ.
     */
    fun insert(
        id: String,
        title: String,
        kind: String,
        filename: String,
        size: Long,
        sha256: String,
        pages: List<ReadPage>,
    ): Map<String, Any?> {
        require(id.isNotBlank() && id.length <= 128 && '\u0000' !in id) { "Invalid document identifier" }
        require(privateFilename(filename)) { "Expected a private filename, not a path" }
        require(size >= 0) { "Invalid file size" }
        require(pages.isNotEmpty()) { "A document must contain at least one page" }
        val digest = sha256.trim().lowercase(Locale.ROOT)
        require(digest.matches(shaPattern)) { "Expected a SHA-256 digest" }
        val safeTitle = cleanLabel(title, 220).ifBlank { "Untitled document" }
        val safeKind = cleanLabel(kind, 30).lowercase(Locale.ROOT).ifBlank { "unknown" }
        return writableDatabase.atomic {
            findDocument(this, "d.sha256 = ?", listOf(digest))?.let { return@atomic it }
            val values = ContentValues().apply {
                put("id", id)
                put("title", safeTitle)
                put("search_title", fold(safeTitle))
                put("kind", safeKind)
                put("filename", filename)
                put("size", size)
                put("sha256", digest)
                put("page_count", pages.size)
                put("updated_at", System.currentTimeMillis())
            }
            insertOrThrow("documents", null, values)
            compileStatement(
                """INSERT INTO pages(document_id,page_index,title,body,label,search_title,search_body)
                   VALUES(?,?,?,?,?,?,?)""".trimIndent(),
            ).use { statement ->
                pages.forEachIndexed { index, page ->
                    val label = cleanLabel(page.label, 150).ifBlank { "Page ${index + 1}" }
                    val pageTitle = cleanLabel(page.title, 220).ifBlank { label }
                    val body = page.text.replace('\u0000', ' ')
                    statement.bindString(1, id)
                    statement.bindLong(2, index.toLong())
                    statement.bindString(3, pageTitle)
                    statement.bindString(4, body)
                    statement.bindString(5, label)
                    statement.bindString(6, fold(pageTitle + " " + label))
                    statement.bindString(7, fold(body))
                    statement.executeInsert()
                }
            }
            findDocument(this, "d.id = ?", listOf(id)) ?: error("New document was not stored")
        }
    }

    fun page(id: String, index: Int): Map<String, Any?>? =
        readableDatabase.rawQuery(
            "SELECT page_index,title,body,label FROM pages WHERE document_id = ? AND page_index = ?",
            arrayOf(id, index.toString()),
        ).use { c ->
            if (!c.moveToFirst()) null else linkedMapOf(
                "index" to c.getInt(0),
                "title" to c.getString(1),
                "text" to c.getString(2),
                "label" to c.getString(3),
            )
        }

    fun contents(id: String): List<Map<String, Any?>> =
        readableDatabase.rawQuery(
            "SELECT page_index,title,label FROM pages WHERE document_id = ? ORDER BY page_index",
            arrayOf(id),
        ).rows {
            linkedMapOf("index" to getInt(0), "title" to getString(1), "label" to getString(2))
        }

    /** A missing document is a no-op. Ignore storage writes when the position has not changed. */
    fun setProgress(id: String, page: Int, sentence: Int) {
        writableDatabase.compileStatement("""
            UPDATE documents
            SET current_page = min(max(?,0),page_count-1),
                current_sentence = CASE WHEN ? < 0 OR ? >= page_count THEN 0 ELSE max(?,0) END,
                updated_at = ?
            WHERE id = ? AND (
                current_page != min(max(?,0),page_count-1) OR
                current_sentence != CASE WHEN ? < 0 OR ? >= page_count THEN 0 ELSE max(?,0) END
            )
        """.trimIndent()).use { st ->
            st.bindLong(1, page.toLong())
            st.bindLong(2, page.toLong())
            st.bindLong(3, page.toLong())
            st.bindLong(4, sentence.toLong())
            st.bindLong(5, System.currentTimeMillis())
            st.bindString(6, id)
            st.bindLong(7, page.toLong())
            st.bindLong(8, page.toLong())
            st.bindLong(9, page.toLong())
            st.bindLong(10, sentence.toLong())
            st.executeUpdateDelete()
        }
    }

    fun rename(id: String, title: String) {
        val label = cleanLabel(title, 220)
        if (label.isBlank()) return
        writableDatabase.update(
            "documents",
            ContentValues().apply {
                put("title", label)
                put("search_title", fold(label))
                put("updated_at", System.currentTimeMillis())
            },
            "id = ?",
            arrayOf(id),
        )
    }

    fun setFavorite(id: String, enabled: Boolean) {
        writableDatabase.update(
            "documents", ContentValues().apply { put("favorite", if (enabled) 1 else 0) },
            "id = ?", arrayOf(id),
        )
    }

    fun delete(id: String): String? = writableDatabase.atomic {
        val name = rawQuery("SELECT filename FROM documents WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return@atomic null
        delete("documents", "id = ?", arrayOf(id))
        name
    }

    fun marks(id: String): List<Map<String, Any?>> =
        readableDatabase.rawQuery(
            """SELECT m.id,m.page_index,m.sentence,m.note,m.created_at,p.title,p.label
               FROM marks m JOIN pages p ON p.document_id=m.document_id AND p.page_index=m.page_index
               WHERE m.document_id = ? ORDER BY m.page_index,m.sentence,m.id""".trimIndent(),
            arrayOf(id),
        ).rows {
            linkedMapOf(
                "id" to getLong(0),
                "page" to getInt(1),
                "sentence" to getInt(2),
                "note" to getString(3),
                "createdAt" to getLong(4),
                "title" to getString(5),
                "label" to getString(6),
                "type" to (if (getString(3).isBlank()) "bookmark" else "note"),
            )
        }

    /** Empty text is a bookmark. Re-tapping the same marker returns its existing id. */
    fun addMark(id: String, page: Int, sentence: Int, note: String): Long = writableDatabase.atomic {
        val position = sentence.coerceAtLeast(0)
        val text = note.replace('\u0000', ' ').trim().take(12_000)
        val args = arrayOf(id, page.toString(), position.toString(), text)
        val existing = rawQuery(
            "SELECT id FROM marks WHERE document_id=? AND page_index=? AND sentence=? AND note=?",
            args,
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        existing ?: insertOrThrow(
            "marks",
            null,
            ContentValues().apply {
                put("document_id", id)
                put("page_index", page)
                put("sentence", position)
                put("note", text)
                put("created_at", System.currentTimeMillis())
            },
        )
    }

    fun removeMark(id: String, mark: Long) {
        writableDatabase.delete("marks", "document_id = ? AND id = ?", arrayOf(id, mark.toString()))
    }

    fun search(id: String, query: String, limit: Int = 60): List<Map<String, Any?>> =
        searchPages(id, query, limit)

    fun searchAll(query: String, limit: Int = 60): List<Map<String, Any?>> =
        searchPages(null, query, limit)

    fun folders(): List<Map<String, Any?>> =
        readableDatabase.rawQuery("""
            SELECT f.id,f.name,f.created_at,COUNT(d.id)
            FROM folders f LEFT JOIN documents d ON d.folder_id=f.id
            GROUP BY f.id ORDER BY f.search_name,f.id
        """.trimIndent(), null).rows {
            linkedMapOf("id" to getLong(0), "name" to getString(1), "createdAt" to getLong(2), "documentCount" to getInt(3))
        }

    fun createFolder(name: String): Long {
        val value = cleanLabel(name, 100)
        require(value.isNotBlank()) { "Folder name cannot be empty" }
        val searchName = fold(value)
        return writableDatabase.atomic {
            val exists = rawQuery(
                "SELECT id FROM folders WHERE search_name = ?", arrayOf(searchName),
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            exists ?: insertOrThrow(
                "folders",
                null,
                ContentValues().apply {
                    put("name", value)
                    put("search_name", searchName)
                    put("created_at", System.currentTimeMillis())
                },
            )
        }
    }

    fun renameFolder(id: Long, name: String) {
        val value = cleanLabel(name, 100)
        require(value.isNotBlank()) { "Folder name cannot be empty" }
        writableDatabase.update(
            "folders", ContentValues().apply {
                put("name", value)
                put("search_name", fold(value))
            }, "id = ?", arrayOf(id.toString()),
        )
    }

    /** Existing documents remain in the library when their folder is removed. */
    fun deleteFolder(id: Long) {
        writableDatabase.delete("folders", "id = ?", arrayOf(id.toString()))
    }

    fun moveToFolder(id: String, folderId: Long?) {
        writableDatabase.update(
            "documents", ContentValues().apply {
                if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
            }, "id = ?", arrayOf(id),
        )
    }

    private fun searchPages(id: String?, query: String, limit: Int): List<Map<String, Any?>> {
        val raw = query.trim().take(200)
        val term = fold(raw)
        if (term.isBlank() || limit <= 0) return emptyList()
        val match = "(instr(p.search_title, ?) > 0 OR instr(p.search_body, ?) > 0 OR (p.page_index = 0 AND instr(d.search_title, ?) > 0))"
        val sql = """
            SELECT p.page_index,p.title,p.label,p.body, d.id,d.title
            FROM pages p JOIN documents d ON d.id=p.document_id
            WHERE $match ${if (id == null) "" else "AND p.document_id=? "}
            ORDER BY ${if (id == null) "d.updated_at DESC,d.id," else ""}p.page_index
            LIMIT ?
        """.trimIndent()
        val args = if (id == null) arrayOf(term, term, term, limit.coerceAtMost(200).toString())
        else arrayOf(term, term, term, id, limit.coerceAtMost(200).toString())
        return readableDatabase.rawQuery(sql, args).rows {
            val body = getString(3)
            val entry = linkedMapOf<String, Any?>(
                "index" to getInt(0),
                "title" to getString(1),
                "label" to getString(2),
                "snippet" to snippet(body, raw, term),
            )
            if (id == null) {
                entry["documentId"] = getString(4)
                entry["documentTitle"] = getString(5)
            }
            entry
        }
    }

    private fun findDocument(db: SQLiteDatabase, condition: String, arguments: List<String>): Map<String, Any?>? =
        db.rawQuery("$documentQuery WHERE $condition LIMIT 1", arguments.toTypedArray()).use {
            if (it.moveToFirst()) document(it) else null
        }

    private fun document(c: Cursor): Map<String, Any?> = linkedMapOf(
        "id" to c.getString(0),
        "title" to c.getString(1),
        "kind" to c.getString(2),
        "filename" to c.getString(3),
        "size" to c.getLong(4),
        "pageCount" to c.getInt(5),
        "page" to c.getInt(6),
        "sentence" to c.getInt(7),
        "favorite" to (c.getInt(8) != 0),
        "updatedAt" to c.getLong(9),
        "folderId" to if (c.isNull(10)) null else c.getLong(10),
        "folderName" to if (c.isNull(11)) null else c.getString(11),
    )

    private fun <T> SQLiteDatabase.atomic(action: SQLiteDatabase.() -> T): T {
        beginTransactionNonExclusive()
        try {
            val result = action()
            setTransactionSuccessful()
            return result
        } finally {
            endTransaction()
        }
    }

    private fun <T> Cursor.rows(map: Cursor.() -> T): List<T> = use { c ->
        val result = ArrayList<T>()
        while (c.moveToNext()) result.add(c.map())
        result
    }

    private companion object {
        private val shaPattern = Regex("[0-9a-f]{64}")
        private val spaces = Regex("[\\p{Z}\\s]+")
        private const val documentQuery =
            """SELECT d.id,d.title,d.kind,d.filename,d.size,d.page_count,d.current_page,
               d.current_sentence,d.favorite,d.updated_at,d.folder_id,f.name
               FROM documents d LEFT JOIN folders f ON f.id=d.folder_id"""

        private fun cleanLabel(value: String, limit: Int) =
            value.replace('\u0000', ' ').replace(spaces, " ").trim().take(limit)

        private fun fold(input: String): String =
            Normalizer.normalize(input, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(spaces, " ").trim()

        private fun privateFilename(value: String) =
            value.isNotBlank() && value.length <= 255 && value != "." && value != ".." &&
                value.none { it == '/' || it == '\\' || it == '\u0000' }

        private fun snippet(body: String, raw: String, term: String): String {
            val display = body.replace(spaces, " ").trim()
            if (display.isEmpty()) return "No selectable text on this page."
            val exact = display.indexOf(raw, ignoreCase = true)
            val matched = if (exact >= 0) exact else fold(display).indexOf(term)
            val anchor = matched.coerceIn(0, display.length)
            val start = (anchor - 48).coerceAtLeast(0)
            val length = (term.length + 145).coerceIn(165, 260)
            val end = (start + length).coerceAtMost(display.length)
            val actualStart = if (start > 0 && Character.isLowSurrogate(display[start])) start - 1 else start
            val actualEnd = if (end < display.length && Character.isLowSurrogate(display[end])) end + 1 else end
            return (if (actualStart > 0) "…" else "") + display.substring(actualStart, actualEnd) +
                if (actualEnd < display.length) "…" else ""
        }
    }
}
