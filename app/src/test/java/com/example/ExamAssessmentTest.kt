package com.example

import com.example.data.ExamAssessment
import com.example.model.*
import org.junit.Assert.*
import org.junit.Test

class ExamAssessmentTest {
    private fun question(id: String = "1", course: String = "CSSD 101", topic: String = "Loops",
                         options: List<String> = emptyList(), answer: Double? = 42.0,
                         correctOption: Int = -1, type: QuestionType = QuestionType.NUMERICAL_PROBLEM) =
        Question(id = id, courseCode = course, topic = topic, type = type, prompt = "Example",
            options = options, correctAnswer = "42", correctOptionIndex = correctOption,
            numericalAnswer = answer, numericalTolerance = 0.05,
            explanation = "Reference", difficulty = DifficultyLevel.LEVEL_2,
            bloomsLevel = "Applying", origin = QuestionOrigin.ADAPTED_PAST_QUESTION)

    @Test fun numericalToleranceAndInvalidInput() {
        val q = question()
        fun response(value: String) = UserQuestionResponse(q.id, enteredTextAnswer = value, isAnswered = true)
        assertTrue(ExamAssessment.isCorrect(q, response("42.04")))
        assertFalse(ExamAssessment.isCorrect(q, response("42.06")))
        assertFalse(ExamAssessment.isCorrect(q, response("NaN")))
        assertFalse(ExamAssessment.isCorrect(q, null))
    }
    @Test fun strictCourseAndTopic() {
        val config = ExamConfiguration(ExamMode.TIMED_MOCK, "CSSD 101", "loop", questionCount = 20)
        val pool = listOf(question(), question("2", "CSPC 132"), question("3", topic = "Arrays"))
        assertEquals(listOf("1"), ExamAssessment.selectQuestions(pool, config).map { it.id })
    }
    @Test fun optionScoring() {
        val q = question(options = listOf("0", "42"), answer = null, correctOption = 1, type = QuestionType.MULTIPLE_CHOICE)
        assertTrue(ExamAssessment.isCorrect(q, UserQuestionResponse(q.id, selectedOptionIndex = 1, isAnswered = true)))
        assertFalse(ExamAssessment.isCorrect(q, UserQuestionResponse(q.id, selectedOptionIndex = 0, isAnswered = true)))
    }
}
