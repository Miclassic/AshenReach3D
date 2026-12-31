package com.ella.ai

import org.junit.Assert.*
import org.junit.Test

class LearningTextProcessorTest {
    @Test fun stripsHtmlAndKeepsReadableText() {
        val clean = LearningTextProcessor.clean("<h1>Topology</h1><script>bad()</script><p>Mesh normals and UV mapping</p>")
        assertTrue(clean.contains("Topology")); assertTrue(clean.contains("Mesh normals")); assertFalse(clean.contains("bad()"))
    }
    @Test fun splitsLargeMaterialWithOverlapAndBoundedChunks() {
        val source = (1..180).joinToString(" ") { "Topology normals UV mesh modeling reference" }
        val chunks = LearningTextProcessor.chunks(source)
        assertTrue(chunks.size > 1); assertTrue(chunks.all { it.length <= 1100 })
    }
    @Test fun tokenizationRemovesDuplicatesAndPunctuation() {
        assertEquals(listOf("mesh", "topology"), LearningTextProcessor.tokens("Mesh, topology! mesh"))
    }
    @Test fun retrievalDropsGenericCreationWordsAndExpandsAnatomicalTermsAcrossLanguages() {
        val tokens = LearningTextProcessor.retrievalTokens("Элла, сделай мне 3D модель человеческого глаза")
        assertTrue(tokens.contains("человеческого"))
        assertTrue(tokens.contains("глаза"))
        assertTrue(tokens.contains("human"))
        assertTrue(tokens.contains("eye"))
        assertFalse(tokens.contains("модель"))
    }
    @Test fun documentLimitIsExplicit() { assertEquals(2 * 1024 * 1024, LearningTextProcessor.MAX_DOCUMENT_CHARS) }
}
