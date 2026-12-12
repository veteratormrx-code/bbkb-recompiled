package dev.bbkb.ime.core.suggestion

import dev.bbkb.ime.core.engine.DictionaryLoader
import dev.bbkb.ime.core.engine.NuanceSDKDictionaryBridge
import dev.bbkb.ime.core.settings.util.SuggestionStripSettings
import dev.bbkb.ime.core.textinput.composing.ComposingSnapshot
import dev.bbkb.ime.core.textinput.composing.ComposingTextTracker
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.ArrayList
import java.util.Locale

/**
 * The typed-word guard in `SuggestionEngine.shouldAutoCorrect`: a word the dictionary knows is not
 * replaced on space, whatever the engine ranked first. The engine's default-word index alone is not
 * enough: once the learned model boosts a neighbour ("about" to "bout") the typed-word duplicate at
 * `sugg[1]` is gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, instrumentedPackages = ["com.blackberry.nuanceshim"])
class SuggestionEngineTypedWordGuardTest {

    private lateinit var loader: DictionaryLoader
    private lateinit var bridge: NuanceSDKDictionaryBridge
    private lateinit var engine: SuggestionEngine

    private val KIND_TYPED = 0
    private val KIND_COMPLETION = 1
    private val KIND_CORRECTION = 2

    @Before
    fun setUp() {
        loader = mock(DictionaryLoader::class.java)
        bridge = mock(NuanceSDKDictionaryBridge::class.java)
        `when`(loader.isDictionaryReady()).thenReturn(true)
        `when`(loader.getMainDictionary()).thenReturn(bridge)
        `when`(bridge.shouldAutoCorrect(any(), any(), any())).thenReturn(false)
        engine = SuggestionEngine(loader)
        // Use the completion threshold that previously allowed long prefixes to commit.
        engine.setAutoCorrectMode(0)
        engine.setAutoCorrectThreshold(3)
        TypedWordGuard.setFrequencyForTest { mapOf("well" to 58, "we'll" to 54, "wed" to 31, "we'd" to 55)[it] ?: 0 }
    }

    @After
    fun tearDown() = TypedWordGuard.setFrequencyForTest(null)

    private fun tracker(typed: String): ComposingTextTracker {
        val t = mock(ComposingTextTracker::class.java)
        `when`(t.getComposingText()).thenReturn(typed)
        `when`(t.isComposing()).thenReturn(true)
        `when`(t.isPredictionMode()).thenReturn(false)
        `when`(t.isAllCaps()).thenReturn(false)
        `when`(t.shouldCapitalizeFirstLetter()).thenReturn(false)
        `when`(t.hasDigits()).thenReturn(typed.any(Char::isDigit))
        `when`(t.hasMultipleUpperCase()).thenReturn(false)
        `when`(t.isGestureInput()).thenReturn(false)
        `when`(t.looksLikeURL()).thenReturn(false)
        `when`(t.looksLikeEmail()).thenReturn(false)
        return t
    }

    /** The engine's list as (word, kind) pairs, index 0 being the typed word. */
    private fun engineReturns(vararg candidates: Pair<String, Int>, locale: Locale = Locale.US) {
        `when`(loader.getLocale()).thenReturn(locale)
        `when`(loader.generateSuggestions(any(ComposingSnapshot::class.java), any(), any(), any(), anyInt())).thenAnswer {
            val result = SuggestionResult(locale, 18, false)
            result.addSuggestions(ArrayList(candidates.mapIndexed { i, (word, kind) ->
                SuggestedWords.SuggestedWordInfo(word, 100 - i, kind, null, -1, -1, null)
            }))
            result
        }
    }

    private fun dictionaryKnows(word: String) {
        `when`(loader.isWordValid(word, true)).thenReturn(true)
    }

    private fun run(
        typed: String,
        autoCorrectEnabled: Boolean = true,
        typingCorrections: Boolean = false,
        gesture: Boolean = false,
    ): SuggestedWords {
        var out: SuggestedWords? = null
        val tracker = tracker(typed)
        `when`(tracker.isGestureInput()).thenReturn(gesture)
        engine.getSuggestedWords(
            org.robolectric.RuntimeEnvironment.getApplication(),
            tracker,
            PrevWordsInfo.EMPTY_PREV_WORDS_INFO,
            null,
            SuggestionStripSettings(false, null, false, typingCorrections),
            autoCorrectEnabled,
            0,
        ) { out = it }
        return out!!
    }

    @Test
    fun missingSpacesAndInteriorDigitAreSelectableWithOrWithoutAutocorrect() {
        for ((typed, expected) in listOf(
            "Какдела" to "Как дела", "доброеутро" to "доброе утро", "приветмир" to "привет мир",
            "Прив5т" to "Привет", "пр1вет" to "привет",
            "подск4зки" to "подсказки", "здра4ствуйте" to "здравствуйте",
            "всемпривет" to "всем привет", "ядома" to "я дома",
            "helloworld" to "hello world", "Thankyou" to "Thank you", "H3llo" to "Hello",
        )) {
            val locale = if (typed.first().lowercaseChar() in 'а'..'я') Locale.forLanguageTag("ru") else Locale.US
            engineReturns(typed to KIND_TYPED, locale = locale)
            for (enabled in listOf(false, true)) {
                val result = run(typed, enabled, typingCorrections = true)
                assertFalse(typed, result.mWillAutoCorrect)
                assertEquals(typed, result.getWord(0))
                assertTrue("$typed: $result", result.size() >= 2)
                assertEquals(typed, expected, result.getWord(1))
                assertTrue(typed, result.getWordInfo(1).isTypingSlip)
                assertEquals(typed, result.getWordInfo(1).replacementSource)
            }
        }
    }

    @Test
    fun skipNumbersAddressesIdentifiersAndProtectedOrKnownWords() {
        for (typed in listOf("h3ll0", "h3llo2", "3ello", "hell0", "H3LLO", "helloWorld", "h3llo.com",
                "r2d2", "mp3", "IPv6", "abc_3", "mail@h3llo", "h3llо", "notawordzzz", "1234", "today")) {
            engineReturns(typed to KIND_TYPED)
            val result = run(typed, typingCorrections = true)
            assertFalse(typed, (0 until result.size()).any { result.getWordInfo(it).isTypingSlip })
        }
        engineReturns("helloworld" to KIND_TYPED)
        assertEquals(1, run("helloworld", typingCorrections = false).size())
        assertEquals(1, run("helloworld", typingCorrections = true, gesture = true).size())
        engine.setBlockAutoCorrect(true)
        assertEquals(1, run("helloworld", typingCorrections = true).size())
        engine.setBlockAutoCorrect(false)
        dictionaryKnows("helloworld")
        assertEquals(1, run("helloworld", autoCorrectEnabled = false, typingCorrections = true).size())
        assertEquals(1, run("helloworld", autoCorrectEnabled = true, typingCorrections = true).size())
        engine.setPersonalWordLookupForTest { it == "h3llo" }
        engineReturns("h3llo" to KIND_TYPED)
        assertEquals(1, run("h3llo", typingCorrections = true).size())
    }

    @Test
    fun aSlipNeverTakesTheSlotUsedForAMacro() {
        engineReturns("h3llo" to KIND_TYPED, "hello macro" to 7)
        `when`(bridge.shouldAutoCorrect(any(), any(), any())).thenReturn(true)
        val words = run("h3llo", autoCorrectEnabled = false, typingCorrections = true)
        assertTrue(words.mWillAutoCorrect)
        assertEquals("hello macro", words.getWord(1))
        assertEquals("hello", words.getWord(2))
    }

    @Test
    fun rejectAnAddressOrIdentifierRestartedAfterPunctuation() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        for (before in listOf("https://", "foo@", "user_", "#", "test.", "foo-")) {
            assertEquals(before, null, TypingSlipSuggestions.find(context, "h3llo", Locale.US, null, before))
        }
    }

    @Test
    fun digitSuggestionDoesNotNeedNativeResultsOrDuplicateThem() {
        engineReturns()
        assertEquals("hello", run("h3llo", typingCorrections = true).getWord(1))
        engineReturns("h3llo" to KIND_TYPED, "Hello" to KIND_CORRECTION)
        val words = run("h3llo", typingCorrections = true)
        assertEquals(2, words.size())
        assertEquals("hello", words.getWord(1))
        assertEquals("h3llo", words.getWordInfo(1).replacementSource)
    }

    @Test
    fun exactHyphenMovesIntoTheVisibleListWithoutEnablingAutocorrect() {
        engineReturns("чтото" to KIND_TYPED, "что-то" to KIND_CORRECTION, "Что-то" to KIND_CORRECTION,
            locale = Locale.forLanguageTag("ru"))
        for (autoCorrectEnabled in listOf(false, true)) {
            val words = run("чтото", autoCorrectEnabled, typingCorrections = true)
            assertFalse(words.mWillAutoCorrect)
            assertEquals("чтото", words.getWord(0))
            assertEquals("что-то", words.getWord(1))
            assertTrue(words.getWordInfo(1).isManualHyphenCorrection)
            assertEquals(1, (0 until words.size()).count { words.getWord(it).equals("что-то", true) })
        }
    }

    @Test
    fun hyphenCandidateCanFillAnEmptyResultAndLeavesOtherModesAlone() {
        engineReturns(locale = Locale.forLanguageTag("ru"))
        val words = run("Изза", false, typingCorrections = true)
        assertEquals("Изза", words.getWord(0))
        assertEquals("Из-за", words.getWord(1))
        assertFalse(words.mWillAutoCorrect)
        for (excluded in listOf(run("Изза", false), run("Изза", false, true, gesture = true))) {
            assertFalse((0 until excluded.size()).any { excluded.getWord(it).equals("из-за", true) })
        }
        engineReturns(locale = Locale.US)
        val nonRussian = run("Изза", false, typingCorrections = true)
        assertFalse((0 until nonRussian.size()).any { nonRussian.getWord(it).equals("из-за", true) })
    }

    @Test
    fun personalWordsStayAsTypedEvenWhenTheDictionarySuggestsAHyphen() {
        engineReturns("Изза" to KIND_TYPED, "из-за" to KIND_CORRECTION, locale = Locale.forLanguageTag("ru"))
        engine.setPersonalWordLookupForTest { it == "изза" }
        val personal = run("Изза", false, typingCorrections = true)
        assertFalse((0 until personal.size()).any { personal.getWord(it).equals("из-за", true) })

    }

    @Test
    fun aTypedWordAcceptedByXt9CanStillGetAReviewedHyphenSuggestion() {
        engineReturns("чтото" to KIND_TYPED, locale = Locale.forLanguageTag("ru"))
        dictionaryKnows("чтото")
        val words = run("чтото", typingCorrections = true)
        assertEquals("что-то", words.getWord(1))
        assertFalse(words.mWillAutoCorrect)
    }

    @Test
    fun aUserSubstitutionKeepsItsReservedSlot() {
        engineReturns("чтото" to KIND_TYPED, locale = Locale.forLanguageTag("ru"))
        `when`(bridge.shouldAutoCorrect(any(), any(), any())).thenAnswer {
            val candidates = it.getArgument<ArrayList<SuggestedWords.SuggestedWordInfo>>(1)
            candidates.add(1, SuggestedWords.SuggestedWordInfo("макрос", 100, 7, null, -1, -1, null))
            true
        }
        val words = run("чтото", false, typingCorrections = true)
        assertTrue(words.mWillAutoCorrect)
        assertEquals("макрос", words.getWord(1))
        assertEquals("что-то", words.getWord(2))
    }

    @Test
    fun aDictionaryWord_isNotReplacedByTheEnginesCorrection() {
        // The engine ranked "bout" first, with no duplicate of the typed word.
        dictionaryKnows("about")
        engineReturns("about" to KIND_TYPED, "bout" to KIND_CORRECTION, "abort" to KIND_CORRECTION)

        val words = run("about")

        assertFalse(words.mWillAutoCorrect)
        assertTrue("the typed word becomes the default candidate", words.mTypedWordValid)
    }

    @Test
    fun aMisspelling_isStillCorrected() {
        engineReturns("teh" to KIND_TYPED, "the" to KIND_CORRECTION)

        assertTrue(run("teh").mWillAutoCorrect)
    }

    @Test
    fun aSingleObviousCorrectionMovesAboveUnrelatedVariants() {
        engineReturns("teh" to KIND_TYPED, "Tehran" to KIND_COMPLETION, "the" to KIND_CORRECTION)

        val words = run("teh")
        assertTrue(words.mWillAutoCorrect)
        org.junit.Assert.assertEquals("the", words.getWord(1))
    }

    @Test
    fun aDictionaryWord_stillTakesItsDiacritics() {
        dictionaryKnows("cafe")
        engineReturns("cafe" to KIND_TYPED, "café" to KIND_CORRECTION)

        assertTrue(run("cafe").mWillAutoCorrect)
    }

    @Test
    fun aDictionaryWord_takesTheCommonerContraction() {
        dictionaryKnows("wed")
        engineReturns("wed" to KIND_TYPED, "we'd" to KIND_CORRECTION)

        assertTrue(run("wed").mWillAutoCorrect)
    }

    @Test
    fun aDictionaryWord_keepsItselfOverARarerContraction() {
        dictionaryKnows("well")
        engineReturns("well" to KIND_TYPED, "we'll" to KIND_CORRECTION)

        assertFalse(run("well").mWillAutoCorrect)
    }

    @Test
    fun aDictionaryWord_isNotCompletedOnSpaceEither() {
        dictionaryKnows("thin")
        engineReturns("thin" to KIND_TYPED, "thing" to KIND_COMPLETION)

        assertFalse(run("thin").mWillAutoCorrect)
    }

    @Test
    fun aPrefixThatIsNotAWord_staysTypedOnSpace() {
        engineReturns("tomorr" to KIND_TYPED, "tomorrow" to KIND_COMPLETION)

        val words = run("tomorr")
        assertFalse(words.mWillAutoCorrect)
        assertTrue((0 until words.size()).any { words.getWord(it) == "tomorrow" })
    }

    @Test
    fun unrelatedEngineCorrectionRemainsSelectable() {
        engineReturns("Gradle" to KIND_TYPED, "Grade" to KIND_CORRECTION)

        val words = run("Gradle")
        assertFalse(words.mWillAutoCorrect)
        assertTrue((0 until words.size()).any { words.getWord(it) == "Grade" })
    }

    @Test
    fun aSingleLetterIsNotChangedToAnotherLetter() {
        engineReturns("b" to KIND_TYPED, "a" to KIND_CORRECTION)

        assertFalse(run("b").mWillAutoCorrect)
    }

    @Test
    fun theEnginesOwnDuplicate_stillProtects() {
        // Default index 0: the bridge's duplicate trips typedEqualsCorrection with no lookup needed.
        engineReturns("about" to KIND_TYPED, "about" to KIND_TYPED, "bout" to KIND_CORRECTION)

        assertFalse(run("about").mWillAutoCorrect)
    }

    @Test
    fun theDictionaryIsNotAsked_whenAutoCorrectIsOff() {
        engineReturns("about" to KIND_TYPED, "bout" to KIND_CORRECTION)

        run("about", autoCorrectEnabled = false)

        verify(loader, never()).isWordValid(anyString(), anyBoolean())
    }

    @Test
    fun theDictionaryIsAskedBeforeTheListIsBuilt() {
        // The lookup runs before generateSuggestions so the bridge's clear-and-replay undoes
        // anything it did to the engine's buffer.
        dictionaryKnows("about")
        engineReturns("about" to KIND_TYPED, "bout" to KIND_CORRECTION)

        run("about")

        val order = org.mockito.Mockito.inOrder(loader)
        order.verify(loader).isWordValid("about", true)
        order.verify(loader).generateSuggestions(any(ComposingSnapshot::class.java), any(), any(), any(), anyInt())
    }
}
