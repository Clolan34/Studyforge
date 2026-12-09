package com.readforge.app.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Playback and the explicitly requested save action never require shared-storage permissions. */
class AiAudioBridge(private val activity: Activity, messenger: BinaryMessenger) {
    private val channel = MethodChannel(messenger, "readforge/aiAudio")
    private val app = activity.applicationContext
    private val directory by lazy { File(app.filesDir, "generated-audio").apply { mkdirs() } }
    private val prefs = app.getSharedPreferences("readforge-audio", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null
    private var loaded: String? = null
    private var preparing = false
    private var playing = false
    private var playbackError: String? = null
    private var pending: Pair<File, MethodChannel.Result>? = null
    private var disposed = false
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { value -> if (value < 0) pause() }
        .build()

    init { channel.setMethodCallHandler(::call) }

    private fun call(call: MethodCall, result: MethodChannel.Result) {
        if (disposed) { result.error("closed", "The audio panel is closed.", null); return }
        try {
            when (call.method) {
                "list" -> ioCall(result) {
                    directory.listFiles().orEmpty().filter(::validAudio).sortedByDescending(File::lastModified)
                        .map(::metadata)
                }
                "save" -> {
                    val bytes = call.argument<ByteArray>("bytes") ?: error("No audio bytes provided.")
                    val title = call.argument<String>("title").orEmpty().replace(Regex("[\\p{Cntrl}]"), " ").trim().take(96)
                        .ifEmpty { "Study audio" }
                    ioCall(result) {
                        if (bytes.size !in 100..MAX_SIZE || !mp3(bytes)) throw IllegalArgumentException("Invalid MP3.")
                        val files = directory.listFiles().orEmpty().filter(::validAudio)
                        if (files.size >= 20 || files.sumOf { it.length() } + bytes.size > 64L * 1024 * 1024)
                            throw IllegalStateException("Audio storage limit reached. Delete an old download first.")
                        val id = UUID.randomUUID().toString()
                        val file = File(directory, "$id.mp3")
                        val temp = File(directory, "$id.part")
                        try {
                            temp.outputStream().use { it.write(bytes) }
                            check(temp.renameTo(file))
                            prefs.edit().putString(id, title).apply()
                            metadata(file)
                        } finally { temp.delete() }
                    }
                }
                "play" -> {
                    val file = lookup(call)
                    play(file)
                    result.success(state())
                }
                "pause" -> { pause(); result.success(state()) }
                "stop" -> { release(); result.success(state()) }
                "state" -> result.success(state())
                "delete" -> {
                    val file = lookup(call)
                    if (loaded == file.nameWithoutExtension) release()
                    ioCall(result) {
                        check(file.delete())
                        prefs.edit().remove(file.nameWithoutExtension).apply()
                        null
                    }
                }
                "export" -> {
                    val file = lookup(call)
                    if (pending != null) {
                        result.error("busy", "An export is already open.", null)
                        return
                    }
                    val name = (prefs.getString(file.nameWithoutExtension, null) ?: "ReadForge audio")
                        .replace(Regex("[/\\\\:*?\"<>|]"), "_")
                    pending = file to result
                    try {
                        @Suppress("DEPRECATION")
                        activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "audio/mpeg"
                            putExtra(Intent.EXTRA_TITLE, "$name.mp3")
                        }, REQUEST)
                    } catch (e: RuntimeException) {
                        pending = null
                        result.error("picker", "Android’s save picker could not open.", null)
                    }
                }
                else -> result.notImplemented()
            }
        } catch (_: Exception) {
            result.error("audio", "This audio file is unavailable.", null)
        }
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST) return false
        val (file, result) = pending ?: return true
        pending = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri?.scheme != "content") {
            result.success(false)
            return true
        }
        ioCall(result) {
            val target = app.contentResolver.openOutputStream(uri, "w") ?: error("Export target unavailable")
            target.use { stream -> file.inputStream().use { source -> source.copyTo(stream, 64 * 1024) } }
            true
        }
        return true
    }

    private fun lookup(call: MethodCall): File {
        val id = call.argument<String>("id")?.takeIf { ID.matches(it) } ?: error("Invalid ID")
        return File(directory, "$id.mp3").takeIf(::validAudio) ?: error("Missing audio file")
    }
    private fun validAudio(file: File) = file.parentFile == directory && file.isFile &&
        file.extension == "mp3" && ID.matches(file.nameWithoutExtension)
    private fun metadata(file: File): Map<String, Any> = mapOf(
        "id" to file.nameWithoutExtension,
        "title" to (prefs.getString(file.nameWithoutExtension, null) ?: "Study audio"),
        "size" to file.length(),
        "created" to file.lastModified(),
    )
    private fun ioCall(result: MethodChannel.Result, run: () -> Any?) {
        io.execute {
            try {
                val value = run()
                activity.runOnUiThread { if (!disposed) result.success(value) }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (!disposed) result.error("audio", if (e is IllegalStateException &&
                        e.message?.startsWith("Audio storage limit") == true) e.message else "Could not finish this audio action.", null)
                }
            }
        }
    }

    private fun play(file: File) {
        val id = file.nameWithoutExtension
        val current = player
        if (loaded == id && current != null) {
            if (preparing || playing) return
            if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                playbackError = "Another app has audio focus."
                return
            }
            playbackError = null
            current.start()
            playing = true
            return
        }
        release()
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            playbackError = "Another app has audio focus."
            return
        }
        loaded = id
        preparing = true
        val next = MediaPlayer()
        player = next
        try {
            next.setAudioAttributes(attributes)
            next.setDataSource(file.path)
            next.setOnPreparedListener { ready ->
                if (player === ready && preparing) {
                    preparing = false
                    ready.start()
                    playing = true
                }
            }
            next.setOnCompletionListener { done ->
                if (player === done) {
                    playing = false
                    audioManager.abandonAudioFocusRequest(focus)
                }
            }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) {
                    release()
                    playbackError = "Android could not play the MP3."
                }
                true
            }
            next.prepareAsync()
        } catch (_: RuntimeException) {
            release()
            playbackError = "Android could not play the MP3."
        }
    }
    private fun pause() {
        if (preparing) { release(); return }
        runCatching { if (player?.isPlaying == true) player?.pause() }
        playing = false
        audioManager.abandonAudioFocusRequest(focus)
    }
    private fun state(): Map<String, Any?> = mapOf(
        "id" to loaded, "loading" to preparing, "playing" to playing, "error" to playbackError,
        "position" to runCatching { if (!preparing) player?.currentPosition ?: 0 else 0 }.getOrDefault(0),
        "duration" to runCatching { if (!preparing) player?.duration ?: 0 else 0 }.getOrDefault(0),
    )
    private fun release() {
        val old = player
        player = null
        loaded = null
        preparing = false
        playing = false
        playbackError = null
        runCatching { old?.release() }
        audioManager.abandonAudioFocusRequest(focus)
    }
    fun dispose() {
        disposed = true
        channel.setMethodCallHandler(null)
        release()
        pending?.second?.success(false)
        pending = null
        io.shutdown()
    }
    companion object {
        private val ID = Regex("[a-f0-9-]{36}")
        private const val REQUEST = 4198
        private const val MAX_SIZE = 12 * 1024 * 1024
        private fun mp3(bytes: ByteArray): Boolean {
            val tagged = bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()
            return tagged || ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0)
        }
    }
}
