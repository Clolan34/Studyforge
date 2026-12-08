package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.AiTutorService
import com.example.ai.TutorMode
import com.example.ui.theme.*
import kotlinx.coroutines.launch

data class ChatMessage(
    val id: String,
    val sender: String, // "USER" or "AI"
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isOffline: Boolean = false
)

@Composable
fun AiTutorScreen(
    aiTutorService: AiTutorService,
    initialPrompt: String = ""
) {
    val coroutineScope = rememberCoroutineScope()
    var selectedMode by remember { mutableStateOf(TutorMode.SOCRATIC_HINT) }
    var inputText by remember { mutableStateOf(initialPrompt) }
    var isLoading by remember { mutableStateOf(false) }
    val cloudConfigured = remember(aiTutorService) { aiTutorService.isCloudConfigured() }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                id = "msg_0",
                sender = "WELCOME",
                text = "Ask about a lesson, work through an example, or request a hint. Offline help covers vector components, kinematics, C++ loops, and PAC/IPO charts."
            )
        )
    }

    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, isLoading) {
        listState.animateScrollToItem(if (isLoading) messages.size else messages.lastIndex)
    }

    // Handle initial prompt passed from lesson
    LaunchedEffect(initialPrompt) {
        if (initialPrompt.isNotBlank()) {
            inputText = initialPrompt
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ai_tutor_screen")
    ) {
        // Top Header & Mode Selector
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Indigo600.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Indigo400, modifier = Modifier.size(20.dp))
                    }
                    Column {
                        Text(
                            text = "StudyForge Text Tutor",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (cloudConfigured) "Cloud AI when connected. Questions are sent to Gemini." else
                                "Offline help only. Live AI is not configured in this build.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Mode Selector Chips
            if (cloudConfigured) LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(TutorMode.entries) { mode ->
                    FilterChip(
                        selected = selectedMode == mode,
                        onClick = { selectedMode = mode },
                        label = { Text(mode.title, fontSize = 11.sp) }
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

        // Quick Starter Prompts
        if (messages.size <= 2) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    AssistChip(
                        onClick = { inputText = "Help me resolve a vector into horizontal and vertical components." },
                        label = { Text("Vector components", fontSize = 11.sp) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { inputText = "How do I choose between the 4 kinematic acceleration equations?" },
                        label = { Text("Choosing Kinematic Formulas", fontSize = 11.sp) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { inputText = "What is the difference between an IPO Chart and a PAC?" },
                        label = { Text("IPO vs PAC Charts", fontSize = 11.sp) }
                    )
                }
                item {
                    AssistChip(
                        onClick = { inputText = "How do I trace a C++ loop to check for an off-by-one error?" },
                        label = { Text("Trace a loop", fontSize = 11.sp) }
                    )
                }
            }
        }

        // Chat Messages List
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                ChatBubble(message = msg)
            }

            if (isLoading) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Indigo400)
                                Text("Preparing a reply...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Input Bar
        Surface(
            modifier = Modifier.fillMaxWidth().imePadding(),
            tonalElevation = 6.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it.take(2_000) },
                    placeholder = { Text("Ask a physics formula or programming question...", fontSize = 13.sp) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_tutor_input_field"),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 3
                )

                IconButton(
                    onClick = {
                        val query = inputText.trim()
                        if (query.isNotBlank() && !isLoading) {
                            val history = messages.filter { !it.isOffline && (it.sender == "USER" || it.sender == "AI") }
                                .takeLast(4).map { it.sender to it.text }
                            val mode = selectedMode
                            inputText = ""
                            messages.add(ChatMessage(id = "msg_${messages.size}", sender = "USER", text = query))
                            isLoading = true

                            coroutineScope.launch {
                                try {
                                    val (isRealAi, responseText) = aiTutorService.askTutor(
                                        studentQuery = query,
                                        mode = mode,
                                        conversationHistory = history
                                    )
                                    messages.add(
                                        ChatMessage(
                                            id = "msg_${messages.size}",
                                            sender = "AI",
                                            text = responseText,
                                            isOffline = !isRealAi
                                        )
                                    )
                                } finally {
                                    isLoading = false
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (inputText.isNotBlank()) Indigo600 else MaterialTheme.colorScheme.surfaceVariant)
                        .testTag("send_ai_query_btn"),
                    enabled = inputText.isNotBlank() && !isLoading
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "Send",
                        tint = if (inputText.isNotBlank()) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val isUser = message.sender == "USER"

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 320.dp),
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = if (isUser) Indigo600 else MaterialTheme.colorScheme.surfaceVariant,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (isUser) Indigo500 else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (!isUser) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Icon(Icons.Default.Psychology, contentDescription = null, tint = Indigo400, modifier = Modifier.size(16.dp))
                        Text(
                            text = when {
                                message.isOffline -> "Saved offline help"
                                message.sender == "WELCOME" -> "StudyForge"
                                else -> "Gemini"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Indigo400
                        )
                    }
                }

                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) Color.White else MaterialTheme.colorScheme.onSurface,
                    lineHeight = 22.sp
                )
            }
        }
    }
}
