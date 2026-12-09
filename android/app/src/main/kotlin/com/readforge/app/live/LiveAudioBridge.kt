package com.readforge.app.live

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/** Foreground route owns both streams. No audio is written to disk. */
class LiveAudioBridge(private val activity: Activity, messenger: BinaryMessenger) {
    private val calls = MethodChannel(messenger, "readforge/liveAudio")
    private val events = EventChannel(messenger, "readforge/liveMic")
    private val main = Handler(Looper.getMainLooper())
    private var eventSink: EventChannel.EventSink? = null
    private var permissionReply: MethodChannel.Result? = null
    private var recording: AudioRecord? = null
    private var recordingThread: Thread? = null
    @Volatile private var recordEpoch = 0
    private val pendingFrames = AtomicInteger(0)
    private data class Packet(val bytes: ByteArray, val epoch: Int)
    private val pcm = ArrayBlockingQueue<Packet>(96)
    private var output: AudioTrack? = null
    private var outputThread: Thread? = null
    @Volatile private var playing = false
    @Volatile private var outputEpoch = 0

    init {
        events.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, sink: EventChannel.EventSink?) {
                eventSink = sink
            }
            override fun onCancel(arguments: Any?) {
                eventSink = null
                stopCapture()
            }
        })
        calls.setMethodCallHandler { call, reply ->
            when (call.method) {
                "permission" -> askPermission(reply)
                "startMic" -> try {
                    startCapture()
                    reply.success(null)
                } catch (_: Exception) {
                    stopCapture()
                    reply.error("mic_unavailable", "Android could not start the microphone.", null)
                }
                "stopMic" -> { stopCapture(); reply.success(null) }
                "output" -> try {
                    val bytes = call.arguments as? ByteArray
                    require(bytes != null && bytes.isNotEmpty() && bytes.size % 2 == 0 && bytes.size <= 262144)
                    startPlayback()
                    if (!pcm.offer(Packet(bytes, outputEpoch))) {
                        flushPlayback()
                        pcm.offer(Packet(bytes, outputEpoch))
                    }
                    reply.success(null)
                } catch (_: Exception) {
                    stopPlayback()
                    reply.error("playback_unavailable", "Android could not play Live audio.", null)
                }
                "interrupt" -> { flushPlayback(); reply.success(null) }
                "close" -> {
                    permissionReply?.success(false)
                    permissionReply = null
                    stopCapture()
                    stopPlayback()
                    reply.success(null)
                }
                else -> reply.notImplemented()
            }
        }
    }

    private fun hasPermission(): Boolean =
        activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun askPermission(reply: MethodChannel.Result) {
        if (hasPermission()) { reply.success(true); return }
        if (permissionReply != null) { reply.success(false); return }
        permissionReply = reply
        try {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_LIVE_MIC)
        } catch (_: RuntimeException) {
            permissionReply = null
            reply.success(false)
        }
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != REQUEST_LIVE_MIC) return false
        val reply = permissionReply
        permissionReply = null
        reply?.success(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        return true
    }

    @Suppress("MissingPermission")
    private fun startCapture() {
        if (recording != null) return
        check(hasPermission() && eventSink != null)
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val mic = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3840)
        )
        recording = mic
        check(mic.state == AudioRecord.STATE_INITIALIZED)
        mic.startRecording()
        check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        val epoch = ++recordEpoch
        recordingThread = Thread({
            val buffer = ByteArray(1280) // 40 ms, PCM mono 16-bit 16 kHz.
            try {
                while (recordEpoch == epoch && !Thread.currentThread().isInterrupted) {
                    val read = mic.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (read < 0) throw IllegalStateException("read")
                    if (read < 2) continue
                    if (pendingFrames.incrementAndGet() > 12) {
                        pendingFrames.decrementAndGet()
                        continue
                    }
                    val frame = buffer.copyOf(read - (read % 2))
                    main.post {
                        pendingFrames.decrementAndGet()
                        if (recordEpoch == epoch) eventSink?.success(frame)
                    }
                }
            } catch (_: Exception) {
                main.post {
                    if (recordEpoch == epoch) {
                        stopCapture()
                        eventSink?.error("mic_lost", "Android stopped microphone access.", null)
                    }
                }
            }
        }, "ReadForgeLiveMic").apply { start() }
    }

    private fun stopCapture() {
        recordEpoch++
        val mic = recording
        recording = null
        runCatching { mic?.stop() }
        recordingThread?.interrupt()
        recordingThread = null
        runCatching { mic?.release() }
    }

    private fun startPlayback() {
        if (output != null) return
        val min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, 4800))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        output = track
        check(track.state == AudioTrack.STATE_INITIALIZED)
        track.play()
        playing = true
        outputEpoch++
        outputThread = Thread({
            try {
                while (playing && !Thread.currentThread().isInterrupted) {
                    val queued = pcm.take()
                    val epoch = queued.epoch
                    val packet = queued.bytes
                    var offset = 0
                    while (offset < packet.size && playing && outputEpoch == epoch) {
                        val count = track.write(packet, offset, packet.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                        if (count < 0) break
                        if (count == 0) Thread.sleep(4) else offset += count
                    }
                }
            } catch (_: InterruptedException) {
                // Closed by the foreground session.
            } catch (_: IllegalStateException) {
                // Stop raced with an AudioTrack write.
            }
        }, "ReadForgeLiveSpeaker").apply { start() }
    }

    private fun flushPlayback() {
        outputEpoch++
        pcm.clear()
        runCatching { output?.pause(); output?.flush(); output?.play() }
    }

    private fun stopPlayback() {
        playing = false
        outputEpoch++
        pcm.clear()
        outputThread?.interrupt()
        outputThread = null
        val track = output
        output = null
        runCatching { track?.pause(); track?.flush(); track?.release() }
    }

    fun dispose() {
        calls.setMethodCallHandler(null)
        events.setStreamHandler(null)
        permissionReply?.success(false)
        permissionReply = null
        eventSink = null
        stopCapture()
        stopPlayback()
    }

    companion object {
        const val REQUEST_LIVE_MIC = 48218
    }
}
