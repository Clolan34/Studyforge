package com.example.data

import com.example.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class StudyForgeRepository(context: android.content.Context? = null) {
    private val prefs = context?.applicationContext?.getSharedPreferences("studyforge_state_v1", android.content.Context.MODE_PRIVATE)
    private val moshi = com.squareup.moshi.Moshi.Builder()
        .addLast(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory()).build()
    private inline fun <reified T> readList(key: String, fallback: List<T>): List<T> {
        return try {
            val raw = prefs?.getString(key, null) ?: return fallback
            val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, T::class.java)
            moshi.adapter<List<T>>(type).fromJson(raw) ?: fallback
        } catch (_: Exception) { fallback }
    }
    private inline fun <reified T> writeList(key: String, values: List<T>) {
        val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, T::class.java)
        prefs?.edit()?.putString(key, moshi.adapter<List<T>>(type).toJson(values))?.apply()
    }
    private val activeDays = prefs?.getStringSet("active_days", emptySet())?.toMutableSet() ?: mutableSetOf()
    private fun markActivity() {
        activeDays.add(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()))
        prefs?.edit()?.putStringSet("active_days", activeDays.toSet())?.apply()
        refreshStats()
    }
    private fun refreshStats() {
        val results = _examResults.value
        questionsAnswered.value = results.sumOf { it.correctCount + it.incorrectCount }
        averageScore.value = if (results.isEmpty()) 0.0 else results.map { it.percentage }.average()
        examinationReadiness.value = averageScore.value.toInt().coerceIn(0, 100)
        val latestTopicScores = mutableMapOf<String, Double>()
        results.sortedBy { it.completedAt }.forEach { latestTopicScores.putAll(it.topicAccuracy) }
        topicsMastered.value = latestTopicScores.count { it.value >= 80.0 }
        val date = java.util.Calendar.getInstance()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        if (fmt.format(date.time) !in activeDays) date.add(java.util.Calendar.DAY_OF_YEAR, -1)
        var streak = 0
        while (fmt.format(date.time) in activeDays) {
            streak++
            date.add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        streakDays.value = streak
    }

    private val _completedLessons = MutableStateFlow(prefs?.getStringSet("completed_lessons", emptySet())?.toSet() ?: emptySet<String>())
    val completedLessons = _completedLessons.asStateFlow()
    private val _bookmarks = MutableStateFlow(prefs?.getStringSet("bookmarked_lessons", emptySet())?.toSet() ?: emptySet<String>())
    val bookmarks = _bookmarks.asStateFlow()
    private val _focusMinutes = MutableStateFlow(prefs?.getInt("focus_minutes", 0) ?: 0)
    val focusMinutes = _focusMinutes.asStateFlow()
    private fun actualCourses() = SampleDataSeed.courses.map { c ->
        val modules = if (c.id == "course_physics") SampleDataSeed.physicsModules else SampleDataSeed.programmingModules
        val ids = modules.flatMap { it.lessons }.map { it.id }.toSet()
        c.copy(completedLessons = ids.count { it in _completedLessons.value })
    }
    private val _courses = MutableStateFlow<List<Course>>(actualCourses())
    fun completeLesson(id: String) {
        if (getLesson(id) == null || id in _completedLessons.value) return
        _completedLessons.update { it + id }
        prefs?.edit()?.putStringSet("completed_lessons", _completedLessons.value.toSet())?.apply()
        _courses.value = actualCourses()
        markActivity()
    }
    fun toggleBookmark(id: String) {
        _bookmarks.update { if (id in it) it - id else it + id }
        prefs?.edit()?.putStringSet("bookmarked_lessons", _bookmarks.value.toSet())?.apply()
    }
    fun lessonNotes(id: String): String = prefs?.getString("note_" + id, "") ?: ""
    fun saveLessonNotes(id: String, notes: String) {
        prefs?.edit()?.putString("note_" + id, notes.take(20000))?.apply()
    }
    fun recordFocusSession(minutes: Int) {
        if (minutes !in 1..120) return
        _focusMinutes.update { (it + minutes).coerceAtMost(1000000) }
        prefs?.edit()?.putInt("focus_minutes", _focusMinutes.value)?.apply()
        markActivity()
    }
    val courses: StateFlow<List<Course>> = _courses.asStateFlow()

    private val _questions = MutableStateFlow<List<Question>>(readList("questions", SampleQuestionsSeed.questions))
    val questions: StateFlow<List<Question>> = _questions.asStateFlow()

    private val _flashcards = MutableStateFlow<List<Flashcard>>(readList("flashcards", listOf(
            Flashcard(
                id = "fc_1",
                courseCode = "CSPC 132",
                topic = "Uniform Accelerated Motion",
                category = FlashcardCategory.FORMULA,
                front = "What is the 3rd Kinematic Equation (velocity-displacement) with no time variable?",
                back = "v² = u² + 2as\n\nWhere:\nv = final velocity (m/s)\nu = initial velocity (m/s)\na = acceleration (m/s²)\ns = displacement (m)",
                hint = "Derived from work-energy theorem",
                formula = "v² = u² + 2as"
            ),
            Flashcard(
                id = "fc_2",
                courseCode = "CSPC 132",
                topic = "Scalars and Vectors",
                category = FlashcardCategory.DEFINITION,
                front = "How do you calculate the scalar (dot) product of two vectors A and B?",
                back = "A · B = |A| |B| cos(θ) = (Ax * Bx) + (Ay * By) + (Az * Bz)\n\nNote: If A · B = 0, the two non-zero vectors are perpendicular (orthogonal).",
                hint = "Returns a scalar, not a vector",
                formula = "A · B = |A||B| cos θ"
            ),
            Flashcard(
                id = "fc_3",
                courseCode = "CSPC 132",
                topic = "Velocity-Time Graphs",
                category = FlashcardCategory.CONCEPT,
                front = "What do the SLOPE and AREA under a Velocity-Time graph represent?",
                back = "• Slope (gradient = dv/dt) = Instantaneous Acceleration\n• Area under curve (∫ v dt) = Net Displacement",
                hint = "Think derivatives vs integrals"
            ),
            Flashcard(
                id = "fc_4",
                courseCode = "CSSD 101",
                topic = "Problem Analysis Charts (PAC)",
                category = FlashcardCategory.DEFINITION,
                front = "What are the 4 quadrants of a Problem Analysis Chart (PAC)?",
                back = "1. Given Data (All provided input facts)\n2. Required Results (The desired outputs)\n3. Processing Requirements (Formulas, logic, validations)\n4. Alternative Solutions (Different possible design strategies)",
                hint = "Used before writing any code or flowcharts"
            ),
            Flashcard(
                id = "fc_5",
                courseCode = "CSSD 101",
                topic = "Loops and Repetition",
                category = FlashcardCategory.CODE_SYNTAX,
                front = "What is the fundamental execution difference between a `while` loop and a `do-while` loop in C++?",
                back = "• `while` loop: Pre-test loop. Condition is evaluated BEFORE body runs. Can execute 0 or more times.\n• `do-while` loop: Post-test loop. Condition is checked AFTER body runs. Guaranteed to execute AT LEAST ONCE.",
                hint = "Pre-test vs Post-test"
            ),
            Flashcard(
                id = "fc_6",
                courseCode = "CSSD 101",
                topic = "Functions",
                category = FlashcardCategory.CONCEPT,
                front = "In C++, what is the difference between Pass-by-Value and Pass-by-Reference?",
                back = "• Pass-by-Value (`int x`): A copy of the argument is passed. Modifications inside the function do not affect the original variable.\n• Pass-by-Reference (`int &x`): An alias (memory address) is passed. Modifications inside the function directly change the caller's variable.",
                hint = "Look for the ampersand & symbol"
            )
        )
    ))
    val flashcards: StateFlow<List<Flashcard>> = _flashcards.asStateFlow()

    private val _studyTasks = MutableStateFlow<List<StudyTask>>(readList("tasks", listOf(
            StudyTask("task_1", "Master Vector Component Resolution", "CSPC 132", "Vectors", "LESSON", 20, false, "HIGH"),
            StudyTask("task_2", "Solve 5 Uniform Acceleration Problems", "CSPC 132", "Kinematics", "PRACTICE", 25, false, "HIGH"),
            StudyTask("task_3", "Interactive Physics Lab: Vector Visualizer", "CSPC 132", "Vectors", "LAB", 15, false, "MEDIUM"),
            StudyTask("task_4", "Trace C++ Loop Output in Programming Lab", "CSSD 101", "Loops", "LAB", 20, false, "HIGH"),
            StudyTask("task_5", "Review 10 Spaced Repetition Flashcards", "CSPC 132", "Review", "REVISION", 10, false, "MEDIUM")
        )
    ))
    val studyTasks: StateFlow<List<StudyTask>> = _studyTasks.asStateFlow()

    private val _documents = MutableStateFlow<List<StudyDocument>>(readList("documents", emptyList()))
    val documents: StateFlow<List<StudyDocument>> = _documents.asStateFlow()

    private val _examResults = MutableStateFlow<List<ExamResult>>(readList("exams", emptyList()))
    val examResults: StateFlow<List<ExamResult>> = _examResults.asStateFlow()

    // Analytics state
    val streakDays = MutableStateFlow(0)
    val questionsAnswered = MutableStateFlow(0)
    val averageScore = MutableStateFlow(0.0)
    val topicsMastered = MutableStateFlow(0)
    val examinationReadiness = MutableStateFlow(0)
    val examDate = MutableStateFlow(prefs?.getString("exam_date", null) ?: "Set your exam date")
    init { refreshStats() }

    fun getModulesForCourse(courseId: String): List<CourseModule> {
        val modules = when (courseId) {
            "course_physics" -> SampleDataSeed.physicsModules
            "course_programming" -> SampleDataSeed.programmingModules
            else -> emptyList()
        }
        return modules.map { module -> module.copy(lessons = module.lessons.map {
            it.copy(isCompleted = it.id in _completedLessons.value)
        }) }
    }

    fun getLesson(lessonId: String): Lesson? {
        return SampleLessonsSeed.lessonsMap[lessonId] ?: run {
            // Generate a comprehensive structured lesson if not in the pre-defined map
            val allModules = SampleDataSeed.physicsModules + SampleDataSeed.programmingModules
            for (m in allModules) {
                val found = m.lessons.find { it.id == lessonId }
                if (found != null) {
                    val courseCode = if (m.courseId == "course_physics") "CSPC 132" else "CSSD 101"
                    return Lesson(
                        id = found.id,
                        moduleId = m.id,
                        courseCode = courseCode,
                        title = found.title,
                        moduleTitle = m.title,
                        objectives = m.objectives,
                        explanationText = "# ${found.title}\n\nThis is a generic study outline, not a verified complete lesson for **$courseCode** ($${m.title}).\n\n### Theoretical Foundations:\nMastering ${found.title} requires rigorous attention to core definitions, mathematical formulations, and algorithmic decomposition.\n\n### Analytical Steps:\n1. Establish the known variables and parameters.\n2. Apply the foundational governing equation or logic chart.\n3. Verify units and boundary conditions.\n4. Synthesize your final conclusion.",
                        keyTakeaways = listOf(
                            "Consistent practice reinforces conceptual clarity.",
                            "Review associated formulas and past exam papers.",
                            "Test your understanding with the practice problems below."
                        ),
                        checkQuestion = CheckQuestion(
                            prompt = "Which principle is fundamental to ${found.title}?",
                            options = listOf(
                                "Rigorous boundary analysis & conservation laws",
                                "Arbitrary variable assignment without units",
                                "Ignoring initial conditions",
                                "Skipping problem decomposition"
                            ),
                            correctIndex = 0,
                            explanation = "Academic rigor requires careful boundary condition analysis and respecting conservation laws."
                        ),
                        sourceReference = "StudyForge generic outline — source verification pending"
                    )
                }
            }
            null
        }
    }

    fun toggleTask(taskId: String) {
        _studyTasks.update { list ->
            list.map { if (it.id == taskId) it.copy(isCompleted = !it.isCompleted) else it }
        }
        writeList("tasks", _studyTasks.value)
        markActivity()
    }

    fun addCustomTask(title: String, courseCode: String, topic: String, duration: Int) {
        val newTask = StudyTask(
            id = "task_${System.currentTimeMillis()}",
            title = title,
            courseCode = courseCode,
            topic = topic,
            type = "REVISION",
            durationMinutes = duration,
            isCompleted = false,
            priority = "MEDIUM"
        )
        _studyTasks.update { listOf(newTask) + it }
        writeList("tasks", _studyTasks.value)
    }

    fun recordExamResult(result: ExamResult) {
        if (_examResults.value.any { it.id == result.id }) return
        _examResults.update { listOf(result) + it }
        writeList("exams", _examResults.value)
        markActivity()
    }

    fun reviewFlashcard(cardId: String, rating: ReviewRating) {
        _flashcards.update { list ->
            list.map { card ->
                if (card.id == cardId) {
                    val newRepetitions = if (rating == ReviewRating.AGAIN) 0 else card.repetitions + 1
                    val newInterval = when (rating) {
                        ReviewRating.AGAIN -> 1
                        ReviewRating.GOOD -> (card.intervalDays * card.easeFactor).toInt().coerceIn(1, 365)
                        ReviewRating.EASY -> (card.intervalDays * card.easeFactor * 1.5).toInt().coerceIn(3, 365)
                    }
                    card.copy(
                        repetitions = newRepetitions,
                        intervalDays = newInterval,
                        nextReviewDate = System.currentTimeMillis() + (newInterval * 86400000L)
                    )
                } else card
            }
        }
        writeList("flashcards", _flashcards.value)
        markActivity()
    }

    fun addFlashcard(front: String, back: String, course: String, topic: String) {
        if (front.isBlank() || back.isBlank()) return
        val card = Flashcard(java.util.UUID.randomUUID().toString(), course.trim(), topic.trim(),
            FlashcardCategory.CONCEPT, front.trim(), back.trim())
        _flashcards.update { listOf(card) + it }
        writeList("flashcards", _flashcards.value)
    }

    fun addGeneratedQuestion(question: Question) {
        _questions.update { listOf(question) + it }
        writeList("questions", _questions.value)
    }

    fun addImportedDocument(document: StudyDocument) {
        _documents.update { listOf(document) + it }
        writeList("documents", _documents.value)
    }
    // Compatibility with older callers: do not pretend metadata is a processed document.
    fun addCustomDocument(title: String, courseCode: String, type: String) {
        addImportedDocument(StudyDocument(java.util.UUID.randomUUID().toString(), title, courseCode,
            type, java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()),
            0, DocumentStatus.NEEDS_REVIEW, 0, "Metadata only. Select an actual file to import content.", 0))
    }

    fun updateExamDate(newDate: String) {
        examDate.value = newDate.trim()
        prefs?.edit()?.putString("exam_date", examDate.value)?.apply()
    }
}
