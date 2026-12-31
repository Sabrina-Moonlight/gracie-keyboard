/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.futo.inputmethod.latin;

import android.text.TextUtils;
import android.util.Log;

import static org.futo.inputmethod.latin.define.DecoderSpecificConstants.SHOULD_AUTO_CORRECT_USING_NON_WHITE_LISTED_SUGGESTION;
import static org.futo.inputmethod.latin.define.DecoderSpecificConstants.SHOULD_REMOVE_PREVIOUSLY_REJECTED_SUGGESTION;

import org.futo.inputmethod.keyboard.Keyboard;
import org.futo.inputmethod.latin.SuggestedWords.SuggestedWordInfo;
import org.futo.inputmethod.latin.common.Constants;
import org.futo.inputmethod.latin.common.StringUtils;
import org.futo.inputmethod.latin.define.DebugFlags;
import org.futo.inputmethod.latin.settings.SettingsValuesForSuggestion;
import org.futo.inputmethod.latin.utils.AutoCorrectionUtils;
import org.futo.inputmethod.latin.utils.BinaryDictionaryUtils;
import org.futo.inputmethod.latin.utils.SuggestionResults;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * This class loads a dictionary and provides a list of suggestions for a given sequence of
 * characters. This includes corrections and completions.
 */
public final class Suggest {
    public static final String TAG = Suggest.class.getSimpleName();

    // Session id for
    // {@link #getSuggestedWords(WordComposer,String,ProximityInfo,boolean,int)}.
    // We are sharing the same ID between typing and gesture to save RAM footprint.
    public static final int SESSION_ID_TYPING = 0;
    public static final int SESSION_ID_GESTURE = 0;

    // Close to -2**31
    public static final int SUPPRESS_SUGGEST_THRESHOLD = -2000000000;

    private static final boolean DBG = DebugFlags.DEBUG_ENABLED;
    private final DictionaryFacilitator mDictionaryFacilitator;

    private static final int MAXIMUM_AUTO_CORRECT_LENGTH_FOR_GERMAN = 12;
    private static final HashMap<String, Integer> sLanguageToMaximumAutoCorrectionWithSpaceLength =
            new HashMap<>();
    static {
        // TODO: should we add Finnish here?
        // TODO: This should not be hardcoded here but be written in the dictionary header
        sLanguageToMaximumAutoCorrectionWithSpaceLength.put(Locale.GERMAN.getLanguage(),
                MAXIMUM_AUTO_CORRECT_LENGTH_FOR_GERMAN);
    }

    private float mAutoCorrectionThreshold;
    private float mPlausibilityThreshold;

    public Suggest(final DictionaryFacilitator dictionaryFacilitator) {
        mDictionaryFacilitator = dictionaryFacilitator;
    }

    /**
     * Set the normalized-score threshold for a suggestion to be considered strong enough that we
     * will auto-correct to this.
     * @param threshold the threshold
     */
    public void setAutoCorrectionThreshold(final float threshold) {
        mAutoCorrectionThreshold = threshold;
    }

    /**
     * Set the normalized-score threshold for what we consider a "plausible" suggestion, in
     * the same dimension as the auto-correction threshold.
     * @param threshold the threshold
     */
    public void setPlausibilityThreshold(final float threshold) {
        mPlausibilityThreshold = threshold;
    }

    public interface OnGetSuggestedWordsCallback {
        public void onGetSuggestedWords(final SuggestedWords suggestedWords);
    }

    public void getSuggestedWords(final WordComposer wordComposer,
            final NgramContext ngramContext, final Keyboard keyboard,
            final SettingsValuesForSuggestion settingsValuesForSuggestion,
            final boolean isCorrectionEnabled, final int inputStyle, final int sequenceNumber,
            final OnGetSuggestedWordsCallback callback) {
        if (wordComposer.isBatchMode()) {
            getSuggestedWordsForBatchInput(wordComposer, ngramContext, keyboard,
                    settingsValuesForSuggestion, inputStyle, sequenceNumber, callback);
        } else {
            getSuggestedWordsForNonBatchInput(wordComposer, ngramContext, keyboard,
                    settingsValuesForSuggestion, inputStyle, isCorrectionEnabled,
                    sequenceNumber, callback);
        }
    }

    private static ArrayList<SuggestedWordInfo> getTransformedSuggestedWordInfoList(
            final WordComposer wordComposer, final SuggestionResults results,
            final int trailingSingleQuotesCount, final Locale defaultLocale) {
        final boolean shouldMakeSuggestionsAllUpperCase = wordComposer.isAllUpperCase()
                && !wordComposer.isResumed();
        final boolean isOnlyFirstCharCapitalized =
                wordComposer.isOrWillBeOnlyFirstCharCapitalized();

        final ArrayList<SuggestedWordInfo> suggestionsContainer = new ArrayList<>(results);
        final int suggestionsCount = suggestionsContainer.size();
        if (isOnlyFirstCharCapitalized || shouldMakeSuggestionsAllUpperCase
                || 0 != trailingSingleQuotesCount) {
            for (int i = 0; i < suggestionsCount; ++i) {
                final SuggestedWordInfo wordInfo = suggestionsContainer.get(i);
                final Locale wordLocale = (wordInfo.mSourceDict != null) ? wordInfo.mSourceDict.mLocale : null;
                final SuggestedWordInfo transformedWordInfo = getTransformedSuggestedWordInfo(
                        wordInfo, null == wordLocale ? defaultLocale : wordLocale,
                        shouldMakeSuggestionsAllUpperCase, isOnlyFirstCharCapitalized,
                        trailingSingleQuotesCount);
                suggestionsContainer.set(i, transformedWordInfo);
            }
        }
        return suggestionsContainer;
    }

    private static SuggestedWordInfo getWhitelistedWordInfoOrNull(
            @Nonnull final ArrayList<SuggestedWordInfo> suggestions) {
        if (suggestions.isEmpty()) {
            return null;
        }
        final SuggestedWordInfo firstSuggestedWordInfo = suggestions.get(0);
        if (!firstSuggestedWordInfo.isKindOf(SuggestedWordInfo.KIND_WHITELIST)) {
            return null;
        }
        return firstSuggestedWordInfo;
    }

    public Set<Integer> getValidNextCodePoints(final WordComposer wordComposer) {
        final ArrayList<Integer> nextCodePoints = mDictionaryFacilitator.getValidNextCodePoints(
                wordComposer.getComposedDataSnapshot()
        );

        return new HashSet<>(nextCodePoints);
    }

    public static SuggestedWords obtainNonBatchedInputSuggestedWords(
            final WordComposer wordComposer, final int inputStyleIfNotPrediction,
            final boolean isCorrectionEnabled, final int sequenceNumber,
            final Locale locale, final SuggestionResults suggestionResults,
            final float autoCorrectionThreshold, final boolean numberRowActive
    ) {
        return obtainNonBatchedInputSuggestedWords(wordComposer, inputStyleIfNotPrediction,
                isCorrectionEnabled, sequenceNumber, locale, suggestionResults,
                autoCorrectionThreshold, numberRowActive, null);
    }

    // Gracie's Keyboard: Spanish words that almost always carry an accent but are valid
    // without it (so the dictionary never corrects them).
    private static final java.util.List<String> PAST_HINT_WORDS = java.util.Arrays.asList(
            "yo", "ya", "ayer", "anoche", "anteayer", "reci\u00e9n", "recien", "apenas", "luego",
            "despu\u00e9s", "despues", "entonces", "hoy", "ahorita");

    // With these, "-e" is nearly always the past: "ayer llegue" -> "llegu\u00e9".
    private static final java.util.List<String> SURE_PAST_WORDS = java.util.Arrays.asList(
            "ayer", "anoche", "anteayer");

    // With the other hint words, these two words back mean "-e" is usually right as typed:
    // "que yo pase", "cuando ya llegue", "si hoy gane".
    private static final java.util.List<String> NOT_PAST_WORDS = java.util.Arrays.asList(
            "que", "cuando", "aunque", "si", "mientras", "como", "donde",
            "ojal\u00e1", "ojala");

    // Words whose "\u00e9" form is not a past: present of -er/-ir verbs ("ya corre") and
    // everyday words ("hoy tarde", "despu\u00e9s sobre todo").
    private static final java.util.List<String> NEVER_PAST_WORDS = java.util.Arrays.asList(
            "corre", "parte", "escribe", "recibe", "rompe", "vende", "aprende", "responde",
            "decide", "existe", "ocurre", "permite", "insiste", "sufre", "asume", "comete",
            "promete", "cumple", "barre", "tarde", "sobre");

    // Spelled without accent or \u00f1 they are in the dictionary (or close), so the native
    // corrector often leaves them. Pairs: typed, fixed.
    private static final String[] ACCENT_ALWAYS = {
            "mas", "m\u00e1s", "anos", "a\u00f1os", "ano", "a\u00f1o", "musica", "m\u00fasica",
            "linea", "l\u00ednea", "lineas", "l\u00edneas", "sera", "ser\u00e1",
            "serian", "ser\u00edan", "tenia", "ten\u00eda", "dolar", "d\u00f3lar",
            "dolares", "d\u00f3lares", "montanas", "monta\u00f1as", "japones", "japon\u00e9s",
            "petroleo", "petr\u00f3leo", "kilometro", "kil\u00f3metro",
            "escandalo", "esc\u00e1ndalo", "arqueologia", "arqueolog\u00eda",
            "autovia", "autov\u00eda", "caserio", "caser\u00edo", "margenes", "m\u00e1rgenes",
            "ensena", "ense\u00f1a", "enseno", "ense\u00f1\u00f3", "ensenar", "ense\u00f1ar",
            "cunado", "cu\u00f1ado", "purpura", "p\u00farpura", "neoclasico", "neocl\u00e1sico",
            "cafe", "caf\u00e9", "cancion", "canci\u00f3n", "corazon", "coraz\u00f3n",
            "telefono", "tel\u00e9fono"
    };

    // Common finger and spelling slips, including words written together. None of the typed
    // forms is a real word worth keeping. Pairs: typed, fixed.
    private static final String[] TYPO_ALWAYS = {
            "qeu", "que", "vamso", "vamos", "grasias", "gracias", "graicas", "gracias",
            "aora", "ahora", "ahroa", "ahora", "tanbien", "tambi\u00e9n",
            "tambein", "tambi\u00e9n", "porqe", "porque", "porqeu", "porque", "estoi", "estoy",
            "haver", "haber", "hize", "hice", "llendo", "yendo", "aver", "a ver",
            "enserio", "en serio", "osea", "o sea", "nose", "no s\u00e9", "porfavor", "por favor",
            "aveces", "a veces", "talvez", "tal vez", "derrepente", "de repente",
            "sinembargo", "sin embargo", "poreso", "por eso", "deacuerdo", "de acuerdo",
            "atravez", "a trav\u00e9s", "atrav\u00e9s", "a trav\u00e9s",
            "nisiquiera", "ni siquiera", "apartir", "a partir", "envez", "en vez"
    };

    // These are also verbs or other words ("yo ejercito"), so they need the word before.
    private static final String[][] ACCENT_AFTER = {
            // previous words, then typed/fixed pairs
            {"un del al este ese el mi tu su cada"},
            {
            "numero", "n\u00famero", "titulo", "t\u00edtulo", "genero", "g\u00e9nero",
            "termino", "t\u00e9rmino", "ejercito", "ej\u00e9rcito", "publico", "p\u00fablico",
            "medico", "m\u00e9dico", "musico", "m\u00fasico", "articulo", "art\u00edculo",
            "circulo", "c\u00edrculo", "grafico", "gr\u00e1fico", "vinculo", "v\u00ednculo"
            },
            // previous words, then typed/fixed pairs
            {"la una las unas esta esa mi tu su cada"},
            {
            "ultima", "\u00faltima", "ultimas", "\u00faltimas", "pagina", "p\u00e1gina",
            "paginas", "p\u00e1ginas", "maquina", "m\u00e1quina", "maquinas", "m\u00e1quinas"
            },
            // previous words, then typed/fixed pairs
            {"el en de un al del su mi"},
            {
            "ingles", "ingl\u00e9s"
            },
            // previous words, then typed/fixed pairs
            {"el al del un por mi tu su este"},
            {
            "ultimo", "\u00faltimo"
            },
    };

    // The n-th previous word in lower case, without the signs stuck in front of it, so that
    // "\u00bfmi" or "\u00a1ayer" count as "mi" and "ayer".
    @Nullable
    private static String prevWord(@Nullable final NgramContext ngramContext, final int n) {
        final CharSequence word = ngramContext == null ? null : ngramContext.getNthPrevWord(n);
        if (word == null) return null;
        final String w = word.toString();
        int start = 0;
        while (start < w.length() && !Character.isLetterOrDigit(w.charAt(start))) start++;
        return w.substring(start).toLowerCase(Locale.ROOT);
    }

    @Nullable
    private static String getListedAccentFix(final String lower,
            @Nullable final NgramContext ngramContext) {
        for (int i = 0; i < ACCENT_ALWAYS.length; i += 2) {
            if (ACCENT_ALWAYS[i].equals(lower)) return ACCENT_ALWAYS[i + 1];
        }
        for (int i = 0; i < TYPO_ALWAYS.length; i += 2) {
            if (TYPO_ALWAYS[i].equals(lower)) return TYPO_ALWAYS[i + 1];
        }
        final String p = prevWord(ngramContext, 1);
        if (p == null) return null;
        for (int g = 0; g < ACCENT_AFTER.length; g += 2) {
            if (!java.util.Arrays.asList(ACCENT_AFTER[g][0].split(" ")).contains(p)) continue;
            final String[] pairs = ACCENT_AFTER[g + 1];
            for (int i = 0; i < pairs.length; i += 2) {
                if (pairs[i].equals(lower)) return pairs[i + 1];
            }
        }
        return null;
    }

    private static String getSpanishAccentFix(final Locale locale, final String typed,
            @Nullable final NgramContext ngramContext,
            @Nullable final SuggestionResults suggestionResults) {
        if (locale == null || !"es".equals(locale.getLanguage()) || typed == null) return null;
        final String lower = typed.toLowerCase(Locale.ROOT);
        final String fixed;
        switch (lower) {
            case "adios": fixed = "adi\u00f3s"; break;
            case "ademas": fixed = "adem\u00e1s"; break;
            case "espanol": fixed = "espa\u00f1ol"; break;
            case "espanola": fixed = "espa\u00f1ola"; break;
            case "espanoles": fixed = "espa\u00f1oles"; break;
            case "manana": fixed = "ma\u00f1ana"; break;
            case "nino": fixed = "ni\u00f1o"; break;
            case "nina": fixed = "ni\u00f1a"; break;
            case "ninos": fixed = "ni\u00f1os"; break;
            case "ninas": fixed = "ni\u00f1as"; break;
            case "senor": fixed = "se\u00f1or"; break;
            case "senora": fixed = "se\u00f1ora"; break;
            case "pequeno": fixed = "peque\u00f1o"; break;
            case "pequena": fixed = "peque\u00f1a"; break;
            case "carino": fixed = "cari\u00f1o"; break;
            case "extrano": fixed = "extra\u00f1o"; break;
            case "sueno": fixed = "sue\u00f1o"; break;
            case "tambien": fixed = "tambi\u00e9n"; break;
            case "aqui": fixed = "aqu\u00ed"; break;
            case "alli": fixed = "all\u00ed"; break;
            case "ahi": fixed = "ah\u00ed"; break;
            case "asi": fixed = "as\u00ed"; break;
            case "todavia": fixed = "todav\u00eda"; break;
            case "quizas": fixed = "quiz\u00e1s"; break;
            case "jamas": fixed = "jam\u00e1s"; break;
            case "detras": fixed = "detr\u00e1s"; break;
            case "atras": fixed = "atr\u00e1s"; break;
            case "ningun": fixed = "ning\u00fan"; break;
            case "algun": fixed = "alg\u00fan"; break;
            case "segun": fixed = "seg\u00fan"; break;
            case "facil": fixed = "f\u00e1cil"; break;
            case "dificil": fixed = "dif\u00edcil"; break;
            case "despues": fixed = "despu\u00e9s"; break;
            case "dia": fixed = "d\u00eda"; break;
            case "dias": fixed = "d\u00edas"; break;
            case "tenes": fixed = "ten\u00e9s"; break;
            case "queres": fixed = "quer\u00e9s"; break;
            case "podes": fixed = "pod\u00e9s"; break;
            case "mama":
            case "papa": {
                // "mi papa" yes, "la papa" (potato) / "el papa" (pope) no.
                final String p = prevWord(ngramContext, 1);
                if (p == null) return null;
                if (!p.equals("mi") && !p.equals("tu") && !p.equals("su")) return null;
                fixed = lower.equals("mama") ? "mam\u00e1" : "pap\u00e1";
                break;
            }
            default: {
                final String listed = getListedAccentFix(lower, ngramContext);
                if (listed != null) {
                    fixed = listed;
                    break;
                }
                // "termine" -> "termin\u00e9" after "yo/ya/ayer..." (only if the dictionary knows it)
                if (lower.length() < 5 || !lower.endsWith("e") || suggestionResults == null) return null;
                final String hint = prevWord(ngramContext, 1);
                if (hint == null || NEVER_PAST_WORDS.contains(lower)) return null;
                if (!PAST_HINT_WORDS.contains(hint)) return null;
                if (!SURE_PAST_WORDS.contains(hint)) {
                    final String beforeHint = prevWord(ngramContext, 2);
                    if (beforeHint != null && NOT_PAST_WORDS.contains(beforeHint)) {
                        return null;
                    }
                }
                final String candidate = lower.substring(0, lower.length() - 1) + "\u00e9";
                boolean known = false;
                for (final SuggestedWordInfo info : suggestionResults) {
                    if (candidate.equalsIgnoreCase(info.mWord)) { known = true; break; }
                }
                if (!known) return null;
                fixed = candidate;
            }
        }
        return Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1)
                : fixed;
    }

    public static SuggestedWords obtainNonBatchedInputSuggestedWords(
            final WordComposer wordComposer, final int inputStyleIfNotPrediction,
            final boolean isCorrectionEnabled, final int sequenceNumber,
            final Locale locale, final SuggestionResults suggestionResults,
            final float autoCorrectionThreshold, final boolean numberRowActive,
            @Nullable final NgramContext ngramContext
    ) {
        final String typedWordString = wordComposer.getTypedWord();
        if (wordComposer.isComposingWord()) {
            final String accentFix = getSpanishAccentFix(locale, typedWordString, ngramContext,
                    suggestionResults);
            if (accentFix != null) {
                suggestionResults.add(new SuggestedWordInfo(accentFix, "" /* prevWordsContext */,
                        SuggestedWordInfo.MAX_SCORE - 1, SuggestedWordInfo.KIND_WHITELIST,
                        Dictionary.DICTIONARY_USER_TYPED,
                        SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                        SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
            }
        }
        final int trailingSingleQuotesCount =
                StringUtils.getTrailingSingleQuotesCount(typedWordString);
        final String consideredWord = trailingSingleQuotesCount > 0
                ? typedWordString.substring(0, typedWordString.length() - trailingSingleQuotesCount)
                : typedWordString;

        final ArrayList<SuggestedWordInfo> suggestionsContainer =
                getTransformedSuggestedWordInfoList(wordComposer, suggestionResults,
                        trailingSingleQuotesCount, locale);

        boolean foundInDictionary = false;
        Dictionary sourceDictionaryOfRemovedWord = null;
        for (final SuggestedWordInfo info : suggestionsContainer) {
            // Search for the best dictionary, defined as the first one with the highest match
            // quality we can find.
            if (!foundInDictionary && typedWordString.equals(info.mWord)) {
                // Use this source if the old match had lower quality than this match
                sourceDictionaryOfRemovedWord = info.mSourceDict;
                foundInDictionary = true;
                break;
            }
        }

        final int firstOcurrenceOfTypedWordInSuggestions =
                SuggestedWordInfo.removeDups("", suggestionsContainer);

        final SuggestedWordInfo whitelistedWordInfo =
                getWhitelistedWordInfoOrNull(suggestionsContainer);
        final String whitelistedWord = whitelistedWordInfo == null
                ? null : whitelistedWordInfo.mWord;
        final boolean resultsArePredictions = !wordComposer.isComposingWord();

        // normal dictionary has "i" -> "I" shortcut but some experimental ones don't
        final boolean consideredWordIsLongEnough = (consideredWord.length() > 1) ||
                (consideredWord.equalsIgnoreCase("i") && locale != null && locale.getLanguage().equals("en"));

        // We allow auto-correction if whitelisting is not required or the word is whitelisted,
        // or if the word had more than one char and was not suggested.
        final boolean allowsToBeAutoCorrected =
                (SHOULD_AUTO_CORRECT_USING_NON_WHITE_LISTED_SUGGESTION || whitelistedWord != null)
                || (consideredWordIsLongEnough && (sourceDictionaryOfRemovedWord == null));
        final boolean hasAutoCorrection;
        // If correction is not enabled, we never auto-correct. This is for example for when
        // the setting "Auto-correction" is "off": we still suggest, but we don't auto-correct.
        if (!isCorrectionEnabled
                // If the word does not allow to be auto-corrected, then we don't auto-correct.
                || !allowsToBeAutoCorrected
                // If we are doing prediction, then we never auto-correct of course
                || resultsArePredictions
                // If we don't have suggestion results, we can't evaluate the first suggestion
                // for auto-correction
                || suggestionResults.isEmpty()
                // If the word has dashes, we never auto-correct because it had to have been
                // typed with a lot of care
                || wordComposer.hasDashes()
                // If the word has digits, we never auto-correct because it's likely the word
                // was type with a lot of care, unless number row is active
                || (wordComposer.hasDigits() && !numberRowActive)
                // If the word is entirely digits, never autocorrect regardless of number row
                // being active or not
                || wordComposer.isEntirelyDigits()
                // If it's an ordinal (1st, 2nd, 3rd), do not autocorrect
                //|| wordComposer.isOrdinal(locale)
                // If it starts with a digit, do not autocorrect
                || wordComposer.startsWithDigit()
                // If it's attached to a non word, do not autocorrect
                || wordComposer.isAttachedToNonWord()
                // If the word is mostly caps, we never auto-correct because this is almost
                // certainly intentional (and careful input)
                || wordComposer.isMostlyCaps()
                // We never auto-correct when suggestions are resumed because it would be unexpected
                || wordComposer.isResumed()
                // If the user just rejected a swipe input, it's likely they're typing a word that
                // isn't in the dictionary because swiping isn't working, so skip autocorrect for
                // this case.
                || wordComposer.getRejectedBatchModeSuggestion() != null
                // If we don't have a main dictionary, we never want to auto-correct. The reason
                // for this is, the user may have a contact whose name happens to match a valid
                // word in their language, and it will unexpectedly auto-correct. For example, if
                // the user types in English with no dictionary and has a "Will" in their contact
                // list, "will" would always auto-correct to "Will" which is unwanted. Hence, no
                // main dict => no auto-correct. Also, it would probably get obnoxious quickly.
                // TODO: now that we have personalization, we may want to re-evaluate this decision
                //|| !mDictionaryFacilitator.hasAtLeastOneInitializedMainDictionary()
                // If the first suggestion is a shortcut we never auto-correct to it, regardless
                // of how strong it is (allowlist entries are not KIND_SHORTCUT but KIND_WHITELIST).
                // TODO: we may want to have shortcut-only entries auto-correct in the future.
                || suggestionResults.first().isKindOf(SuggestedWordInfo.KIND_SHORTCUT)
                // Don't do it if it looks like a URL (or email address)
                // Spanish: "esperale"/"contale" are verb + "le", don't turn them into "-se"
                || isLeChangedToSe(typedWordString, suggestionResults.first().mWord)
                || isInformalSpanishChange(locale, typedWordString, suggestionResults.first().mWord)
                || isRejectedCorrection(typedWordString)
                || isDeliberateSpelling(locale, typedWordString)
                // Unknown word with a capital typed by hand: probably a name
                || (sourceDictionaryOfRemovedWord == null && isNameChange(locale,
                        typedWordString, suggestionResults.first().mWord,
                        wordComposer.wasAutoCapitalized(),
                        ngramContext == null || ngramContext.isBeginningOfSentenceContext()))
                || StringUtils.lastPartLooksLikeURL(typedWordString)) {
            hasAutoCorrection = false;
        } else {
            final SuggestedWordInfo firstSuggestion = suggestionResults.first();
            if (suggestionResults.mFirstSuggestionExceedsConfidenceThreshold
                    && firstOcurrenceOfTypedWordInSuggestions != 0) {
                hasAutoCorrection = true;
            } else if (!AutoCorrectionUtils.suggestionExceedsThreshold(
                    firstSuggestion, consideredWord, autoCorrectionThreshold)) {
                // Score is too low for autocorrect
                hasAutoCorrection = false;
            } else {
                // We have a high score, so we need to check if this suggestion is in the correct
                // form to allow auto-correcting to it in this language. For details of how this
                // is determined, see #isAllowedByAutoCorrectionWithSpaceFilter.
                // TODO: this should not have its own logic here but be handled by the dictionary.
                hasAutoCorrection = isAllowedByAutoCorrectionWithSpaceFilter(firstSuggestion);
            }
        }

        final SuggestedWordInfo typedWordInfo = new SuggestedWordInfo(typedWordString,
                "" /* prevWordsContext */, SuggestedWordInfo.MAX_SCORE,
                SuggestedWordInfo.KIND_TYPED,
                null == sourceDictionaryOfRemovedWord ? Dictionary.DICTIONARY_USER_TYPED
                        : sourceDictionaryOfRemovedWord,
                SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */);
        if (!TextUtils.isEmpty(typedWordString)) {
            suggestionsContainer.add(0, typedWordInfo);
        }

        final ArrayList<SuggestedWordInfo> suggestionsList;
        if (DBG && !suggestionsContainer.isEmpty()) {
            suggestionsList = getSuggestionsInfoListWithDebugInfo(typedWordString,
                    suggestionsContainer);
        } else {
            suggestionsList = suggestionsContainer;
        }

        final int inputStyle;
        if (resultsArePredictions) {
            inputStyle = suggestionResults.mIsBeginningOfSentence
                    ? SuggestedWords.INPUT_STYLE_BEGINNING_OF_SENTENCE_PREDICTION
                    : SuggestedWords.INPUT_STYLE_PREDICTION;
        } else {
            inputStyle = inputStyleIfNotPrediction;
        }

        final boolean isTypedWordValid = firstOcurrenceOfTypedWordInSuggestions > -1
                || (!resultsArePredictions && !allowsToBeAutoCorrected);
        return new SuggestedWords(suggestionsList,
                suggestionResults.mRawSuggestions, typedWordInfo,
                isTypedWordValid,
                hasAutoCorrection /* willAutoCorrect */,
                false /* isObsoleteSuggestions */, inputStyle, sequenceNumber);
    }

    // Returns whether the provided codepoint should trigger an autocorrection
    public static boolean shouldCodePointAutocorrect(final int codePoint) {
        // Dash will never autocorrect because the autocorrect currently doesn't take the dash
        // suffix into account, this leads to it miscorrecting prefixes like "un-" to "in-"
        // because in most cases, "un" is a typo of "in"
        return codePoint != '-' &&
                // Email addresses should not be corrected
                codePoint != '@' &&
                // Code, etc
                codePoint != '`' && codePoint != '_';
    }


    // Retrieves suggestions for non-batch input (typing, recorrection, predictions...)
    // and calls the callback function with the suggestions.
    private void getSuggestedWordsForNonBatchInput(final WordComposer wordComposer,
            final NgramContext ngramContext, final Keyboard keyboard,
            final SettingsValuesForSuggestion settingsValuesForSuggestion,
            final int inputStyleIfNotPrediction, final boolean isCorrectionEnabled,
            final int sequenceNumber, final OnGetSuggestedWordsCallback callback) {
        final SuggestionResults suggestionResults = mDictionaryFacilitator.getSuggestionResults(
                wordComposer.getComposedDataSnapshot(), ngramContext, keyboard,
                settingsValuesForSuggestion, SESSION_ID_TYPING, inputStyleIfNotPrediction);
        final Locale locale = mDictionaryFacilitator.getPrimaryLocale();

        callback.onGetSuggestedWords(
            obtainNonBatchedInputSuggestedWords(wordComposer, inputStyleIfNotPrediction,
                isCorrectionEnabled, sequenceNumber, locale, suggestionResults, mAutoCorrectionThreshold,
                    keyboard.mId.mNumberRow, ngramContext)
        );
    }

    // Spanish: swiping also gives forms like "musica" or "enserio", because they are in the
    // dictionary. Puts the fixed word first and keeps the swiped one right after it.
    private static void addSwipeAccentFix(final Locale locale,
            final ArrayList<SuggestedWordInfo> suggestions,
            @Nullable final NgramContext ngramContext, @Nullable final String rejected) {
        if (locale == null || !"es".equals(locale.getLanguage()) || suggestions.isEmpty()) return;
        final SuggestedWordInfo top = suggestions.get(0);
        final String word = top.mWord;
        if (word.isEmpty() || isRejectedCorrection(word)) return;
        String fixed = getListedAccentFix(word.toLowerCase(Locale.ROOT), ngramContext);
        // Two words ("en serio") are left to typing: a swipe is one word.
        if (fixed == null || fixed.indexOf(' ') >= 0) return;
        if (word.length() > 1 && word.equals(word.toUpperCase(locale))) {
            fixed = fixed.toUpperCase(locale);
        } else if (Character.isUpperCase(word.charAt(0))) {
            fixed = Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1);
        }
        if (fixed.equals(rejected)) return;
        suggestions.add(0, new SuggestedWordInfo(fixed, "" /* prevWordsContext */, top.mScore,
                SuggestedWordInfo.KIND_CORRECTION, top.mSourceDict,
                SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
    }

    // Retrieves suggestions for the batch input
    // and calls the callback function with the suggestions.
    private void getSuggestedWordsForBatchInput(final WordComposer wordComposer,
            final NgramContext ngramContext, final Keyboard keyboard,
            final SettingsValuesForSuggestion settingsValuesForSuggestion,
            final int inputStyle, final int sequenceNumber,
            final OnGetSuggestedWordsCallback callback) {
        final SuggestionResults suggestionResults = mDictionaryFacilitator.getSuggestionResults(
                wordComposer.getComposedDataSnapshot(), ngramContext, keyboard,
                settingsValuesForSuggestion, SESSION_ID_GESTURE, inputStyle);
        // For transforming words that don't come from a dictionary, because it's our best bet
        final Locale locale = mDictionaryFacilitator.getPrimaryLocale();
        final ArrayList<SuggestedWordInfo> suggestionsContainer =
                new ArrayList<>(suggestionResults);
        final int suggestionsCount = suggestionsContainer.size();
        final boolean isFirstCharCapitalized = wordComposer.wasShiftedNoLock();
        final boolean isAllUpperCase = wordComposer.isAllUpperCase();
        if (isFirstCharCapitalized || isAllUpperCase) {
            for (int i = 0; i < suggestionsCount; ++i) {
                final SuggestedWordInfo wordInfo = suggestionsContainer.get(i);
                final Locale wordlocale = (wordInfo.mSourceDict != null) ? wordInfo.mSourceDict.mLocale : null;
                final SuggestedWordInfo transformedWordInfo = getTransformedSuggestedWordInfo(
                        wordInfo, null == wordlocale ? locale : wordlocale, isAllUpperCase,
                        isFirstCharCapitalized, 0 /* trailingSingleQuotesCount */);
                suggestionsContainer.set(i, transformedWordInfo);
            }
        }

        if (SHOULD_REMOVE_PREVIOUSLY_REJECTED_SUGGESTION
                && suggestionsContainer.size() > 1
                && TextUtils.equals(suggestionsContainer.get(0).mWord,
                   wordComposer.getRejectedBatchModeSuggestion())) {
            final SuggestedWordInfo rejected = suggestionsContainer.remove(0);
            Log.i(TAG, "Swipe: Swapping top candidate [ " + rejected.mWord + " ] as it was previously rejected by user");
            suggestionsContainer.add(1, rejected);
        }
        addSwipeAccentFix(locale, suggestionsContainer, ngramContext,
                wordComposer.getRejectedBatchModeSuggestion());
        SuggestedWordInfo.removeDups(null /* typedWord */, suggestionsContainer);

        // For some reason some suggestions with MIN_VALUE are making their way here.
        // TODO: Find a more robust way to detect distracters.
        for (int i = suggestionsContainer.size() - 1; i >= 0; --i) {
            if (suggestionsContainer.get(i).mScore < SUPPRESS_SUGGEST_THRESHOLD) {
                suggestionsContainer.remove(i);
            }
        }

        // In the batch input mode, the most relevant suggested word should act as a "typed word"
        // (typedWordValid=true), not as an "auto correct word" (willAutoCorrect=false).
        // Note that because this method is never used to get predictions, there is no need to
        // modify inputType such in getSuggestedWordsForNonBatchInput.
        final SuggestedWordInfo pseudoTypedWordInfo = suggestionsContainer.isEmpty() ? null
                : suggestionsContainer.get(0);

        callback.onGetSuggestedWords(new SuggestedWords(suggestionsContainer,
                suggestionResults.mRawSuggestions,
                pseudoTypedWordInfo,
                true /* typedWordValid */,
                false /* willAutoCorrect */,
                false /* isObsoleteSuggestions */,
                inputStyle, sequenceNumber));
    }

    private static ArrayList<SuggestedWordInfo> getSuggestionsInfoListWithDebugInfo(
            final String typedWord, final ArrayList<SuggestedWordInfo> suggestions) {
        final SuggestedWordInfo typedWordInfo = suggestions.get(0);
        typedWordInfo.setDebugString("+");
        final int suggestionsSize = suggestions.size();
        final ArrayList<SuggestedWordInfo> suggestionsList = new ArrayList<>(suggestionsSize);
        suggestionsList.add(typedWordInfo);
        // Note: i here is the index in mScores[], but the index in mSuggestions is one more
        // than i because we added the typed word to mSuggestions without touching mScores.
        for (int i = 0; i < suggestionsSize - 1; ++i) {
            final SuggestedWordInfo cur = suggestions.get(i + 1);
            final float normalizedScore = BinaryDictionaryUtils.calcNormalizedScore(
                    typedWord, cur.toString(), cur.mScore);
            final String scoreInfoString;
            if (normalizedScore > 0) {
                scoreInfoString = String.format(
                        Locale.ROOT, "%d (%4.2f), %s", cur.mScore, normalizedScore,
                         cur.mSourceDict == null ? "null" : cur.mSourceDict.mDictType);
            } else {
                scoreInfoString = Integer.toString(cur.mScore);
            }
            cur.setDebugString(scoreInfoString);
            suggestionsList.add(cur);
        }
        return suggestionsList;
    }

    private static char baseFirstChar(final String w) {
        final String n = java.text.Normalizer.normalize(w, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        return n.isEmpty() ? 0 : n.charAt(0);
    }

    // Spanish: informal words ("wacho", "andate", "hacelo") should not be turned into other
    // words. Real typos like b/v, c/s/z/k/q, g/j or a missing silent h are still corrected.
    private static boolean isInformalSpanishChange(final Locale locale, final String typed,
            final String suggestion) {
        if (locale == null || !"es".equals(locale.getLanguage())) return false;
        if (typed == null || suggestion == null || typed.length() < 3) return false;

        final char a = baseFirstChar(typed);
        final char b = baseFirstChar(suggestion);
        if (a != b && a != 'h' && b != 'h') {
            final String[] groups = { "bv", "cszkq", "gj" };
            boolean sameGroup = false;
            for (final String g : groups) {
                if (g.indexOf(a) >= 0 && g.indexOf(b) >= 0) sameGroup = true;
            }
            if (!sameGroup) return true;
        }

        // "hacelo" -> "hacerlo": verb + pronoun with the "r" missing
        final String t = typed.toLowerCase(Locale.ROOT);
        final String sg = suggestion.toLowerCase(Locale.ROOT);
        for (final String c : new String[] { "los", "las", "les", "lo", "la", "le", "nos", "me", "te", "se" }) {
            if (t.length() >= 5 && t.endsWith(c)
                    && sg.equals(t.substring(0, t.length() - c.length()) + "r" + c)) {
                return true;
            }
        }
        return false;
    }

    // Informal forms the dictionary lacks, respected as typed.
    private static final java.util.List<String> KEPT_INFORMAL = java.util.Arrays.asList(
            "mandame", "fijate", "avisame", "esperame", "tb", "xfa", "xk", "qsy", "grax", "tkm");

    // Spanish: stretched words ("holaaa", "nooo"), laughter ("jajajaja", "jsjsjs") and chat
    // abbreviations are written that way on purpose.
    private static boolean isDeliberateSpelling(final Locale locale, final String typed) {
        if (locale == null || !"es".equals(locale.getLanguage()) || typed == null) return false;
        final String t = typed.toLowerCase(Locale.ROOT);
        for (int i = 2; i < t.length(); i++) {
            if (Character.isLetter(t.charAt(i))
                    && t.charAt(i) == t.charAt(i - 1) && t.charAt(i) == t.charAt(i - 2)) {
                return true;
            }
        }
        return t.matches("a?(j[aeiou]){2,}j?|(j[sk]){2,}j?|(ha){3,}h?")
                || KEPT_INFORMAL.contains(t);
    }

    // Spanish: an unknown word she capitalized herself in the middle of a sentence is most
    // likely a name. Only accents, "\u00f1" and case may still be fixed ("Maria").
    private static boolean isNameChange(final Locale locale, final String typed,
            final String suggestion, final boolean autoCapitalized,
            final boolean beginningOfSentence) {
        if (locale == null || !"es".equals(locale.getLanguage())) return false;
        if (typed == null || suggestion == null || typed.isEmpty()) return false;
        if (autoCapitalized || beginningOfSentence
                || !Character.isUpperCase(typed.charAt(0))) {
            return false;
        }
        return !withoutMarks(typed).equals(withoutMarks(suggestion));
    }

    private static String withoutMarks(final String w) {
        return java.text.Normalizer.normalize(w, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    // Words whose correction she undid: not auto-corrected again while the keyboard keeps
    // running. Kept in memory only.
    private static final java.util.Set<String> REJECTED_CORRECTIONS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    public static void rememberRejectedCorrection(final String typed) {
        if (typed == null || typed.isEmpty()) return;
        REJECTED_CORRECTIONS.add(typed.toLowerCase(Locale.ROOT));
    }

    private static boolean isRejectedCorrection(final String typed) {
        return typed != null && REJECTED_CORRECTIONS.contains(typed.toLowerCase(Locale.ROOT));
    }

    private static boolean isLeChangedToSe(final String typed, final String suggestion) {
        if (typed == null || suggestion == null) return false;
        final String t = typed.toLowerCase(Locale.ROOT);
        final String sg = suggestion.toLowerCase(Locale.ROOT);
        return t.length() >= 5 && t.endsWith("le")
                && sg.equals(t.substring(0, t.length() - 2) + "se");
    }

    /**
     * Computes whether this suggestion should be blocked or not in this language
     *
     * This function implements a filter that avoids auto-correcting to suggestions that contain
     * spaces that are above a certain language-dependent character limit. In languages like German
     * where it's possible to concatenate many words, it often happens our dictionary does not
     * have the longer words. In this case, we offer a lot of unhelpful suggestions that contain
     * one or several spaces. Ideally we should understand what the user wants and display useful
     * suggestions by improving the dictionary and possibly having some specific logic. Until
     * that's possible we should avoid displaying unhelpful suggestions. But it's hard to tell
     * whether a suggestion is useful or not. So at least for the time being we block
     * auto-correction when the suggestion is long and contains a space, which should avoid the
     * worst damage.
     * This function is implementing that filter. If the language enforces no such limit, then it
     * always returns true. If the suggestion contains no space, it also returns true. Otherwise,
     * it checks the length against the language-specific limit.
     *
     * @param info the suggestion info
     * @return whether it's fine to auto-correct to this.
     */
    private static boolean isAllowedByAutoCorrectionWithSpaceFilter(final SuggestedWordInfo info) {
        final Locale locale = (info.mSourceDict != null) ? info.mSourceDict.mLocale : null;
        if (null == locale) {
            return true;
        }
        final Integer maximumLengthForThisLanguage =
                sLanguageToMaximumAutoCorrectionWithSpaceLength.get(locale.getLanguage());
        if (null == maximumLengthForThisLanguage) {
            // This language does not enforce a maximum length to auto-correction
            return true;
        }
        return info.mWord.length() <= maximumLengthForThisLanguage
                || -1 == info.mWord.indexOf(Constants.CODE_SPACE);
    }

    /* package for test */ static SuggestedWordInfo getTransformedSuggestedWordInfo(
            final SuggestedWordInfo wordInfo, final Locale locale, final boolean isAllUpperCase,
            final boolean isOnlyFirstCharCapitalized, final int trailingSingleQuotesCount) {
        final Locale safeLocale = locale == null ? Locale.ROOT : locale;
        final StringBuilder sb = new StringBuilder(wordInfo.mWord.length());
        if (isAllUpperCase) {
            sb.append(wordInfo.mWord.toUpperCase(safeLocale));
        } else if (isOnlyFirstCharCapitalized) {
            sb.append(StringUtils.capitalizeFirstCodePoint(wordInfo.mWord, safeLocale));
        } else {
            sb.append(wordInfo.mWord);
        }
        // Appending quotes is here to help people quote words. However, it's not helpful
        // when they type words with quotes toward the end like "it's" or "didn't", where
        // it's more likely the user missed the last character (or didn't type it yet).
        final int quotesToAppend = trailingSingleQuotesCount
                - (-1 == wordInfo.mWord.indexOf(Constants.CODE_SINGLE_QUOTE) ? 0 : 1);
        for (int i = quotesToAppend - 1; i >= 0; --i) {
            sb.appendCodePoint(Constants.CODE_SINGLE_QUOTE);
        }
        SuggestedWordInfo result = new SuggestedWordInfo(sb.toString(), wordInfo.mPrevWordsContext,
                wordInfo.mScore, wordInfo.mKindAndFlags,
                wordInfo.mSourceDict, wordInfo.mIndexOfTouchPointOfSecondWord,
                wordInfo.mAutoCommitFirstWordConfidence);

        result.mOriginatesFromTransformerLM = wordInfo.mOriginatesFromTransformerLM;
        result.mOriginatesFromSwipeModel    = wordInfo.mOriginatesFromSwipeModel;

        return result;
    }
}
