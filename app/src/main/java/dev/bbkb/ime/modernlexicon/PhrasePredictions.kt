package dev.bbkb.ime.modernlexicon

import android.content.Context
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Next-word table. A key is one previous word (bigram) or two previous words (trigram).
 * Counts from later shards are kept: the loader sums them instead of keeping the first row.
 */
object PhrasePredictions {
    const val PREF_BILINGUAL = "pref_bilingual_ru_en"
    data class Choice(val word: String, val count: Int)

    private val tables = AtomicReference<Loaded?>()
    private val wordPattern = Regex("[\\p{L}\\p{M}]+(?:['’‐-][\\p{L}\\p{M}]+)*")
    private val sentenceSeparators = charArrayOf('.', '!', '?', '…', '\n', '\r')

    @JvmStatic
    fun nextWords(context: Context, contextBefore: String?, locale: Locale?): List<String> {
        ensureLoaded(context)
        val tokens = tokenize(contextBefore, locale)
        if (tokens.isEmpty()) return starterWords(locale, contextBefore)
        return rank(tokens, checkNotNull(tables.get()).phrases)
    }

    @JvmStatic
    fun crossScriptCompletions(context: Context, typed: String, locale: Locale?): List<String> {
        if (typed.length < 2 || typed.length > 32) return emptyList()
        val prefix = typed.lowercase(Locale.ROOT)
        val language = when {
            locale?.language == "ru" && prefix.all { it in 'a'..'z' } -> "en"
            locale?.language == "en" && prefix.all { it in 'а'..'я' || it == 'ё' } -> "ru"
            else -> return emptyList()
        }
        ensureLoaded(context)
        return tables.get()?.commonWords?.get(language).orEmpty().asSequence()
            .filter { it.length > prefix.length && it.startsWith(prefix, ignoreCase = true) }
            .take(4)
            .toList()
    }

    @JvmStatic
    fun otherLanguageStarters(context: Context, contextBefore: String?, locale: Locale?): List<String> {
        val other = when (locale?.language) {
            "ru" -> Locale.ENGLISH
            "en" -> Locale.forLanguageTag("ru")
            else -> return emptyList()
        }
        if (!startsSentence(contextBefore)) return emptyList()
        ensureLoaded(context)
        return starterWords(other, contextBefore).take(3)
    }

    /** Most common continuations, used when the field has no previous word yet. */
    private fun starterWords(locale: Locale?, contextBefore: String?): List<String> {
        val lang = if (locale?.language == "ru") "ru" else "en"
        val words = tables.get()?.commonWords?.get(lang).orEmpty().take(8)
        if (!startsSentence(contextBefore)) return words
        val cmp = locale ?: Locale.ROOT
        return words.map { word -> word.replaceFirstChar { it.titlecase(cmp) } }
    }

    private fun startsSentence(contextBefore: String?): Boolean {
        if (contextBefore.isNullOrBlank()) return true
        val end = contextBefore.trimEnd().lastOrNull() ?: return true
        return end in sentenceSeparators
    }

    private fun ensureLoaded(context: Context) {
        if (tables.get() != null) return
        tables.compareAndSet(null, load(context))
    }

    internal fun rank(tokens: List<String>, map: Map<String, List<Choice>>): List<String> {
        if (tokens.isEmpty()) return emptyList()
        val trigram = if (tokens.size >= 2) map[tokens.takeLast(2).joinToString(" ")] else null
        val bigram = map[tokens.last()]
        return sequenceOf(trigram, bigram)
            .filterNotNull()
            .flatMap { it.sortedByDescending(Choice::count).asSequence() }
            .map(Choice::word)
            .distinct()
            .take(8)
            .toList()
    }

    internal fun tokenize(text: String?, locale: Locale?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val sentence = text.substring(text.lastIndexOfAny(sentenceSeparators) + 1)
        val normalized = sentence.lowercase(locale ?: Locale.ROOT).replace('ё', 'е')
        return wordPattern.findAll(normalized).map { it.value }.toList().takeLast(2)
    }

    internal fun topWords(counts: Map<String, Int>, limit: Int = 8): List<String> {
        return counts.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    internal fun evidence(context: Context): Loaded {
        ensureLoaded(context)
        return checkNotNull(tables.get())
    }

    // Retain the counts already computed for starters. Looking up a split or a single
    // letter replacement must not change the live XT9 selection list.
    internal class Loaded(
        val phrases: Map<String, List<Choice>>,
        val commonWords: Map<String, List<String>>,
        private val counts: Map<String, Int>
    ) {
        fun frequency(word: String): Int =
            (counts[word] ?: 0) + (phrases[word]?.sumOf(Choice::count) ?: 0)

        fun pairCount(left: String, right: String): Int =
            (phrases[left]?.firstOrNull { it.word == right }?.count ?: 0) +
                (phrases["$left $right"]?.sumOf(Choice::count) ?: 0)
    }

    private fun load(context: Context): Loaded {
        val out = HashMap<String, List<Choice>>()
        val starters = HashMap<String, List<String>>()
        val wordCounts = HashMap<String, Int>()
        for ((name, lang) in listOf("bbmodern/phrases-ru.idx" to "ru", "bbmodern/phrases-en.idx" to "en")) {
            val counts = HashMap<String, Int>()
            try {
                context.assets.open(name).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val tab = line.indexOf('\t')
                        if (tab <= 0) return@forEach
                        val key = line.substring(0, tab)
                        val choices = line.substring(tab + 1).split('|').mapNotNull { piece ->
                            val colon = piece.lastIndexOf(':')
                            if (colon <= 0) return@mapNotNull null
                            val word = piece.substring(0, colon)
                            val count = piece.substring(colon + 1).toIntOrNull() ?: return@mapNotNull null
                            if (word.isEmpty()) null else Choice(word, count)
                        }
                        if (choices.isEmpty()) return@forEach
                        out[key] = choices
                        for (choice in choices) counts.merge(choice.word, choice.count, Int::plus)
                    }
                }
            } catch (ignored: Exception) {
                // Optional asset.
            }
            starters[lang] = topWords(counts, 8192)
            wordCounts.putAll(counts)
        }
        return Loaded(out, starters, wordCounts)
    }
}
