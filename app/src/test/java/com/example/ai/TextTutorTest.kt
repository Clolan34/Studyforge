package com.example.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTutorTest {
    @Test fun offlineMatchesSupportedTopics() {
        assertEquals(OfflineTutorTopic.VECTORS, offlineTutorTopic("Resolve a vector into components."))
        assertEquals(OfflineTutorTopic.KINEMATICS, offlineTutorTopic("Which kinematics equation should I use?"))
        assertEquals(OfflineTutorTopic.LOOPS, offlineTutorTopic("Trace a C++ for loop."))
        assertEquals(OfflineTutorTopic.PAC_IPO, offlineTutorTopic("Compare an IPO chart to a PAC."))
    }

    @Test fun offlineDoesNotTreatCommonWordsAsTopics() {
        assertEquals(OfflineTutorTopic.UNSUPPORTED, offlineTutorTopic("Find a formula for simple interest."))
        assertEquals(OfflineTutorTopic.UNSUPPORTED, offlineTutorTopic("Explain C++ arrays."))
        assertEquals(OfflineTutorTopic.UNSUPPORTED, offlineTutorTopic("How should I format the result?"))
    }

    @Test fun contextIncludesModeAndRecentRealDialogue() {
        val prompt = buildTextTutorPrompt(
            "What should I do next?",
            TutorMode.SOCRATIC_HINT,
            "CSSD 101",
            listOf(
                "WELCOME" to "Do not send this greeting",
                "USER" to "Oldest dialogue",
                "AI" to "First retained response",
                "USER" to "Second question",
                "AI" to "Second response",
                "USER" to "Third question"
            )
        )
        assertTrue(prompt.contains(TutorMode.SOCRATIC_HINT.systemPersona))
        assertTrue(prompt.contains("COURSE CONTEXT: CSSD 101"))
        assertTrue(prompt.contains("AI: First retained response"))
        assertTrue(prompt.endsWith("STUDENT QUESTION: What should I do next?\n"))
        assertFalse(prompt.contains("Do not send this greeting"))
        assertFalse(prompt.contains("Oldest dialogue"))
    }
}
