package dev.bbkb.ime.core.suggestion;

import dev.bbkb.ime.core.engine.Dictionary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Exact matches for common Russian forms typed without their internal hyphen. */
final class RussianHyphenSuggestions {
    record Match(String replacement, String sourcePhrase) {}
    // Checked against the shipped lexicons for both the hyphen and solid spellings.
    // The XT9 spelling check also accepts many of these spellings without the hyphen.
    static final Map<String, String> WORDS = index(
            "что-то", "кто-то", "где-то", "как-то", "куда-то", "когда-то", "почему-то",
            "зачем-то", "откуда-то",
            "что-нибудь", "кто-нибудь", "как-нибудь", "где-нибудь", "когда-нибудь", "куда-нибудь",
            "что-либо", "кто-либо", "где-либо", "когда-либо", "куда-либо",
            "кое-что", "кое-кто", "кое-как", "кое-где", "кое-куда",
            "из-за", "из-под", "по-прежнему", "по-моему", "по-разному",
            "во-первых", "во-вторых", "пол-литра", "всё-таки");

    private RussianHyphenSuggestions() {
    }

    private static Map<String, String> index(String... words) {
        Map<String, String> bySolidSpelling = new HashMap<>();
        for (String word : words) {
            if (!word.matches("[а-яё]+-[а-яё]+")
                    || bySolidSpelling.putIfAbsent(word.replace("-", ""), word) != null) {
                throw new IllegalArgumentException("Invalid or ambiguous hyphen suggestion: " + word);
            }
        }
        if (bySolidSpelling.putIfAbsent("всетаки", "всё-таки") != null) {
            throw new IllegalArgumentException("Ambiguous hyphen suggestion: всетаки");
        }
        return java.util.Collections.unmodifiableMap(bySolidSpelling);
    }

    static String forTypedWord(String typed) {
        String lower = typed.toLowerCase(Locale.ROOT);
        String word = WORDS.get(lower);
        if (word == null || lower.length() != typed.length()) return null;
        if (typed.equals(lower)) return word;
        int hyphen = word.indexOf('-');
        StringBuilder cased = new StringBuilder(word);
        for (int i = 0; i < typed.length(); i++) {
            int position = i < hyphen ? i : i + 1;
            if (Character.isUpperCase(typed.charAt(i))) {
                cased.setCharAt(position, Character.toUpperCase(word.charAt(position)));
            }
        }
        return cased.toString();
    }

    static Match forSpacedWords(String before, String typed) {
        if (before == null || !before.endsWith(" ") || typed.isEmpty()) return null;
        int end = before.length() - 1;
        int start = end;
        while (start > 0 && isRussianLetter(before.charAt(start - 1))) start--;
        if (start == end || (start > 0 && isWordPart(before.codePointBefore(start)))) return null;
        String left = before.substring(start, end);
        String replacement = forTypedWord(left + typed);
        if (replacement == null || replacement.indexOf('-') != left.length()) return null;
        String lower = replacement.toLowerCase(Locale.ROOT);
        // Separate «-то», «по-» and «во-» also form valid phrases, e.g. «что то был он».
        if (!lower.endsWith("-нибудь") && !lower.endsWith("-либо") && !lower.startsWith("кое-")
                && !lower.equals("из-за") && !lower.equals("из-под")
                && !lower.equals("всё-таки") && !lower.equals("пол-литра")) return null;
        return new Match(replacement, left + " " + typed);
    }

    private static boolean isRussianLetter(char ch) {
        return (ch >= 'а' && ch <= 'я') || (ch >= 'А' && ch <= 'Я') || ch == 'ё' || ch == 'Ё';
    }

    private static boolean isWordPart(int cp) {
        return Character.isLetterOrDigit(cp) || cp == '-' || cp == '_' || cp == '\'';
    }

    static void merge(ArrayList<SuggestedWords.SuggestedWordInfo> words,
            Match match, boolean show, boolean willAutoCorrect) {
        String replacement = match.replacement();
        boolean macroMatches = false;
        for (int i = words.size() - 1; i >= 0; i--) {
            SuggestedWords.SuggestedWordInfo candidate = words.get(i);
            if (!matches(candidate.word, replacement)) continue;
            if (candidate.isKind(7)) {
                macroMatches = true;
            } else {
                words.remove(i);
            }
        }
        if (!show || macroMatches) return;
        int slot = willAutoCorrect ? 2 : 1;
        words.add(slot, new SuggestedWords.SuggestedWordInfo(replacement, 0,
                2 | SuggestedWords.SuggestedWordInfo.FLAG_MANUAL_HYPHEN,
                Dictionary.DICTIONARY_HARDCODED, -1, slot, null, match.sourcePhrase()));
    }

    private static boolean matches(String word, String replacement) {
        return word.equalsIgnoreCase(replacement)
                || "всё-таки".equalsIgnoreCase(replacement) && "все-таки".equalsIgnoreCase(word);
    }
}
