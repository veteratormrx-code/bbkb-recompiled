package dev.bbkb.ime.core.suggestion

import org.junit.Assert.assertEquals
import dev.bbkb.ime.modernlexicon.BbdLexicon
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class RussianHyphenSuggestionsTest {
    @Test
    fun offersReviewedFormsAndPreservesCase() {
        val pairs = mapOf(
            "чтото" to "что-то", "ктото" to "кто-то", "гдето" to "где-то",
            "както" to "как-то", "ктонибудь" to "кто-нибудь", "чтолибо" to "что-либо",
            "коечто" to "кое-что", "изза" to "из-за", "изпод" to "из-под",
            "всетаки" to "всё-таки", "всётаки" to "всё-таки", "попрежнему" to "по-прежнему",
            "поллитра" to "пол-литра", "Чтото" to "Что-то", "ЧТОТО" to "ЧТО-ТО",
            "ВСЁТАКИ" to "ВСЁ-ТАКИ", "чТоТо" to "чТо-То",
        )
        pairs.forEach { (typed, expected) ->
            assertEquals(typed, expected, RussianHyphenSuggestions.forTypedWord(typed))
        }
    }

    @Test
    fun ignoresValidWordsAndNonmatchingTokens() {
        listOf("пальто", "тесто", "просто", "полчаса", "февраля", "что-то", "кое-что",
            "что то", "чтото2", "чтoто", "чтот", "чтотоx", "чтото.рф").forEach {
            assertNull(it, RussianHyphenSuggestions.forTypedWord(it))
        }
    }

    @Test
    fun shippedLexiconsContainReviewedHyphenFormsWithoutValidSolidCollisions() {
        val packs = File("src/main/assets/bbmodern").listFiles { _, name ->
            name.startsWith("ru-") && name.endsWith(".bbd")
        }.orEmpty().map { BbdLexicon(it.readBytes()) }
        fun containsSpelling(word: String) = packs.any { lexicon ->
            lexicon.lookup(word, Int.MAX_VALUE).any { it.word.equals(word, true) }
        }
        val entries = RussianHyphenSuggestions.WORDS
        assertEquals(emptyList<String>(), entries.values.distinct().filterNot(::containsSpelling))
        // RusSpell includes «поллитра». The reviewed spelling follows the rule пол- before л.
        assertEquals(setOf("поллитра"), entries.keys.filter(::containsSpelling).toSet())
    }

    @Test
    fun spacedFormsRequireAnExactPairAndKeepTheSource() {
        val pairs = listOf(
            Triple("Спроси что ", "нибудь", "что-нибудь"),
            Triple("«КОЕ ", "ЧТО", "КОЕ-ЧТО"),
            Triple("Мы ждём из ", "за", "из-за"),
            Triple("И всё ", "таки", "всё-таки"),
            Triple("найди куда ", "либо", "куда-либо"),
        )
        for ((before, typed, result) in pairs) {
            val match = RussianHyphenSuggestions.forSpacedWords(before, typed)!!
            assertEquals(result, match.replacement())
            assertEquals(before.trimEnd().substringAfterLast(' ').trimStart('«') + " " + typed, match.sourcePhrase())
        }
        for ((before, typed) in listOf(
            "по " to "другому", "во " to "вторых", "что " to "то", "пол " to "часа",
            "что, " to "нибудь", "что\n" to "нибудь", "что  " to "нибудь",
            "latinчто " to "нибудь", "ч то " to "нибудь", "что " to "нибуд",
        )) {
            assertNull("$before$typed", RussianHyphenSuggestions.forSpacedWords(before, typed))
        }
    }
}
