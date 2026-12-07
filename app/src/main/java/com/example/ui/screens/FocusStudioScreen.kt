package com.example.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.StudyForgeRepository
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun FocusStudioScreen(repository: StudyForgeRepository) {
    var selectedMinutes by rememberSaveable { mutableIntStateOf(25) }
    var remaining by rememberSaveable { mutableLongStateOf(1500L) }
    var deadline by rememberSaveable { mutableLongStateOf(0L) }
    var running by rememberSaveable { mutableStateOf(false) }
    var finished by rememberSaveable { mutableStateOf(false) }
    val total by repository.focusMinutes.collectAsState()
    LaunchedEffect(running, deadline) {
        if (running) {
            while (true) {
                remaining = ((deadline - SystemClock.elapsedRealtime() + 999L) / 1000L).coerceIn(0L, selectedMinutes * 60L)
                if (remaining == 0L) {
                    running = false
                    if (!finished) {
                        finished = true
                        repository.recordFocusSession(selectedMinutes)
                    }
                    break
                }
                delay(200L)
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text("Focus studio", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold)
        Text("Study in distraction-free sessions. Completed sessions are recorded locally.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("CHOOSE YOUR SESSION", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15,25,50).forEach { minutes ->
                        FilterChip(selected = selectedMinutes == minutes, enabled = !running,
                            onClick = { selectedMinutes = minutes; remaining = minutes * 60L; finished = false },
                            label = { Text("$minutes min") })
                    }
                }
                CircularProgressIndicator(progress = { (1f - remaining.toFloat() / (selectedMinutes * 60f)).coerceIn(0f, 1f) },
                    modifier = Modifier.size(100.dp), strokeWidth = 8.dp)
                Text(String.format(Locale.US,"%02d:%02d",remaining/60,remaining%60),
                    style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold)
                if (finished) Text("Session complete. Take a short break.", color = MaterialTheme.colorScheme.primary)
                Button(onClick = {
                    if (running) running = false
                    else {
                        if (remaining <= 0L) { remaining = selectedMinutes * 60L; finished = false }
                        deadline = SystemClock.elapsedRealtime() + remaining * 1000L
                        running = true
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(if (running) "Pause" else if (finished) "New session" else "Start / resume") }
                OutlinedButton(onClick = { running = false; remaining = selectedMinutes * 60L; finished = false },
                    modifier = Modifier.fillMaxWidth()) { Text("Reset") }
            }
        }
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Completed focus time", style = MaterialTheme.typography.titleMedium)
                Text("$total minutes", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("Only completed sessions count. Keep this screen open during a session.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
