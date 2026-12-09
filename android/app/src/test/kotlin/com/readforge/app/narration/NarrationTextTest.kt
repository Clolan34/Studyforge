package com.readforge.app.narration

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class NarrationTextTest {
    @Test fun blankPagesDoNotCreateFakeNarration(){
        assertTrue(NarrationText.sentences("  \n\n   ").isEmpty())
    }

    @Test fun maintainsParagraphBoundariesAndExactTextForHighlighting(){
        val page="Ideas and their evidence.\nA second sentence!\n\nNext heading\n\nAn unpunctuated last paragraph"
        val out=NarrationText.sentences(page, Locale.ENGLISH)
        assertEquals(listOf("Ideas and their evidence.","A second sentence!","Next heading","An unpunctuated last paragraph"),out.map { it.text })
        assertEquals(out.map{it.text},out.flatMap { it.chunks })
    }

    @Test fun veryLongSingleSentenceSplitsWithoutLosingCharacters(){
        val page="x".repeat(2599)+"🧠"+"z".repeat(3800)
        val sentence=NarrationText.sentences(page, Locale.ENGLISH).single()
        assertTrue(sentence.chunks.size>1)
        assertTrue(sentence.chunks.all { it.length<=2600 })
        assertEquals(page,sentence.chunks.joinToString(""))
        assertFalse(sentence.chunks.any { it.first().isLowSurrogate()||it.last().isHighSurrogate() })
    }
}
