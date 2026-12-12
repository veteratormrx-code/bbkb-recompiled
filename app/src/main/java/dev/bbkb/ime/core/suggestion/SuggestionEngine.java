package dev.bbkb.ime.core.suggestion;

import static dev.bbkb.ime.core.shared.StringHelper.*;

import android.content.Context;
import android.text.TextUtils;

import dev.bbkb.ime.core.textinput.composing.ComposingSnapshot;
import dev.bbkb.ime.core.textinput.composing.ComposingTextTracker;
import dev.bbkb.ime.core.engine.Dictionary;
import dev.bbkb.ime.core.engine.DictionaryLoader;
import dev.bbkb.ime.core.engine.NuanceSDKDictionaryBridge;
import dev.bbkb.ime.core.settings.util.SuggestionStripSettings;
import dev.bbkb.ime.keyboard.ProximityGrid;
import dev.bbkb.ime.personaldictionary.PersonalDictionaryUtil;
import dev.bbkb.ime.core.settings.PrefsManager;
import dev.bbkb.ime.modernlexicon.PhrasePredictions;

import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Predicate;
import dev.bbkb.ime.BuildConfig;

/**
 * Builds suggestions from the dictionary, applies case, decides auto-correction, delivers via callback.
 *
 * Word kinds: 0 TYPED_WORD, 1 COMPLETION, 2 CORRECTION, 3 SHORTCUT, 6 APP_COMPLETION,
 * 7 PREDICTION (also a substitution macro at index 1), 8 BATCH_INPUT, 11 emoji.
 */

public final class SuggestionEngine {

    public static final String TAG = "SuggestionEngine";

    private final DictionaryLoader mDictionaryLoader;

    private int mAutoCorrectThreshold;

    private int mAutoCorrectMode;

    private volatile boolean mBlockAutoCorrect = false;

    private volatile boolean mSkipNuanceCheck = false;

    private volatile boolean mSuggestLearnedWords = true;

    /** Whether a word was added on purpose (the personal dictionary); replaced in tests. */
    private Predicate<String> mIsPersonalWord = PersonalDictionaryUtil::isPersonalWord;

    
    public interface SuggestionCallback {
        void onSuggestionsReady(SuggestedWords suggestedWords);
    }

    public SuggestionEngine(DictionaryLoader dictionaryLoader) {
        this.mDictionaryLoader = dictionaryLoader;
    }

    public Locale getLocale() {
        return this.mDictionaryLoader.getLocale();
    }

    public void setAutoCorrectThreshold(int threshold) {
        this.mAutoCorrectThreshold = threshold;
    }

    public void setAutoCorrectMode(int mode) {
        this.mAutoCorrectMode = mode;
    }

    public void setBlockAutoCorrect(boolean block) {
        this.mBlockAutoCorrect = block;
    }

    public void setSkipNuanceCheck(boolean skip) {
        this.mSkipNuanceCheck = skip;
    }

    /** "Suggest learned words": off leaves the words the keyboard learned out of the strip. */
    public void setSuggestLearnedWords(boolean suggest) {
        this.mSuggestLearnedWords = suggest;
        // The bridge reads each candidate's source on every request only while this is off.
        dev.bbkb.ime.core.engine.NuanceSDKDictionaryBridge.setWordSourcesNeeded(!suggest);
    }

    void setPersonalWordLookupForTest(Predicate<String> isPersonalWord) {
        this.mIsPersonalWord = isPersonalWord;
    }

    /**
     * "Suggest learned words" off: drops {@link com.blackberry.nuanceshim.WordInfo#fromLearnedModel}
     * candidates except personal-dictionary words (also tried lower-cased). The typed word stays,
     * including its index-1 duplicate, which the auto-correct heuristic needs.
     */
    private void dropLearnedOnlyWords(ArrayList<SuggestedWords.SuggestedWordInfo> suggestions, String typedWord, Locale locale) {
        if (this.mSuggestLearnedWords || suggestions.isEmpty()) {
            return;
        }
        Locale lower = locale != null ? locale : Locale.ROOT;
        for (int i = suggestions.size() - 1; i >= 0; i--) {
            SuggestedWords.SuggestedWordInfo info = suggestions.get(i);
            String word = info.word;
            if (word == null || word.equals(typedWord) || info.nuanceWordInfo == null
                    || !info.nuanceWordInfo.fromLearnedModel) {
                continue;
            }
            if (!this.mIsPersonalWord.test(word) && !this.mIsPersonalWord.test(word.toLowerCase(lower))) {
                suggestions.remove(i);
            }
        }
    }

    /** For callers on the tracker's own thread (tests): snapshots the tracker once. */
    public void getSuggestedWords(Context context, ComposingTextTracker composingTracker, PrevWordsInfo prevWordsInfo, ProximityGrid proximityGrid, SuggestionStripSettings stripSettings, boolean autoCorrectEnabled, int suggestionType, SuggestionCallback callback) {
        getSuggestedWords(context, ComposingSnapshot.of(composingTracker), prevWordsInfo, proximityGrid, stripSettings, autoCorrectEnabled, suggestionType, callback);
    }

    /**
     * Runs on the engine thread against a snapshot taken on the main thread; never reads the
     * tracker itself.
     */
    public void getSuggestedWords(Context context, ComposingSnapshot composingTracker, PrevWordsInfo prevWordsInfo, ProximityGrid proximityGrid, SuggestionStripSettings stripSettings, boolean autoCorrectEnabled, int suggestionType, SuggestionCallback callback) {
        if (composingTracker.isPredictionMode) {
            getPredictions(context, composingTracker, prevWordsInfo, proximityGrid, stripSettings, suggestionType, callback);
        } else {
            getCorrections(context, composingTracker, prevWordsInfo, proximityGrid, stripSettings, suggestionType, autoCorrectEnabled, callback);
        }
    }

    private static ArrayList<SuggestedWords.SuggestedWordInfo> applyCaseTransform(ComposingSnapshot composingTracker, SuggestionResult perfLogger, int trailingApostrophes) {
        boolean allCaps = composingTracker.isAllCaps;
        boolean firstCaps = composingTracker.shouldCapitalizeFirstLetter; // first letter caps (start of sentence)
        ArrayList<SuggestedWords.SuggestedWordInfo> suggestions = perfLogger.getSuggestions();
        int size = suggestions.size();
        // Case is only raised, never lowered: a dictionary capital (BlackBerry) is kept.
        for (int i = 0; i < size; i++) {
            suggestions.set(i, transformCase(suggestions.get(i), perfLogger.locale, allCaps, firstCaps, trailingApostrophes));
        }
        return suggestions;
    }

    private void getCorrections(Context context, ComposingSnapshot composingTracker, PrevWordsInfo prevWordsInfo, ProximityGrid proximityGrid, SuggestionStripSettings stripSettings, int suggestionType, boolean autoCorrectEnabled, SuggestionCallback callback) {
        boolean shouldAutoCorrect;
        int finalSuggestionType;
        int trailingApostrophes = countTrailingApostrophes((CharSequence) composingTracker.text);
        // Check before building the list so the bridge's clear-and-replay undoes side effects.
        final String composingText = composingTracker.text;
        final boolean bilingual = bilingualSuggestionsEnabled(context);
        final Locale dictionaryLocale = mDictionaryLoader.getLocale();
        final boolean allowTypingCorrections = !mBlockAutoCorrect && stripSettings != null
                && stripSettings.allowTypingCorrections && composingTracker.isComposing
                && !composingTracker.isGestureInput && !composingTracker.hasInputMethodConverter;
        final boolean allowHyphen = allowTypingCorrections
                && dictionaryLocale != null && "ru".equals(dictionaryLocale.getLanguage());
        final String singleHyphen = allowHyphen ? RussianHyphenSuggestions.forTypedWord(composingText) : null;
        final RussianHyphenSuggestions.Match hyphenated = singleHyphen != null
                ? new RussianHyphenSuggestions.Match(singleHyphen, null)
                : allowHyphen && prevWordsInfo != null
                    ? RussianHyphenSuggestions.forSpacedWords(prevWordsInfo.getContextBefore(), composingText)
                    : null;
        final boolean typedWordIsValid = autoCorrectEnabled
                && composingTracker.isComposing && composingText.length() > 1
                && mDictionaryLoader.isWordValid(composingText, true);
        final String slip = allowTypingCorrections && hyphenated == null
                && (!typedWordIsValid || composingTracker.hasDigits)
                && !composingTracker.looksLikeURL() && !composingTracker.looksLikeEmail()
                ? TypingSlipSuggestions.find(context, composingText, dictionaryLocale, proximityGrid,
                        prevWordsInfo == null ? null : prevWordsInfo.getContextBefore())
                : null;
        final boolean personal = (hyphenated != null || slip != null)
                && (mIsPersonalWord.test(composingText)
                || mIsPersonalWord.test(composingText.toLowerCase(Locale.ROOT)));
        // With auto-correct off, check the dictionary only for an actual proposed split.
        final boolean offerSlip = slip != null && !personal && (autoCorrectEnabled
                || composingTracker.hasDigits || !mDictionaryLoader.isWordValid(composingText, true));
        final boolean offerHyphenated = hyphenated != null && !personal;
        SuggestionResult perfLogger = this.mDictionaryLoader.generateSuggestions(composingTracker, prevWordsInfo, proximityGrid, stripSettings, 0);
        dropLearnedOnlyWords(perfLogger.getSuggestions(), composingText, perfLogger.locale);
        if (!this.mBlockAutoCorrect) {
            dev.bbkb.ime.modernlexicon.ModernLexicon.merge(context, composingText,
                    perfLogger.getSuggestions(), perfLogger.locale,
                    !composingTracker.isGestureInput && !typedWordIsValid);
        }
        ArrayList<SuggestedWords.SuggestedWordInfo> suggestions = applyCaseTransform(composingTracker, perfLogger, trailingApostrophes);
        if (offerHyphenated && (suggestions.isEmpty() || !suggestions.get(0).isKind(0))) {
            suggestions.add(0, new SuggestedWords.SuggestedWordInfo(composingText, Integer.MAX_VALUE,
                    0, Dictionary.DICTIONARY_USER_TYPED, -1, -1, null));
        }
        java.util.List<String> crossScript = bilingual
                ? PhrasePredictions.crossScriptCompletions(context, composingText, perfLogger.locale)
                : java.util.Collections.emptyList();
        boolean isPrediction = !composingTracker.isComposing;
        if (!isPrediction && !typedWordIsValid && crossScript.isEmpty()
                && !this.mBlockAutoCorrect && perfLogger.locale != null
                && "en".equals(perfLogger.locale.getLanguage())) {
            promoteSingleObviousSlip(suggestions, composingText, perfLogger.locale);
        }
        // A missing hyphen is a manual correction, even if XT9 already ranked it first.
        // Explicit substitutions still run below.
        boolean hasGoodCorrection = hyphenated == null && crossScript.isEmpty()
                && shouldAutoCorrect(context, composingTracker, suggestions, typedWordIsValid, perfLogger.locale);

        boolean cond_acEnabled = autoCorrectEnabled;
        boolean cond_hasGood = hasGoodCorrection;
        boolean cond_notPred = !isPrediction;
        boolean cond_notEmpty = !perfLogger.isEmpty();
        boolean cond_noDigits = !composingTracker.hasDigits;
        boolean cond_noMultiUpper = !composingTracker.hasMultipleUpperCase;
        boolean cond_notGesture = !composingTracker.isGestureInput;
        boolean cond_dictReady = this.mDictionaryLoader.isDictionaryReady();
        boolean cond_notKind7 = cond_notEmpty && !perfLogger.getFirstSuggestion().isKind(7);
        if (BuildConfig.DEBUG) {
        android.util.Log.d("PKB_SPACE_AUTOCORRECT_DEBUG", "SuggestionEngine.getCorrections: composing='" + composingTracker.text + "'"
            + " acEnabled=" + cond_acEnabled
            + " hasGood=" + cond_hasGood
            + " notPred=" + cond_notPred
            + " notEmpty=" + cond_notEmpty
            + " noDigits=" + cond_noDigits
            + " noMultiUpper=" + cond_noMultiUpper
            + " notGesture=" + cond_notGesture
            + " dictReady=" + cond_dictReady
            + " notKind7=" + cond_notKind7
            + " suggCount=" + suggestions.size()
            + " acMode=" + this.mAutoCorrectMode
            + " acThreshold=" + this.mAutoCorrectThreshold);
        }
        if (cond_acEnabled && cond_hasGood && cond_notPred && cond_notEmpty && cond_noDigits &&
            cond_noMultiUpper && cond_notGesture && cond_dictReady && cond_notKind7) {
            shouldAutoCorrect = hasGoodCorrection;
        } else {
            shouldAutoCorrect = false;
        }

        // Not gated on autoCorrectEnabled: bridge.shouldAutoCorrect is the substitution-macro
        // channel (user or assets/substitution_macros, e.g. i->I, %D), inserted at index 1 as kind
        // 7, and macros must work with auto-correct off (see the kind-7 escape in
        // CommitController.shouldCommitAutoCorrectCandidate). Order matters: hasGoodCorrection
        // uses the pre-substitution list, and cond_notKind7 disables the heuristic when
        // candidate 0 is already a substitution.
        boolean willAutoCorrect;
        if (this.mSkipNuanceCheck || !this.mDictionaryLoader.isDictionaryReady()) {
            willAutoCorrect = shouldAutoCorrect;
        } else {
            Dictionary mainDict = this.mDictionaryLoader.getMainDictionary();
            boolean isNuanceDict = mainDict instanceof NuanceSDKDictionaryBridge;
            if (isNuanceDict) {
                boolean nuanceAC = ((NuanceSDKDictionaryBridge) mainDict).shouldAutoCorrect(composingTracker, suggestions, perfLogger);
                willAutoCorrect = nuanceAC | shouldAutoCorrect;
            } else {
                willAutoCorrect = shouldAutoCorrect;
            }
        }

        // Strip emoji come from emojibase: engine emoji dropped, top emojibase hit appended.
        // A trailing space commits the word and clears composing; the text before the cursor
        // still ends with that word, so the emoji stays the one it had while it was typed.
        if (!crossScript.isEmpty() && !willAutoCorrect && !suggestions.isEmpty()) {
            int slot = 1;
            for (String word : crossScript) {
                if (suggestions.stream().anyMatch(item -> item.word.equalsIgnoreCase(word))) continue;
                SuggestedWords.SuggestedWordInfo alternative = new SuggestedWords.SuggestedWordInfo(
                        word, 0, 1, Dictionary.DICTIONARY_HARDCODED, -1, -1, null);
                suggestions.add(slot++, transformCase(alternative, perfLogger.locale,
                        composingTracker.isAllCaps, composingTracker.shouldCapitalizeFirstLetter, 0));
            }
        }
        if (hyphenated != null) {
            RussianHyphenSuggestions.merge(suggestions, hyphenated, offerHyphenated, willAutoCorrect);
        } else if (offerSlip) {
            TypingSlipSuggestions.merge(suggestions, composingText, slip, willAutoCorrect);
        }
        EmojibaseStripSuggestion.apply(context, suggestions, composingText, emojiContext(composingTracker, prevWordsInfo), perfLogger.locale);

        // Emoji are suggestions, never auto-correction targets.
        if (willAutoCorrect) {
            int acIdx = SuggestedWords.getMinSuggestionsIndex();
            if (acIdx < suggestions.size() && suggestions.get(acIdx).isKind(11)) {
                willAutoCorrect = false;
            }
        }
        
        if (isPrediction) {
            finalSuggestionType = perfLogger.hasNextWordSuggestions ? 7 : 6;
        } else {
            finalSuggestionType = suggestionType;
        }
        callback.onSuggestionsReady(new SuggestedWords(suggestions, !isPrediction && !hasGoodCorrection, willAutoCorrect, finalSuggestionType));
    }

    private static void promoteSingleObviousSlip(ArrayList<SuggestedWords.SuggestedWordInfo> suggestions,
            String typed, Locale locale) {
        if (typed == null || typed.length() < 3 || typed.length() > 32 || suggestions.size() < 3
                || AutoCorrectConfidence.isMostlyCaps(typed)) return;
        int winner = -1;
        for (int index = 1; index < Math.min(8, suggestions.size()); index++) {
            SuggestedWords.SuggestedWordInfo item = suggestions.get(index);
            if (!item.isKind(2) || AutoCorrectConfidence.preservingCase(typed, item.word, locale) == null) {
                continue;
            }
            if (winner >= 0 && !item.word.equalsIgnoreCase(suggestions.get(winner).word)) return;
            if (winner < 0) winner = index;
        }
        if (winner > 1) suggestions.add(1, suggestions.remove(winner));
    }

    private void getPredictions(Context context, ComposingSnapshot composingTracker, PrevWordsInfo prevWordsInfo, ProximityGrid proximityGrid, SuggestionStripSettings stripSettings, int suggestionType, SuggestionCallback callback) {
        SuggestionResult perfLogger = this.mDictionaryLoader.generateSuggestions(composingTracker, prevWordsInfo, proximityGrid, stripSettings, 1);
        ArrayList<SuggestedWords.SuggestedWordInfo> predictions = perfLogger.getSuggestions();
        String composingText = composingTracker.text;
        boolean userTypedUppercase = composingText.length() > 0 && Character.isUpperCase(composingText.codePointAt(0));
        boolean shouldCapitalize = composingTracker.isStartOfSentence || userTypedUppercase;
        boolean allCaps = composingTracker.isAllCaps;
        if (!predictions.isEmpty() && predictions.get(0).nuanceWordInfo != null
                && predictions.get(0).nuanceWordInfo.gestureSeq > 0) {
            // The sequence belongs to the recognized word. Keep it first even on a repeated swipe.
            predictions.set(0, transformCase(predictions.get(0), perfLogger.locale, allCaps, shouldCapitalize, 0));
            callback.onSuggestionsReady(new SuggestedWords(predictions, null, true, false, suggestionType));
            return;
        }
        dropLearnedOnlyWords(perfLogger.getSuggestions(), null, perfLogger.locale);
        if (!this.mBlockAutoCorrect && prevWordsInfo != null) {
            String phraseContext = prevWordsInfo.getContextBefore();
            if ((phraseContext == null || phraseContext.length() == 0) && prevWordsInfo.wordInfos[0] != null
                    && prevWordsInfo.wordInfos[0].word != null) {
                phraseContext = prevWordsInfo.wordInfos[0].word.toString();
            }
            java.util.List<String> next = PhrasePredictions.nextWords(
                    context, phraseContext, perfLogger.locale);
            if (bilingualSuggestionsEnabled(context)) {
                java.util.List<String> other = PhrasePredictions.otherLanguageStarters(
                        context, phraseContext, perfLogger.locale);
                if (!other.isEmpty()) {
                    next = new ArrayList<>(next);
                    next.addAll(Math.min(2, next.size()), other);
                }
            }
            int insertion = Math.min(1, predictions.size());
            for (String word : next) {
                if (predictions.stream().anyMatch(item -> item.word.equalsIgnoreCase(word))) continue;
                predictions.add(Math.min(insertion++, predictions.size()), new SuggestedWords.SuggestedWordInfo(
                        word, 10_000, 7, dev.bbkb.ime.core.engine.Dictionary.DICTIONARY_HARDCODED,
                        -1, predictions.size(), null));
            }
        }
        // Same rule as corrections: keep the engine emoji when emojibase has nothing to put
        // above the period. After a space, composing is empty and the emoji is still the one
        // for the word that space finished.
        EmojibaseStripSuggestion.apply(context, predictions, composingTracker.text, emojiContext(composingTracker, prevWordsInfo), perfLogger.locale);
        int size = predictions.size();
        for (int i = 0; i < size; i++) {
            predictions.set(i, transformCase(predictions.get(i), perfLogger.locale, allCaps, shouldCapitalize, 0));
        }
        if (predictions.size() > 1 && TextUtils.equals(predictions.get(0).word, composingTracker.lastCommittedWord)) {
            predictions.add(1, predictions.remove(0));
        }
        SuggestedWords.SuggestedWordInfo.dedupeSuggestions(null, predictions);
        for (int j = predictions.size() - 1; j >= 0; j--) {
            if (predictions.get(j).score < -2000000000) {
                predictions.remove(j);
            }
        }
        // Nothing is typed yet, so no candidate is the typed word: the on-key view would hide
        // the top prediction and place the others against it.
        callback.onSuggestionsReady(new SuggestedWords(predictions, null, true, false, suggestionType));
    }

    private boolean bilingualSuggestionsEnabled(Context context) {
        return !this.mBlockAutoCorrect && context != null && PrefsManager.INSTANCE.getPrefs(context)
                .getBoolean(PhrasePredictions.PREF_BILINGUAL, false);
    }

    /**
     * Where the emoji looks when composing is empty. The word a space just committed is remembered
     * on the tracker; the editor text is the fallback when that memory is empty.
     */
    private static String emojiContext(ComposingSnapshot composing, PrevWordsInfo prevWordsInfo) {
        if (composing != null && !TextUtils.isEmpty(composing.lastCommittedWord)) {
            return composing.lastCommittedWord;
        }
        return textBeforeCursor(prevWordsInfo);
    }

    /** The editor text before the cursor, which still holds a word a trailing space just committed. */
    private static String textBeforeCursor(PrevWordsInfo prevWordsInfo) {
        if (prevWordsInfo == null) {
            return null;
        }
        String context = prevWordsInfo.getContextBefore();
        if (!TextUtils.isEmpty(context)) {
            return context;
        }
        PrevWordsInfo.WordInfo first = prevWordsInfo.wordInfos[0];
        if (first != null && first.word != null) {
            return first.word.toString();
        }
        return null;
    }

    static SuggestedWords.SuggestedWordInfo transformCase(SuggestedWords.SuggestedWordInfo suggestedWordInfo, Locale locale, boolean allCaps, boolean firstCaps, int trailingApostrophes) {
        // Hot path: return the input when nothing changes. `completionInfo` is in the guard
        // because the copying constructor drops it.
        if (!allCaps && !firstCaps && trailingApostrophes == 0
                && suggestedWordInfo.completionInfo == null) {
            return suggestedWordInfo;
        }
        StringBuilder sb = new StringBuilder(suggestedWordInfo.word.length());
        if (allCaps) {
            sb.append(suggestedWordInfo.word.toUpperCase(locale));
        } else if (firstCaps) {
            sb.append(capitalizeFirstCodePoint(suggestedWordInfo.word, locale));
        } else {
            sb.append(suggestedWordInfo.word);
        }
        for (int i2 = (trailingApostrophes - (-1 == suggestedWordInfo.word.indexOf(39) ? 0 : 1)) - 1; i2 >= 0; i2--) {
            sb.appendCodePoint(39);
        }
        return new SuggestedWords.SuggestedWordInfo(sb.toString(), suggestedWordInfo.score, suggestedWordInfo.kindAndFlags, suggestedWordInfo.sourceDictionary, suggestedWordInfo.indexInDictionary, suggestedWordInfo.indexInSuggestions, suggestedWordInfo.nuanceWordInfo);
    }

    /**
     * The spelling heuristic: does {@code suggestions[1]} replace the typed word on space?
     *
     * @param typedWordIsValid the dictionary knows the typed word; then only a same-word
     *                         correction ({@link TypedWordGuard}) is allowed
     */
    private boolean shouldAutoCorrect(Context context, ComposingSnapshot composingTracker, ArrayList<SuggestedWords.SuggestedWordInfo> suggestions,
            boolean typedWordIsValid, Locale locale) {
        boolean meetsThreshold;
        if (suggestions.size() <= 1 || this.mBlockAutoCorrect) {
            if (BuildConfig.DEBUG) android.util.Log.d("PKB_SPACE_AUTOCORRECT_DEBUG", "shouldAutoCorrect: EARLY_RETURN size=" + suggestions.size() + " blocked=" + this.mBlockAutoCorrect);
            return false;
        }
        String typedWord = composingTracker.text;
        boolean conservativeLocale = locale != null
                && ("ru".equals(locale.getLanguage()) || "en".equals(locale.getLanguage()));
        int trailingApostrophes = countTrailingApostrophes((CharSequence) typedWord);
        int length = (trailingApostrophes > 0 ? typedWord.substring(0, typedWord.length() - trailingApostrophes) : typedWord).length();
        if (length <= 1) {
            if (length == 1) {
                SuggestedWords.SuggestedWordInfo suggestion = suggestions.get(1);
                // Single-char corrections are kind 2 (CORRECTION).
                if (!suggestion.isKind(2) || suggestion.word.length() != 1 || typedWord.length() != 1) {
                    return false;
                }
                if (conservativeLocale) {
                    return "en".equals(locale.getLanguage()) && "i".equals(typedWord)
                            && "I".equals(suggestion.word);
                }
                return !suggestion.word.toLowerCase(java.util.Locale.getDefault())
                        .equals(typedWord.toLowerCase(java.util.Locale.getDefault()));
            }
            return false;
        }
        // LatinIME: a mostly-capitals word was typed carefully (an abbreviation). Leave it.
        if (AutoCorrectConfidence.isMostlyCaps(typedWord)) {
            return false;
        }
        SuggestedWords.SuggestedWordInfo suggestedWordInfoVar = suggestions.get(1);
        if (BuildConfig.DEBUG) {
        android.util.Log.d("PKB_SPACE_AUTOCORRECT_DEBUG", "shouldAutoCorrect: typed='" + typedWord + "' len=" + length
            + " sugg[1]='" + suggestedWordInfoVar.word + "' kind=" + suggestedWordInfoVar.kindAndFlags
            + " isKind2=" + suggestedWordInfoVar.isKind(2)
            + " acMode=" + this.mAutoCorrectMode + " acThresh=" + this.mAutoCorrectThreshold);
        }
        // A completion must still meet the configured threshold. Saved macros have their
        // own substitution path and do not pass through this spelling heuristic.
        if (!suggestedWordInfoVar.isKind(1)) {
            meetsThreshold = false;
        } else if (this.mAutoCorrectMode == 0) {
            meetsThreshold = length > 3 && this.mAutoCorrectThreshold == 3;
        } else {
            meetsThreshold = length > 3 || this.mAutoCorrectThreshold == 3;
        }
        String preservedCase = AutoCorrectConfidence.preservingCase(typedWord, suggestedWordInfoVar.word, locale);
        boolean obviousSlip = preservedCase != null;
        boolean isUrl = android.util.Patterns.WEB_URL.matcher(suggestedWordInfoVar.word).matches();
        boolean isEmail = android.util.Patterns.EMAIL_ADDRESS.matcher(suggestedWordInfoVar.word).matches();
        boolean canAutoCorrect = (meetsThreshold || suggestedWordInfoVar.isKind(2) || suggestedWordInfoVar.isKind(3))
                && !isUrl && !isEmail;
        if (BuildConfig.DEBUG) {
            android.util.Log.d("PKB_SPACE_AUTOCORRECT_DEBUG", "shouldAutoCorrect: completionGate="
                + meetsThreshold + " canAC=" + canAutoCorrect);
        }

        boolean typedLooksLikeUrl = composingTracker.looksLikeURL();
        boolean typedLooksLikeEmail = composingTracker.looksLikeEmail();
        boolean typedEqualsCorrection = typedWord.equals(suggestedWordInfoVar.word);
        if (typedLooksLikeUrl || typedLooksLikeEmail || typedEqualsCorrection) {
            return false;
        }
        String replacement = obviousSlip ? preservedCase : suggestedWordInfoVar.word;
        boolean sameWordCorrection = (typedWordIsValid || conservativeLocale && !obviousSlip)
                && TypedWordGuard.allowsCorrection(typedWord, replacement, locale);
        if (canAutoCorrect && typedWordIsValid && !sameWordCorrection) {
            if (BuildConfig.DEBUG) {
                android.util.Log.d("PKB_SPACE_AUTOCORRECT_DEBUG", "shouldAutoCorrect: typed='" + typedWord
                    + "' is a dictionary word; '" + replacement + "' would change it -> keep typed");
            }
            return false;
        }
        if (conservativeLocale && (suggestedWordInfoVar.isKind(3)
                || !obviousSlip && !sameWordCorrection)) {
            return false;
        }
        if (canAutoCorrect && locale != null && "ru".equals(locale.getLanguage())
                && dev.bbkb.ime.modernlexicon.ModernLexicon.hasAmbiguousCorrection(context, typedWord, replacement, locale)) {
            return false;
        }
        // Commit the user's letters with the one slip repaired, not the dictionary's capital.
        if (canAutoCorrect && obviousSlip && !preservedCase.equals(suggestedWordInfoVar.word)) {
            suggestions.set(1, new SuggestedWords.SuggestedWordInfo(preservedCase, suggestedWordInfoVar.score,
                    suggestedWordInfoVar.kindAndFlags, suggestedWordInfoVar.sourceDictionary,
                    suggestedWordInfoVar.indexInDictionary, suggestedWordInfoVar.indexInSuggestions,
                    suggestedWordInfoVar.nuanceWordInfo));
        }
        return canAutoCorrect;
    }
}
