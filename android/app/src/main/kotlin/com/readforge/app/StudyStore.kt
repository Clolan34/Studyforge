package com.readforge.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlin.math.abs

/** Local-only study records. This store never sends document contents anywhere. */
class StudyStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, "readforge-study.db", null, 1,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var channel: MethodChannel? = null

    fun register(messenger: BinaryMessenger) {
        channel?.setMethodCallHandler(null)
        channel = MethodChannel(messenger, "readforge/study").also { registered ->
            registered.setMethodCallHandler { call, reply ->
                if (!worker.isShutdown) worker.execute {
                    try {
                        val answer = dispatch(call)
                        main.post { if (answer === unknown) reply.notImplemented() else reply.success(answer) }
                    } catch (e: IllegalArgumentException) {
                        main.post { reply.error("invalid_study_input", e.message ?: "Check study details.", null) }
                    } catch (_: Exception) {
                        main.post { reply.error("study_storage", "Could not update the local study records. Try again.", null) }
                    }
                } else reply.error("study_closed", "The study store is no longer open.", null)
            }
        }
    }

    fun dispose() {
        channel?.setMethodCallHandler(null)
        channel = null
        if (!worker.isShutdown) {
            worker.execute { close() }
            worker.shutdown()
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,body TEXT NOT NULL,document_id TEXT,updated INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE flashcards(id INTEGER PRIMARY KEY AUTOINCREMENT,front TEXT NOT NULL,back TEXT NOT NULL,document_id TEXT,due INTEGER NOT NULL,interval_days INTEGER NOT NULL DEFAULT 0,reviews INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX flashcards_due_index ON flashcards(due)")
        db.execSQL("CREATE TABLE goals(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,done INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE mindmaps(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,updated INTEGER NOT NULL)")
        db.execSQL("""
            CREATE TABLE nodes(
              id INTEGER PRIMARY KEY AUTOINCREMENT,map_id INTEGER NOT NULL REFERENCES mindmaps(id) ON DELETE CASCADE,
              parent_id INTEGER REFERENCES nodes(id) ON DELETE CASCADE,label TEXT NOT NULL)
        """.trimIndent())
        db.execSQL("CREATE INDEX nodes_map_index ON nodes(map_id,id)")
        db.execSQL("CREATE TABLE runs(id INTEGER PRIMARY KEY AUTOINCREMENT,started INTEGER NOT NULL,ended INTEGER NOT NULL,seconds INTEGER NOT NULL,label TEXT NOT NULL)")
        db.execSQL("CREATE INDEX runs_time_index ON runs(started)")
        db.execSQL("CREATE TABLE timer(id INTEGER PRIMARY KEY CHECK(id=1),start_wall INTEGER NOT NULL,start_mono INTEGER NOT NULL,target_seconds INTEGER NOT NULL,label TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("Missing migration for study records")
    }

    private fun dispatch(c: MethodCall): Any? {
        val db = writableDatabase
        val id = { c.argument<Number>("id")?.toLong()?.takeIf { it > 0 } ?: invalid("Invalid study record.") }
        val documentId = optional(c.argument<String>("documentId"), 128)
        val now = System.currentTimeMillis()
        return when (c.method) {
            "snapshot" -> snapshot(db, now)
            "addNote" -> {
                underLimit(db, "notes", 300)
                db.insertOrThrow("notes", null, values(
                    "title" to text(c, "title", 140), "body" to text(c, "body", 32_000),
                    "document_id" to documentId, "updated" to now,
                ))
            }
            "editNote" -> db.update("notes", values(
                "title" to text(c, "title", 140),
                "body" to text(c, "body", 32_000),
                "updated" to now,
            ), "id=?", arrayOf(id().toString()))
            "deleteNote" -> db.delete("notes", "id=?", arrayOf(id().toString()))
            "addCard" -> {
                underLimit(db, "flashcards", 600)
                db.insertOrThrow("flashcards", null, values(
                    "front" to text(c, "front", 1_400), "back" to text(c, "back", 4_000),
                    "document_id" to documentId, "due" to now,
                ))
            }
            "editCard" -> db.update("flashcards", values(
                "front" to text(c, "front", 1_400), "back" to text(c, "back", 4_000),
            ), "id=?", arrayOf(id().toString()))
            "reviewCard" -> review(db, id(), text(c, "rating", 12), now)
            "deleteCard" -> db.delete("flashcards", "id=?", arrayOf(id().toString()))
            "addGoal" -> {
                underLimit(db, "goals", 180)
                db.insertOrThrow("goals", null, values("title" to text(c,"title",220)))
            }
            "editGoal" -> db.update("goals", values("title" to text(c,"title",220)), "id=?", arrayOf(id().toString()))
            "toggleGoal" -> db.update("goals", values("done" to if (c.argument<Boolean>("done") == true) 1 else 0), "id=?", arrayOf(id().toString()))
            "deleteGoal" -> db.delete("goals", "id=?", arrayOf(id().toString()))
            "addMap" -> db.atomic {
                underLimit(this, "mindmaps", 50)
                val title = text(c,"title",100)
                val map = insertOrThrow("mindmaps", null, values("title" to title, "updated" to now))
                insertOrThrow("nodes", null, values("map_id" to map, "parent_id" to null, "label" to title))
                map
            }
            "nodes" -> db.rows("SELECT id,parent_id,label FROM nodes WHERE map_id=? ORDER BY id", arrayOf(id().toString())) { n ->
                mapOf("id" to n.getLong(0), "parentId" to if (n.isNull(1)) null else n.getLong(1), "label" to n.getString(2))
            }
            "addNode" -> db.atomic {
                val map = id()
                val parent = c.argument<Number>("parentId")?.toLong() ?: invalid("Select a branch first.")
                val rows = rows("SELECT id,parent_id FROM nodes WHERE map_id=? ORDER BY id", arrayOf(map.toString())) {
                    it.getLong(0) to if (it.isNull(1)) null else it.getLong(1)
                }.toMap()
                require(parent in rows) { "Select a branch in this map." }
                require(rows.size < 48) { "This map has reached 48 ideas." }
                var mark: Long? = parent
                var depth = 0
                while (mark != null && depth < 7) { mark = rows[mark]; depth++ }
                require(depth <= 6) { "This branch is already six levels deep." }
                val node = insertOrThrow("nodes", null, values("map_id" to map, "parent_id" to parent, "label" to text(c,"label",120)))
                update("mindmaps", values("updated" to now), "id=?", arrayOf(map.toString()))
                node
            }
            "editNode" -> db.atomic {
                val nodeId = id()
                val label = text(c,"label",120)
                val row = rows("SELECT map_id,parent_id FROM nodes WHERE id=?", arrayOf(nodeId.toString())) {
                    it.getLong(0) to it.isNull(1)
                }.firstOrNull() ?: invalid("That idea no longer exists.")
                update("nodes", values("label" to label), "id=?", arrayOf(nodeId.toString()))
                val fields = if (row.second) values("updated" to now, "title" to label) else values("updated" to now)
                update("mindmaps", fields, "id=?", arrayOf(row.first.toString()))
            }
            "deleteNode" -> db.delete("nodes", "id=? AND parent_id IS NOT NULL", arrayOf(id().toString()))
            "deleteMap" -> db.delete("mindmaps", "id=?", arrayOf(id().toString()))
            "startTimer" -> db.atomic {
                if (running(this, now) != null) invalid("A study timer is already running.")
                val minutes = c.argument<Number>("minutes")?.toInt()?.takeIf { it in 1..180 }
                    ?: invalid("Choose a duration between 1 and 180 minutes.")
                insertOrThrow("timer", null, values(
                    "id" to 1, "start_wall" to now, "start_mono" to SystemClock.elapsedRealtime(),
                    "target_seconds" to minutes * 60,
                    "label" to (optional(c.argument<String>("label"),120) ?: "Focus session"),
                ))
                running(this, now)?.map()
            }
            "finishTimer" -> db.atomic {
                val timer = running(this, now) ?: return@atomic null
                delete("timer", "id=1", null)
                if (timer.elapsed <= 0) return@atomic null
                val seconds = timer.elapsed
                val row = insertOrThrow("runs", null, values("started" to timer.wall, "ended" to now, "seconds" to seconds, "label" to timer.label))
                mapOf("id" to row, "seconds" to seconds)
            }
            "discardTimer" -> db.delete("timer", "id=1", null)
            else -> unknown
        }
    }

    private data class Active(val wall: Long, val target: Int, val elapsed: Int, val label: String) {
        fun map() = mapOf("startedAt" to wall, "targetSeconds" to target, "elapsedSeconds" to elapsed, "label" to label)
    }

    /** Reject sessions across restarts which broke the monotonic/wall clock correspondence. */
    private fun running(db: SQLiteDatabase, now: Long): Active? {
        val row = db.rows("SELECT start_wall,start_mono,target_seconds,label FROM timer WHERE id=1") {
            arrayOf(it.getLong(0), it.getLong(1), it.getInt(2), it.getString(3))
        }.firstOrNull() ?: return null
        val start = row[0] as Long
        val deltaMono = SystemClock.elapsedRealtime() - row[1] as Long
        val wallDelta = now - start
        if (deltaMono < 0 || wallDelta < 0 || abs(deltaMono - wallDelta) > 300_000L) {
            db.delete("timer", "id=1", null)
            return null
        }
        val target = row[2] as Int
        return Active(start,target,(deltaMono / 1000L).coerceIn(0L,target.toLong()).toInt(),row[3] as String)
    }

    private fun review(db: SQLiteDatabase, id: Long, rating: String, now: Long): Long = db.atomic {
        val card = rows("SELECT interval_days,reviews,due FROM flashcards WHERE id=?", arrayOf(id.toString())) {
            Triple(it.getInt(0),it.getInt(1),it.getLong(2))
        }.firstOrNull() ?: invalid("That card no longer exists.")
        require(card.third <= now) { "This card is not due for another review yet." }
        val spec = schedule(card.first, rating, now)
        update("flashcards", values(
            "interval_days" to spec.first, "due" to spec.second, "reviews" to card.second.coerceAtMost(999_999) + 1,
        ), "id=?", arrayOf(id.toString()))
        spec.second
    }

    private fun snapshot(db: SQLiteDatabase, now: Long): Map<String, Any?> {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = (6L downTo 0L).map { today.minusDays(it) }
        val start = days.first().atStartOfDay(zone).toInstant().toEpochMilli()
        val runs = db.rows("SELECT id,started,ended,seconds,label FROM runs WHERE started>=? ORDER BY started DESC",arrayOf(start.toString())) {
            mapOf("id" to it.getLong(0), "startedAt" to it.getLong(1), "endedAt" to it.getLong(2), "seconds" to it.getLong(3), "label" to it.getString(4))
        }
        val byDay = runs.groupBy { Instant.ofEpochMilli(it["startedAt"] as Long).atZone(zone).toLocalDate() }
        val bars = days.map { day -> mapOf("day" to day.toString(), "seconds" to (byDay[day]?.sumOf { it["seconds"] as Long } ?: 0L)) }
        val all = db.rows("SELECT COUNT(*),COALESCE(SUM(seconds),0) FROM runs") { it.getLong(0) to it.getLong(1) }.first()
        return linkedMapOf(
            "timer" to running(db, now)?.map(), "days" to bars,
            "totalSessions" to all.first, "totalSeconds" to all.second, "recentRuns" to runs.take(12), "now" to now,
            "notes" to db.rows("SELECT id,title,body,document_id,updated FROM notes ORDER BY updated DESC,id DESC") {
                mapOf("id" to it.getLong(0), "title" to it.getString(1), "body" to it.getString(2), "documentId" to it.getString(3), "updatedAt" to it.getLong(4))
            },
            "cards" to db.rows("SELECT id,front,back,document_id,due,interval_days,reviews FROM flashcards ORDER BY due,id") {
                mapOf("id" to it.getLong(0), "front" to it.getString(1), "back" to it.getString(2), "documentId" to it.getString(3),
                    "dueAt" to it.getLong(4), "intervalDays" to it.getInt(5), "reviews" to it.getInt(6))
            },
            "goals" to db.rows("SELECT id,title,done FROM goals ORDER BY done,id DESC") {
                mapOf("id" to it.getLong(0), "title" to it.getString(1), "done" to (it.getInt(2) != 0))
            },
            "maps" to db.rows("SELECT m.id,m.title,COUNT(n.id) FROM mindmaps m LEFT JOIN nodes n ON n.map_id=m.id GROUP BY m.id ORDER BY m.updated DESC,m.id DESC") {
                mapOf("id" to it.getLong(0), "title" to it.getString(1), "nodes" to it.getInt(2))
            },
        )
    }

    private fun underLimit(db: SQLiteDatabase, table: String, limit: Long) {
        val count = db.rows("SELECT COUNT(*) FROM $table") { it.getLong(0) }.first()
        require(count < limit) { "Remove an older item before creating another." }
    }

    private fun text(c: MethodCall, name: String, limit: Int): String =
        optional(c.argument<String>(name),limit) ?: invalid("Enter $name first.")

    private fun optional(value: String?, limit: Int): String? {
        val safe = value?.replace('\u0000',' ')?.trim().orEmpty()
        if (safe.isEmpty()) return null
        require(safe.length <= limit) { "Entry is longer than $limit characters." }
        return safe
    }

    private fun invalid(message: String): Nothing = throw IllegalArgumentException(message)

    private fun values(vararg data: Pair<String, Any?>) = ContentValues().apply {
        for ((key,value) in data) when (value) {
            null -> putNull(key)
            is Long -> put(key, value)
            is Int -> put(key, value)
            is String -> put(key, value)
            else -> error("Unexpected study value")
        }
    }

    private fun <T> SQLiteDatabase.rows(sql: String, args: Array<String>? = null, map: (Cursor) -> T): List<T> =
        rawQuery(sql,args).use { cursor -> buildList { while (cursor.moveToNext()) add(map(cursor)) } }

    private fun <T> SQLiteDatabase.atomic(block: SQLiteDatabase.()->T): T {
        beginTransaction()
        try { val value = block(); setTransactionSuccessful(); return value } finally { endTransaction() }
    }

    companion object {
        private val unknown = Any()
        private const val DAY = 86_400_000L
        /** Conservative local spacing; no claim of an adaptive ML model. */
        internal fun schedule(priorDays: Int, rating: String, now: Long): Pair<Int,Long> {
            val prior = priorDays.coerceIn(0,365)
            val days = when (rating) {
                "again" -> 0
                "hard" -> if (prior <= 1) 1 else (prior * 1.2).toInt()
                "good" -> if (prior < 1) 1 else if (prior == 1) 3 else prior * 2
                "easy" -> if (prior <= 1) 4 else (prior * 2.7).toInt()
                else -> throw IllegalArgumentException("Choose a review rating.")
            }.coerceIn(0,365)
            return days to (now + if (days == 0) 600_000L else days * DAY)
        }
    }
}
