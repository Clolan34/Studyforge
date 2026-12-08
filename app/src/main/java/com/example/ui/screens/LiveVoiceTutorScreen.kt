package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val LIVE_MODEL = "gemini-3.1-flash-live-preview"
private const val CAPTION_LIMIT = 2_000

@OptIn(PublicPreviewAPI::class)
@Composable
fun LiveVoiceTutorScreen(
    onOpenTextTutor: () -> Unit,
    hasFirebaseConfig: Boolean? = null
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val firebaseConfigured = hasFirebaseConfig ?: remember(context.applicationContext) {
        FirebaseApp.getApps(context.applicationContext).any {
            it.name == FirebaseApp.DEFAULT_APP_NAME
        }
    }
    var sessionJob by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("Microphone off") }
    var inputCaption by remember { mutableStateOf("") }
    var outputCaption by remember { mutableStateOf("") }

    fun startSession() {
        if (sessionJob != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            status = "Microphone access is off. Enable it in Android’s app permissions to use voice."
            return
        }
        inputCaption = ""
        outputCaption = ""
        status = "Connecting to Gemini…"
        lateinit var ownJob: Job
        ownJob = scope.launch(start = CoroutineStart.LAZY) {
            var session: LiveSession? = null
            try {
                val model = Firebase.ai(backend = GenerativeBackend.googleAI()).liveModel(
                    modelName = LIVE_MODEL,
                    systemInstruction = content {
                        text(
                            "You are StudyForge’s university voice tutor for physics and computing. " +
                                "Ask what the student is studying. Give concise spoken explanations " +
                                "and examples, one step at a time. Let the student try before giving " +
                                "a full answer. If unsure, say so. Do not invent citations or grades."
                        )
                    },
                    generationConfig = liveGenerationConfig {
                        responseModality = ResponseModality.AUDIO
                        inputAudioTranscription = AudioTranscriptionConfig()
                        outputAudioTranscription = AudioTranscriptionConfig()
                    }
                )
                val connected = withTimeoutOrNull(20_000L) { model.connect().also { session = it } }
                if (connected == null) {
                    status = "Connection timed out. Check your internet connection and try again."
                } else {
                    // Firebase owns the microphone recorder and audio playback. The Compose scope
                    // receives callbacks to serialize updates to UI state; captions stay in memory.
                    val serverEnding = CompletableDeferred<Unit>()
                    connected.startAudioConversation(
                        functionCallHandler = null,
                        transcriptHandler = { input, output ->
                            scope.launch {
                                if (sessionJob === ownJob && ownJob.isActive) {
                                    input?.text?.let { inputCaption = (inputCaption + it).takeLast(CAPTION_LIMIT) }
                                    output?.text?.let { outputCaption = (outputCaption + it).takeLast(CAPTION_LIMIT) }
                                }
                            }
                        },
                        goAwayHandler = { serverEnding.complete(Unit) },
                        enableInterruptions = true
                    )
                    status = "Live • microphone on"
                    // The SDK's isClosed() can consume an incoming audio frame.
                    val completed = withTimeoutOrNull(10 * 60_000L) { serverEnding.await() }
                    status = if (completed == null) "Session ended after 10 minutes. Start again to continue."
                    else "Connection ended. Start again to reconnect."
                }
            } catch (cancelled: CancellationException) {
                status = "Microphone off"
                throw cancelled
            } catch (permission: SecurityException) {
                status = "Microphone access is off. Enable it in Android’s app permissions to use voice."
            } catch (failure: Exception) {
                status = "Couldn’t start live voice. Check your internet and Firebase AI Logic setup, or use the text tutor."
            } finally {
                session?.let { connection ->
                    // Stop capture immediately even if closing the network is slow.
                    runCatching { connection.stopAudioConversation() }
                    withContext(NonCancellable) {
                        withTimeoutOrNull(3_000L) {
                            try {
                                connection.close()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // The connection may already be closed.
                            }
                        }
                    }
                }
                sessionJob = null
            }
        }
        sessionJob = ownJob
        ownJob.start()
    }

    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startSession()
        else status = "Microphone permission denied. You can keep studying with the text tutor."
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) sessionJob?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            sessionJob?.cancel()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag("live_voice_tutor_screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Talk through a topic", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Try: “Explain the difference between speed and velocity,” or “Give me a hint for an IPO chart.”",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Live voice requires internet. While the microphone is on, your audio is sent to Google for a reply. " +
                "StudyForge does not save the audio or captions on this device.",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            if (firebaseConfigured) status else
                "Live voice isn’t set up in this build. Connect StudyForge to Firebase AI Logic first.",
            modifier = Modifier
                .testTag("live_voice_status")
                .semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleMedium
        )

        if (sessionJob == null) {
            Button(
                onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    ) startSession()
                    else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                enabled = firebaseConfigured,
                modifier = Modifier.fillMaxWidth().testTag("live_voice_start")
            ) { Text("Start voice session") }
        } else {
            Button(
                onClick = { sessionJob?.cancel() },
                modifier = Modifier.fillMaxWidth().testTag("live_voice_stop")
            ) { Text("End voice session") }
        }
        OutlinedButton(
            onClick = onOpenTextTutor,
            modifier = Modifier.fillMaxWidth().testTag("live_voice_open_text")
        ) { Text("Open text tutor") }

        if (inputCaption.isNotBlank()) Caption("You", inputCaption)
        if (outputCaption.isNotBlank()) Caption("Tutor", outputCaption)
    }
}

@Composable
private fun Caption(speaker: String, text: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(speaker, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
