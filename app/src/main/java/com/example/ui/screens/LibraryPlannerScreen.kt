package com.example.ui.screens

import android.widget.Toast
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.graphics.pdf.PdfRenderer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.StudyForgeRepository
import com.example.model.DocumentStatus
import com.example.model.StudyDocument
import com.example.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryPlannerScreen(
    repository: StudyForgeRepository
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val documents by repository.documents.collectAsState()
    val tasks by repository.studyTasks.collectAsState()
    val examDate by repository.examDate.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var isGridView by remember { mutableStateOf(false) }

    var showUploadDialog by remember { mutableStateOf(false) }
    var showAddTaskDialog by remember { mutableStateOf(false) }
    var previewDocument by remember { mutableStateOf<StudyDocument?>(null) }
    var importCourse by remember { mutableStateOf("CSPC 132") }
    var importing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val course = importCourse
            importing = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { readStudyDocument(context, uri, course) }
                }
                importing = false
                result.onSuccess { repository.addImportedDocument(it); showUploadDialog = false
                    Toast.makeText(context, "File added to your study library", Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(context, "Could not import file: " + (it.message ?: "Unknown error"), Toast.LENGTH_LONG).show() }
            }
        }
    }

    val filteredDocuments = remember(searchQuery, documents) {
        if (searchQuery.isBlank()) documents
        else documents.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
            it.courseCode.contains(searchQuery, ignoreCase = true) ||
            it.summary.contains(searchQuery, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("library_planner_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Study Library & Academic Documents",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Lecture notes, textbooks, slides, assignments, and past examination papers",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(4.dp))

            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color.Transparent
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Uploaded Materials (${documents.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Study Timetable & Milestones") })
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (selectedTab == 0) {
                // Search & Filter Toolbar
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search documents (PDF, TXT)...") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear")
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        )

                        IconButton(onClick = { isGridView = !isGridView }) {
                            Icon(
                                imageVector = if (isGridView) Icons.Default.ViewList else Icons.Default.GridView,
                                contentDescription = "Toggle View",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = { showUploadDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryIndigo),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Upload", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Drag-and-Drop / Quick Upload Zone Banner
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { showUploadDialog = true },
                        shape = RoundedCornerShape(16.dp),
                        color = PrimaryIndigo.copy(alpha = 0.08f),
                        border = androidx.compose.foundation.BorderStroke(1.5.dp, PrimaryIndigo.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(PrimaryIndigo.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.CloudUpload, contentDescription = null, tint = PrimaryIndigo)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Upload Lecture Notes, Slides, or Past Papers",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Import PDF and plain-text files from your device.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Document items
                items(filteredDocuments, key = { it.id }) { doc ->
                    DocumentCard(
                        doc = doc,
                        onPreviewClick = { previewDocument = doc },
                        onDownloadClick = {
                            try {
                                val uri = Uri.parse(requireNotNull(doc.sourceUri))
                                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,
                                    if (doc.fileType == "PDF") "application/pdf" else "text/plain")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                            } catch (_: Exception) {
                                Toast.makeText(context, "No compatible viewer or file is unavailable", Toast.LENGTH_LONG).show()
                            }
                        },
                        onGenerateLessonsClick = {
                            Toast.makeText(context, "Automatic lesson extraction is not available yet", Toast.LENGTH_SHORT).show()
                        },
                        onGenerateQuestionsClick = {
                            Toast.makeText(context, "Automatic question extraction is not available yet", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            } else {
                // Study Timetable & Planner
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(ErrorRed.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Event, contentDescription = null, tint = ErrorRed)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Upcoming University Examination Milestone", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(examDate, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Active Revision Milestones", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Button(
                            onClick = { showAddTaskDialog = true },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryIndigo),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add Task", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add Task", fontSize = 12.sp)
                        }
                    }
                }

                items(tasks, key = { it.id }) { task ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Checkbox(
                                checked = task.isCompleted,
                                onCheckedChange = { repository.toggleTask(task.id) }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (task.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${task.courseCode} • ${task.durationMinutes} min • Priority: ${task.priority}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Import real files with Android's document picker.
    if (showUploadDialog) {
        AlertDialog(
            onDismissRequest = { if (!importing) showUploadDialog = false },
            title = { Text("Import study document") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Choose a course, then select a PDF or TXT file. PDF page counts and plain-text previews are read from the actual file; AI extraction is not connected.")
                    OutlinedTextField(importCourse, { importCourse = it }, label = { Text("Course code") }, singleLine = true)
                    if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = { picker.launch(arrayOf("application/pdf", "text/plain")) },
                    enabled = !importing && importCourse.isNotBlank()) { Text("Choose file") }
            },
            dismissButton = { TextButton(onClick = { showUploadDialog = false }, enabled = !importing) { Text("Cancel") } }
        )
    }

    // Add Milestone Task Dialog
    if (showAddTaskDialog) {
        var taskTitle by remember { mutableStateOf("") }
        var taskTopic by remember { mutableStateOf("Vectors") }
        var taskCourse by remember { mutableStateOf("CSPC 132") }

        AlertDialog(
            onDismissRequest = { showAddTaskDialog = false },
            title = { Text("Add Revision Milestone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = taskTitle,
                        onValueChange = { taskTitle = it },
                        label = { Text("Milestone Task (e.g. Master Torricelli's equation)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = taskTopic,
                        onValueChange = { taskTopic = it },
                        label = { Text("Topic Area") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (taskTitle.isNotBlank()) {
                            repository.addCustomTask(taskTitle, taskCourse, taskTopic, 20)
                            showAddTaskDialog = false
                        }
                    }
                ) {
                    Text("Add Task")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTaskDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Document Viewer / Preview Dialog
    previewDocument?.let { doc ->
        AlertDialog(
            onDismissRequest = { previewDocument = null },
            title = {
                Column {
                    Text(doc.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${doc.courseCode} • ${doc.fileType}", style = MaterialTheme.typography.labelSmall, color = PrimaryIndigo)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("File information / text preview:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(doc.summary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Import details:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    Text("• Automatic topic extraction not available", style = MaterialTheme.typography.bodySmall)
                    Text(if (doc.fileType == "PDF") "• ${doc.pageCount} PDF pages" else "• Plain-text file", style = MaterialTheme.typography.bodySmall)
                    Text("• Status: ${doc.status.name}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = { previewDocument = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun DocumentCard(
    doc: StudyDocument,
    onPreviewClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onGenerateLessonsClick: () -> Unit,
    onGenerateQuestionsClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "${doc.courseCode} • ${doc.fileType}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = SuccessGreen.copy(alpha = 0.15f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(12.dp))
                        Text(
                            text = doc.status.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = SuccessGreen
                        )
                    }
                }
            }

            Text(
                text = doc.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = doc.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (doc.fileType == "PDF") "${doc.pageCount} pages • Imported" else "Text preview • Imported",
                    style = MaterialTheme.typography.labelSmall,
                    color = BrightBlue,
                    fontWeight = FontWeight.SemiBold
                )

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onPreviewClick, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Visibility, contentDescription = "Preview", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDownloadClick, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Download, contentDescription = "Open original file", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onGenerateQuestionsClick, enabled = false, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Quiz, contentDescription = "Generate Questions", tint = PrimaryIndigo, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

private fun readStudyDocument(context: android.content.Context, uri: Uri, course: String): StudyDocument {
    val resolver = context.contentResolver
    var name = "Study document"
    var size = -1L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val si = c.getColumnIndex(OpenableColumns.SIZE)
            if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
            if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
        }
    }
    require(size <= 25L * 1024 * 1024) { "File exceeds 25 MB" }
    val mime = resolver.getType(uri)
    val pdf = mime == "application/pdf" || name.endsWith(".pdf", ignoreCase = true)
    require(pdf || mime == "text/plain" || name.endsWith(".txt", ignoreCase = true)) { "Only PDF and TXT are supported" }
    var pages = 0
    val summary = if (pdf) {
        val descriptor = requireNotNull(resolver.openFileDescriptor(uri, "r")) { "Cannot read PDF" }
        if (descriptor.statSize > 25L * 1024 * 1024) { descriptor.close(); error("File exceeds 25 MB") }
        // PdfRenderer owns the descriptor after successful construction.
        val renderer = try { PdfRenderer(descriptor) } catch (e: Exception) { descriptor.close(); throw e }
        renderer.use { pages = it.pageCount }
        "PDF imported with $pages pages. Open the original to read it. Text extraction and AI indexing are not available yet."
    } else {
        requireNotNull(resolver.openInputStream(uri)) { "Cannot read text file" }.bufferedReader(Charsets.UTF_8).use { reader ->
            val chars = CharArray(4000)
            val count = reader.read(chars)
            if (count > 0) String(chars, 0, count) else "Empty text file"
        }
    }
    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return StudyDocument(java.util.UUID.randomUUID().toString(), name, course.trim(), if (pdf) "PDF" else "TXT",
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()),
        pages, DocumentStatus.READY, 0, summary, 0, uri.toString())
}
