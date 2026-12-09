package com.readforge.app.narration

import java.text.BreakIterator
import java.util.Locale

internal data class NarrationSentence(val text: String, val chunks: List<String>)

internal object NarrationText {
    private const val chunkLimit = 2600

    fun sentences(page: String, locale: Locale = Locale.getDefault()): List<NarrationSentence> {
        if (page.isBlank()) return emptyList()
        val result=mutableListOf<NarrationSentence>()
        // Blank lines are hard paragraph boundaries even if an extracted page has no punctuation.
        for(paragraph in page.split(Regex("\\r?\\n\\s*\\r?\\n")).filter { it.isNotBlank() }) {
            val source=paragraph.trim()
            val breaker=BreakIterator.getSentenceInstance(locale).apply { setText(source) }
            var start=breaker.first()
            var next=breaker.next()
            while(next!=BreakIterator.DONE) {
                val text=source.substring(start,next).trim()
                if(text.isNotEmpty())result+=NarrationSentence(text,chunks(text))
                start=next;next=breaker.next()
            }
        }
        return result
    }

    private fun chunks(text: String): List<String> {
        if(text.length<=chunkLimit)return listOf(text)
        val pieces=mutableListOf<String>()
        var from=0
        while(from<text.length){
            var until=(from+chunkLimit).coerceAtMost(text.length)
            if(until<text.length){
                val split=text.lastIndexOfAny(charArrayOf(' ','\n','\t'),until)
                if(split>from+chunkLimit/2)until=split
                else if(text[until].isLowSurrogate()&&text[until-1].isHighSurrogate())until--
            }
            pieces+=text.substring(from,until).trim()
            from=until
            while(from<text.length&&text[from].isWhitespace())from++
        }
        return pieces.filter { it.isNotEmpty() }
    }
}
