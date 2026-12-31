package com.ella.ai

import java.util.Locale

/**
 * Small deterministic normalizer for matching short Russian/English memory queries.
 * It is intentionally conservative: it normalizes common inflectional endings,
 * not arbitrary words or semantic synonyms.
 */
internal object MemoryTextMatcher {
    private val tokenPattern = Regex("[^\\p{L}\\p{N}]+")
    private val ignored = setOf(
        "и", "в", "во", "на", "для", "с", "со", "по", "из", "к", "ко", "у",
        "о", "об", "от", "до", "за", "под", "над", "при", "это", "как", "что",
        "мне", "мой", "моя", "мои", "мое", "учитывая", "учетом", "пожалуйста",
        "the", "a", "an", "and", "or", "for", "with", "of", "to", "my", "please"
    )

    private val russianSuffixes = listOf(
        "иями", "ями", "ами", "иями", "ового", "евыми", "овыми",
        "ьев", "иями", "иях", "иях", "иями", "иями",
        "ого", "ему", "ому", "его", "ыми", "ими", "ать", "ять",
        "иях", "иях", "ах", "ях", "ам", "ям", "ов", "ев", "ей",
        "ую", "юю", "ая", "яя", "ое", "ее", "ые", "ие",
        "ый", "ий", "ой", "ых", "их", "ую", "юю",
        "а", "я", "ы", "и", "е", "о", "у", "ю", "ь"
    ).distinct().sortedByDescending { it.length }

    private val normalizedIgnored = ignored + setOf("мен", "созда", "пожал", "учитыва", "учетом")
    private val englishSuffixes = listOf("ies", "ing", "ed", "es", "s")

    fun tokens(text: String): Set<String> = text.lowercase(Locale.ROOT)
        .split(tokenPattern)
        .asSequence()
        .filter { it.length >= 2 && it !in ignored }
        .map(::stem)
        .filter { it.length >= 2 && it !in normalizedIgnored }
        .toSet()

    fun score(query: String, candidate: String): Int {
        val queryTokens = tokens(query)
        if (queryTokens.isEmpty()) return 0
        return queryTokens.intersect(tokens(candidate)).size
    }

    private fun stem(token: String): String {
        if (token.any { it in 'а'..'я' || it == 'ё' }) {
            for (suffix in russianSuffixes) {
                if (token.length - suffix.length >= 3 && token.endsWith(suffix)) {
                    return token.dropLast(suffix.length)
                }
            }
            return token
        }
        for (suffix in englishSuffixes) {
            if (token.length - suffix.length >= 3 && token.endsWith(suffix)) {
                return when (suffix) {
                    "ies" -> token.dropLast(3) + "y"
                    else -> token.dropLast(suffix.length)
                }
            }
        }
        return token
    }
}
