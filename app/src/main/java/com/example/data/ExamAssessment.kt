package com.example.data

import com.example.model.*
import kotlin.math.abs

/** Deterministic scoring for objective questions; free-form essays are not auto-graded. */
object ExamAssessment {
    fun selectQuestions(questions: List<Question>, config: ExamConfiguration): List<Question> =
        questions.filter { q ->
            (config.courseCode.isBlank() || q.courseCode.equals(config.courseCode.trim(), ignoreCase = true)) &&
            (config.topic.isNullOrBlank() || q.topic.contains(config.topic.trim(), ignoreCase = true)) &&
            (config.difficulty == null || q.difficulty == config.difficulty) &&
            (config.mode != ExamMode.PAST_QUESTIONS || q.origin != QuestionOrigin.AI_GENERATED) &&
            (config.mode != ExamMode.HARVARD_CHALLENGE || q.difficulty == DifficultyLevel.LEVEL_4) &&
            q.type != QuestionType.ESSAY_EXPLANATION &&
            (q.options.isEmpty() || q.correctOptionIndex in q.options.indices)
        }.distinctBy { it.id }

    fun isCorrect(q: Question, response: UserQuestionResponse?): Boolean {
        if (response == null || !response.isAnswered || q.type == QuestionType.ESSAY_EXPLANATION) return false
        if (q.options.isNotEmpty()) return q.correctOptionIndex in q.options.indices && response.selectedOptionIndex == q.correctOptionIndex
        val numeric = q.numericalAnswer
        if (numeric != null) {
            val entered = response.enteredTextAnswer.trim().toDoubleOrNull() ?: return false
            return entered.isFinite() && numeric.isFinite() && abs(entered - numeric) <= q.numericalTolerance.coerceAtLeast(0.0) + 1e-10
        }
        fun normalized(value: String) = value.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
        return response.enteredTextAnswer.isNotBlank() && normalized(response.enteredTextAnswer) == normalized(q.correctAnswer)
    }
}
