package dev.bbkb.ime.modernlexicon

import android.content.Context
import dev.bbkb.ime.core.engine.Dictionary
import dev.bbkb.ime.core.suggestion.AutoCorrectConfidence
import dev.bbkb.ime.core.suggestion.SuggestedWords
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Merges the extended Russian lexicon into an XT9 suggestion list.
 * Runs on the suggestion thread. Password and no-learn fields must not call [merge].
 */
object ModernLexicon {
    private const val COMMON_PACK = "bbmodern/ru-common.bbd"
    private val cache = ConcurrentHashMap<String, BbdLexicon>()
    private val packs = listOf(
        COMMON_PACK,
        "bbmodern/ru-spelling.bbd",
        "bbmodern/ru-opencorpora.bbd",
        "bbmodern/ru-unimorph.bbd",
        "bbmodern/ru-conversational.bbd",
    )
    private data class ExactEdits(val typed: String, val matches: List<BbdLexicon.Lexeme>)
    @Volatile private var latestExactEdits: ExactEdits? = null

    private val neighbors = mapOf(
        'й' to "цу", 'ц' to "йук", 'у' to "цке", 'к' to "уен", 'е' to "кн",
        'н' to "ег", 'г' to "нш", 'ш' to "гщ", 'щ' to "шз", 'з' to "щх", 'х' to "зъ",
        'ф' to "ыв", 'ы' to "фва", 'в' to "ыап", 'а' to "впр", 'п' to "аро",
        'р' to "пол", 'о' to "рлд", 'л' to "одж", 'д' to "лжэ", 'ж' to "дэ",
        'я' to "чс", 'ч' to "ясм", 'с' to "чми", 'м' to "сит", 'и' to "мть",
        'т' to "иьб", 'ь' to "тбю", 'б' to "ью", 'ю' to "бь",
    )

    @JvmStatic
    fun merge(
        context: Context,
        typed: String?,
        suggestions: ArrayList<SuggestedWords.SuggestedWordInfo>,
        locale: Locale?,
        allowNearbyEdits: Boolean,
    ) {
        if (typed.isNullOrBlank() || typed.length < 2 || typed.any { it.isDigit() }) return
        if (!typed.any { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) return
        try {
            val hits = LinkedHashMap<String, Int>()
            val exactEdits = commonEdits(context, typed)
            for (lexeme in exactEdits) {
                hits[lexeme.word] = lexeme.frequency
            }
            for (pack in packs) {
                val lexicon = load(context, pack) ?: continue
                for (lexeme in lexicon.lookupWithPrefixTypos(typed, 12, neighbors)) {
                    val score = lexeme.frequency + if (lexeme.frequency == 0) 1 else 0
                    hits[lexeme.word] = maxOf(hits[lexeme.word] ?: 0, score)
                }
            }
            val typedNorm = BbdLexicon.normalize(typed)
            val frequencies = HashMap<String, Int>()
            for ((word, frequency) in hits) {
                val key = BbdLexicon.normalize(word)
                frequencies[key] = maxOf(frequencies[key] ?: 0, frequency)
            }
            // The typed string itself is a dictionary word: leave XT9's completion order alone.
            val typedKnown = frequencies.containsKey(typedNorm)
            if (hits.isNotEmpty()) {
                val existing = suggestions.map { it.word.lowercase(locale ?: Locale.ROOT) }.toMutableSet()
                val ranked = hits.entries.sortedWith(
                    compareBy<Map.Entry<String, Int>> { damerau(typedNorm, BbdLexicon.normalize(it.key)) }
                        .thenByDescending { it.value }
                )
                var inserted = 0
                for ((word, frequency) in ranked) {
                    if (inserted >= 8) break
                    val key = word.lowercase(locale ?: Locale.ROOT)
                    if (!existing.add(key)) continue
                    val distance = damerau(typedNorm, BbdLexicon.normalize(word))
                    if (distance > 2 || distance == 0) continue
                    suggestions.add(
                        SuggestedWords.SuggestedWordInfo(
                            word,
                            frequency,
                            2,
                            Dictionary.DICTIONARY_HARDCODED,
                            -1,
                            suggestions.size,
                            null,
                        )
                    )
                    inserted++
                }
            }
            // The mod shows the closest dictionary word first. XT9 often leads with an
            // inflected neighbor (приввет → приедет) while привет sits later or only in the pack.
            if (!typedKnown) promoteClosest(typed, suggestions, frequencies)
            val firstAlternative = suggestions.getOrNull(1)?.let { BbdLexicon.normalize(it.word) }
            if (allowNearbyEdits && locale?.language == "ru" && !typedKnown && exactEdits.isEmpty() &&
                (firstAlternative == null || firstAlternative.length <= typedNorm.length ||
                    !firstAlternative.startsWith(typedNorm))
            ) {
                val nearby = load(context, COMMON_PACK)?.lookupNearbyEdits(typed, neighbors).orEmpty()
                promoteNearbyEdits(typedNorm, suggestions, nearby)
            }
        } catch (ignored: Exception) {
            // A damaged pack must not take down the suggestion thread. "bb" and other short keys included.
        }
    }

    private fun promoteNearbyEdits(
        typed: String,
        suggestions: ArrayList<SuggestedWords.SuggestedWordInfo>,
        nearby: List<BbdLexicon.Lexeme>,
    ) {
        // A kind-0 entry must exist so the normal correction index still refers to a suggestion.
        if (nearby.isEmpty() || suggestions.firstOrNull()?.let {
                it.getKind() == 0 && BbdLexicon.normalize(it.word) == typed
            } != true
        ) return
        var slot = 1
        for (lexeme in nearby) {
            val index = suggestions.indexOfFirst { it.word.equals(lexeme.word, ignoreCase = true) }
            val info = if (index >= slot) {
                suggestions.removeAt(index)
            } else {
                if (index >= 0) continue
                SuggestedWords.SuggestedWordInfo(
                    lexeme.word, lexeme.frequency, 2, Dictionary.DICTIONARY_HARDCODED,
                    -1, suggestions.size, null,
                )
            }
            suggestions.add(slot++, info)
        }
    }

    private fun commonEdits(context: Context, typed: String): List<BbdLexicon.Lexeme> {
        val normalized = BbdLexicon.normalize(typed)
        latestExactEdits?.let { if (it.typed == normalized) return it.matches }
        val lexicon = load(context, COMMON_PACK) ?: return emptyList()
        return try {
            lexicon.lookupExactEdits(normalized).also { latestExactEdits = ExactEdits(normalized, it) }
        } catch (_: java.io.IOException) {
            emptyList()
        }
    }

    @JvmStatic
    fun hasAmbiguousCorrection(context: Context, typed: String, winner: String, locale: Locale): Boolean =
        hasCloseAlternative(typed, winner, locale, commonEdits(context, typed))

    internal fun hasCloseAlternative(
        typed: String,
        winner: String,
        locale: Locale,
        matches: List<BbdLexicon.Lexeme>,
    ): Boolean {
        val winnerKey = BbdLexicon.normalize(winner)
        val winningFrequency = matches.asSequence()
            .filter { BbdLexicon.normalize(it.word) == winnerKey }
            .maxOfOrNull { it.frequency } ?: 0
        // Require a twofold lead over another common word which the space-key rule could commit.
        return matches.any {
            BbdLexicon.normalize(it.word) != winnerKey && it.frequency.toLong() * 2 > winningFrequency &&
                AutoCorrectConfidence.preservingCase(typed, it.word, locale) != null
        }
    }

    /**
     * Closest real words first, lexicon hits before an equally close engine form, then frequency.
     * A longer completion of the typo (здраствуйте) loses to the common word one edit away
     * (здравствуйте) when that word is in the pack.
     */
    internal fun promoteClosest(
        typed: String,
        suggestions: ArrayList<SuggestedWords.SuggestedWordInfo>,
        frequencies: Map<String, Int> = emptyMap(),
    ) {
        if (suggestions.size < 2) return
        val typedNorm = BbdLexicon.normalize(typed)
        val typedEntry = suggestions.firstOrNull {
            BbdLexicon.normalize(it.word) == typedNorm && it.getKind() == 0
        } ?: suggestions.firstOrNull { BbdLexicon.normalize(it.word) == typedNorm }
        val rest = suggestions.filter { it !== typedEntry }
        // прив → привет is a completion. приввет → приедет is not, and that is the list we reorder.
        val leader = rest.firstOrNull() ?: return
        val leaderNorm = BbdLexicon.normalize(leader.word)
        if (leaderNorm.startsWith(typedNorm) && leaderNorm.length > typedNorm.length) return
        val (close, far) = rest.map { it to damerau(typedNorm, BbdLexicon.normalize(it.word)) }
            .partition { it.second <= 2 }
        val orderedClose = close
            .sortedWith(
                compareBy<Pair<SuggestedWords.SuggestedWordInfo, Int>> { it.second }
                    .thenByDescending { frequencies[BbdLexicon.normalize(it.first.word)] ?: 0 }
                    .thenByDescending { if (it.first.sourceDictionary === Dictionary.DICTIONARY_HARDCODED) 1 else 0 }
                    .thenByDescending { it.first.score }
                    .thenBy { it.first.word.length }
            )
        suggestions.clear()
        if (typedEntry != null) suggestions.add(typedEntry)
        for ((word) in orderedClose) suggestions.add(word)
        for ((word) in far) suggestions.add(word)
    }

    /** Insert, delete, substitution, or one adjacent transposition. Longer jumps count as 3. */
    private fun damerau(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 3
        val n = a.length
        val m = b.length
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j
        for (i in 1..n) {
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    dp[i][j] = minOf(dp[i][j], dp[i - 2][j - 2] + 1)
                }
            }
        }
        return dp[n][m].coerceAtMost(3)
    }

    /** Exact matches except for the digit. Read each affected three-letter bucket at most once. */
    internal fun digitVariants(context: Context, typed: String, digit: Int): List<BbdLexicon.Lexeme> {
        val lexicon = load(context, COMMON_PACK) ?: return emptyList()
        val queries = if (digit >= 3) listOf(typed.take(3)) else
            neighbors.keys.map { typed.replaceRange(digit, digit + 1, it.toString()) }
        return try {
            queries.flatMap { lexicon.lookup(it, Int.MAX_VALUE) }.filter {
                it.word.length == typed.length && it.word.regionMatches(0, typed, 0, digit) &&
                    it.word.regionMatches(digit + 1, typed, digit + 1, typed.length - digit - 1)
            }
        } catch (ignored: java.io.IOException) {
            emptyList()
        }
    }

    private fun load(context: Context, asset: String): BbdLexicon? {
        cache[asset]?.let { return it }
        return try {
            val bytes = context.assets.open(asset).use { it.readBytes() }
            BbdLexicon(bytes).also { cache[asset] = it }
        } catch (missing: Exception) {
            null
        }
    }
}
