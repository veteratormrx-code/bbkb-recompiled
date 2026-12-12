package dev.bbkb.ime.core.suggestion

import android.content.Context
import com.blackberry.nuanceshim.Xt9KdbVariant
import dev.bbkb.ime.core.engine.Dictionary
import dev.bbkb.ime.core.suggestion.SuggestedWords.SuggestedWordInfo
import dev.bbkb.ime.keyboard.ProximityGrid
import dev.bbkb.ime.modernlexicon.ModernLexicon
import dev.bbkb.ime.modernlexicon.PhrasePredictions
import java.util.Locale

/** One missing boundary or one mistapped number-row key. Suggestions only, never space commits. */
internal object TypingSlipSuggestions {
    private const val RU = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
    private const val EN = "abcdefghijklmnopqrstuvwxyz"

    @JvmStatic
    fun find(context: Context?, typed: String, locale: Locale?, grid: ProximityGrid?, before: String?): String? {
        if (context == null || typed.length !in 4..32) return null
        val alphabet = when (locale?.language) {
            "ru" -> RU
            "en" -> EN
            else -> return null
        }
        // A punctuation boundary in an address or identifier can restart composing.
        val previous = before?.lastOrNull()
        if (previous != null && (previous.isLetterOrDigit() || previous in "@./#_\\-':")) return null
        var digit = -1
        for ((i, c) in typed.withIndex()) {
            if (c in '0'..'9') {
                if (digit != -1 || i == 0 || i == typed.lastIndex) return null
                digit = i
            } else if (c.lowercaseChar() !in alphabet || (i > 0 && c.isUpperCase())) return null
        }
        val lower = typed.lowercase(Locale.ROOT)
        val evidence = PhrasePredictions.evidence(context)
        if (digit >= 0) {
            val letter = digitReplacement(context, lower, digit, alphabet, evidence, grid) ?: return null
            return typed.replaceRange(digit, digit + 1, letter.toString())
        }

        if (evidence.frequency(lower) > 0) return null
        var split = -1
        var bestScore = 0
        for (i in 1 until lower.length) {
            val left = lower.substring(0, i)
            val right = lower.substring(i)
            val pair = evidence.pairCount(left, right)
            val weaker = minOf(evidence.frequency(left), evidence.frequency(right))
            // Require direct phrase evidence for short parts. Two frequent longer
            // words can be a useful new pairing even when the corpus lacks the pair.
            if (pair == 0 && (i < 3 || right.length < 3 || weaker < 5)) continue
            val score = pair.coerceAtMost(10000) * 1000 + weaker.coerceAtMost(999)
            if (score > bestScore) {
                split = i
                bestScore = score
            } else if (score == bestScore) split = -1
        }
        return if (split < 0) null else typed.substring(0, split) + " " + typed.substring(split)
    }

    private fun digitReplacement(
        context: Context, lower: String, index: Int, alphabet: String,
        evidence: PhrasePredictions.Loaded, grid: ProximityGrid?
    ): Char? {
        var best: Char? = null
        var bestNearby = false
        var bestFrequency = 0
        fun consider(letter: Char, frequency: Int, threshold: Int) {
            if (frequency <= 0) return
            val nearby = grid?.isBelowDigit(lower[index].code, letter.code) == true
            if (!nearby && (bestNearby || frequency < threshold)) return
            if ((nearby && !bestNearby) || frequency > bestFrequency) {
                best = letter
                bestNearby = nearby
                bestFrequency = frequency
            } else if (frequency == bestFrequency) best = null
        }
        for (letter in alphabet) {
            val word = lower.replaceRange(index, index + 1, letter.toString())
            consider(letter, evidence.frequency(word), 5)
        }
        // Sparse phrase data can miss ordinary inflections. Use the local frequency
        // packs only on a miss; the two packs' counts use different scales.
        if (bestFrequency == 0 && lower.length >= 5) {
            if (alphabet == RU) {
                for (hit in ModernLexicon.digitVariants(context, lower, index)) {
                    consider(hit.word[index], hit.frequency, 100)
                }
            } else {
                for (letter in alphabet) {
                    val word = lower.replaceRange(index, index + 1, letter.toString())
                    consider(letter, Xt9KdbVariant.wordZipf10(word), 35)
                }
            }
        }
        return best
    }

    /** Keep the literal and any macro/auto-correction in their original slots. */
    @JvmStatic
    fun merge(words: ArrayList<SuggestedWordInfo>, typed: String, replacement: String, willAutoCorrect: Boolean) {
        val slot = if (willAutoCorrect) 2 else 1
        if (willAutoCorrect && (words.size < 2 || !words[0].isKind(0))) return
        if (words.isEmpty() || !words[0].isKind(0)) {
            words.add(0, SuggestedWordInfo(typed, Int.MAX_VALUE, 0, Dictionary.DICTIONARY_USER_TYPED, -1, -1, null))
        }
        if (words.indices.any { (it < slot || words[it].isKind(7)) && words[it].word.equals(replacement, true) }) return
        words.removeAll { it.word.equals(replacement, true) }
        words.add(slot, SuggestedWordInfo(replacement, 0, 2 or SuggestedWordInfo.FLAG_TYPING_SLIP,
            Dictionary.DICTIONARY_HARDCODED, -1, slot, null, typed))
    }
}
