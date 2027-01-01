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
                autoCorrectionThreshold, numberRowActive, null, null);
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
            "promete", "cumple", "barre", "tarde", "sobre",
            "parece", "conoce", "recoge", "prende", "escabulle", "entreve",
            "desde", "porque", "parque", "carne", "buque", "chale");

    // Spelled without accent or \u00f1 they are in the dictionary (or close), so the native
    // corrector often leaves them. Pairs: typed, fixed.
    private static final String[] ACCENT_ALWAYS = {
            // future and past forms that are no word without the accent
            "estare", "estar\u00e9",
            "sere", "ser\u00e9",
            "tendre", "tendr\u00e9",
            "vendre", "vendr\u00e9",
            "saldre", "saldr\u00e9",
            "pondre", "pondr\u00e9",
            "querre", "querr\u00e9",
            "estaras", "estar\u00e1s",
            "haras", "har\u00e1s",
            "tendras", "tendr\u00e1s",
            "estara", "estar\u00e1",
            "estaran", "estar\u00e1n",
            "comio", "comi\u00f3",
            "vivio", "vivi\u00f3",
            "pidio", "pidi\u00f3",
            "murio", "muri\u00f3",
            "escribio", "escribi\u00f3",
            "durmio", "durmi\u00f3",
            "sintio", "sinti\u00f3",
            "perdio", "perdi\u00f3",
            "volvio", "volvi\u00f3",
            "conocio", "conoci\u00f3",
            "entendio", "entendi\u00f3",
            "nacio", "naci\u00f3",
            "abrio", "abri\u00f3",
            "respondio", "respondi\u00f3",
            "decidio", "decidi\u00f3",
            "mas", "m\u00e1s", "anos", "a\u00f1os", "ano", "a\u00f1o", "musica", "m\u00fasica",
            "linea", "l\u00ednea", "lineas", "l\u00edneas", "sera", "ser\u00e1",
            "serian", "ser\u00edan", "tenia", "ten\u00eda", "dolar", "d\u00f3lar",
            "dolares", "d\u00f3lares", "montanas", "monta\u00f1as", "japones", "japon\u00e9s",
            "petroleo", "petr\u00f3leo", "kilometro", "kil\u00f3metro",
            "escandalo", "esc\u00e1ndalo", "arqueologia", "arqueolog\u00eda",
            "autovia", "autov\u00eda", "caserio", "caser\u00edo", "margenes", "m\u00e1rgenes",
            "ensena", "ense\u00f1a", "enseno", "ense\u00f1o", "ensenar", "ense\u00f1ar",
            "cunado", "cu\u00f1ado", "purpura", "p\u00farpura", "neoclasico", "neocl\u00e1sico",
            "cafe", "caf\u00e9", "cancion", "canci\u00f3n", "corazon", "coraz\u00f3n",
            "telefono", "tel\u00e9fono",
            "habia", "hab\u00eda", "podria", "podr\u00eda", "podrias", "podr\u00edas",
            "queria", "quer\u00eda", "tendria", "tendr\u00eda", "tendrias", "tendr\u00edas",
            "debia", "deb\u00eda", "deberia", "deber\u00eda", "deberias", "deber\u00edas",
            "vivia", "viv\u00eda", "decia", "dec\u00eda", "habian", "hab\u00edan",
            "podian", "pod\u00edan", "querias", "quer\u00edas", "tenias", "ten\u00edas",
            "habria", "habr\u00eda", "habrias", "habr\u00edas", "haria", "har\u00eda",
            "harias", "har\u00edas", "gustaria", "gustar\u00eda", "estaria", "estar\u00eda",
            "estarias", "estar\u00edas", "iria", "ir\u00eda", "habiamos", "hab\u00edamos",
            "queriamos", "quer\u00edamos", "podriamos", "podr\u00edamos",
            "pinguino", "ping\u00fcino", "pinguinos", "ping\u00fcinos", "verguenza", "verg\u00fcenza",
            "bilinguismo", "biling\u00fcismo", "antiguedad", "antig\u00fcedad",
            "nicaraguense", "nicarag\u00fcense",
            // more everyday words that are no Spanish word without the accent
            "estan", "est\u00e1n",
            "estabamos", "est\u00e1bamos",
            "ibamos", "\u00edbamos",
            "eramos", "\u00e9ramos",
            "tenian", "ten\u00edan",
            "comiamos", "com\u00edamos",
            "podra", "podr\u00e1",
            "podras", "podr\u00e1s",
            "podran", "podr\u00e1n",
            "tendra", "tendr\u00e1",
            "tendran", "tendr\u00e1n",
            "habra", "habr\u00e1",
            "vendra", "vendr\u00e1",
            "dira", "dir\u00e1",
            "haran", "har\u00e1n",
            "increible", "incre\u00edble",
            "rapido", "r\u00e1pido",
            "proximo", "pr\u00f3ximo",
            "proxima", "pr\u00f3xima",
            "pelicula", "pel\u00edcula",
            "peliculas", "pel\u00edculas",
            "miercoles", "mi\u00e9rcoles",
            "sabado", "s\u00e1bado",
            "futbol", "f\u00fatbol",
            "movil", "m\u00f3vil",
            "lapiz", "l\u00e1piz",
            "carcel", "c\u00e1rcel",
            "arbol", "\u00e1rbol",
            "azucar", "az\u00facar",
            "simpatico", "simp\u00e1tico",
            "pais", "pa\u00eds",
            "paises", "pa\u00edses",
            "maiz", "ma\u00edz",
            "raiz", "ra\u00edz",
            "oir", "o\u00edr",
            "reir", "re\u00edr",
            "sonreir", "sonre\u00edr",
            "frio", "fr\u00edo",
            "tio", "t\u00edo",
            "tia", "t\u00eda",
            "energia", "energ\u00eda",
            "alegria", "alegr\u00eda",
            "policia", "polic\u00eda",
            "companero", "compa\u00f1ero",
            "companera", "compa\u00f1era",
            "cumpleanos", "cumplea\u00f1os",
            "bano", "ba\u00f1o",
            "banos", "ba\u00f1os"
    };

    // Names and places that are no other Spanish word without the accent, written with their
    // capital. Pairs: typed, fixed.
    private static final String[] PROPER_NAMES = {
            "maria", "Mar\u00eda", "sofia", "Sof\u00eda", "sebastian", "Sebasti\u00e1n",
            "andres", "Andr\u00e9s", "nicolas", "Nicol\u00e1s", "adrian", "Adri\u00e1n",
            "ramon", "Ram\u00f3n", "ivan", "Iv\u00e1n", "monica", "M\u00f3nica", "veronica", "Ver\u00f3nica",
            "mexico", "M\u00e9xico", "bogota", "Bogot\u00e1", "medellin", "Medell\u00edn",
            "cancun", "Canc\u00fan", "haiti", "Hait\u00ed", "panama", "Panam\u00e1", "peru", "Per\u00fa",
            "canada", "Canad\u00e1"
    };

    // True when the word is one of the names above, already written with its accent.
    public static boolean isListedName(final String word) {
        for (int i = 1; i < PROPER_NAMES.length; i += 2) {
            if (PROPER_NAMES[i].equalsIgnoreCase(word)) return true;
        }
        return false;
    }

    // Common finger and spelling slips, including words written together. None of the typed
    // forms is a real word worth keeping. Pairs: typed, fixed.
    private static final String[] TYPO_ALWAYS = {
            "haci", "as\u00ed", "ivamos", "\u00edbamos",
            "almenos", "al menos",
            "derepente", "de repente",
            "porsupuesto", "por supuesto",
            "aproposito", "a prop\u00f3sito",
            "qeu", "que", "vamso", "vamos", "grasias", "gracias", "graicas", "gracias",
            "aora", "ahora", "ahroa", "ahora", "tanbien", "tambi\u00e9n",
            "tambein", "tambi\u00e9n", "porqe", "porque", "porqeu", "porque", "estoi", "estoy",
            "haver", "haber", "hize", "hice", "llendo", "yendo", "aver", "a ver",
            "enserio", "en serio", "osea", "o sea", "nose", "no s\u00e9", "porfavor", "por favor",
            "aveces", "a veces", "talvez", "tal vez", "derrepente", "de repente",
            "sinembargo", "sin embargo", "poreso", "por eso", "deacuerdo", "de acuerdo",
            "atravez", "a trav\u00e9s", "atrav\u00e9s", "a trav\u00e9s",
            "nisiquiera", "ni siquiera", "apartir", "a partir", "envez", "en vez",
            // more spelling slips
            "nesesito", "necesito",
            "nesecito", "necesito",
            "nececito", "necesito",
            "haiga", "haya",
            "exelente", "excelente",
            "estube", "estuve",
            "estubo", "estuvo",
            "tubimos", "tuvimos",
            "tubieron", "tuvieron",
            "hiso", "hizo",
            "dijieron", "dijeron",
            "trajieron", "trajeron",
            "sienpre", "siempre",
            "tanpoco", "tampoco",
            "enpezar", "empezar",
            "mensage", "mensaje",
            "comigo", "conmigo",
            "qiero", "quiero",
            "amenudo", "a menudo",
            "depronto", "de pronto",
            "enrealidad", "en realidad",
            "alrrededor", "alrededor"
    };

    // These are also verbs or other words ("yo ejercito"), so they need the word before.
    private static final String[][] ACCENT_AFTER = {
            // "iva" is the tax after these, and a slip for "iba" after the others
            {"del sin m\u00e1s con"},
            {"iva", "IVA"},
            {"yo t\u00fa \u00e9l ella usted ya que se no me te c\u00f3mo"},
            {"iva", "iba", "ivas", "ibas"},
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
            // previous words, then typed/fixed pairs
            {"un del al este ese el mi tu su cada"},
            {
            "capitulo", "cap\u00edtulo", "trafico", "tr\u00e1fico", "calculo", "c\u00e1lculo",
            "liquido", "l\u00edquido", "oxigeno", "ox\u00edgeno", "filosofo", "fil\u00f3sofo",
            "transito", "tr\u00e1nsito", "solido", "s\u00f3lido", "dialogo", "di\u00e1logo",
            "diagnostico", "diagn\u00f3stico", "catalogo", "cat\u00e1logo", "modulo", "m\u00f3dulo",
            "deposito", "dep\u00f3sito", "animo", "\u00e1nimo", "triangulo", "tri\u00e1ngulo",
            "musculo", "m\u00fasculo", "arbitro", "\u00e1rbitro", "prologo", "pr\u00f3logo",
            "merito", "m\u00e9rito", "habito", "h\u00e1bito", "estomago", "est\u00f3mago",
            "limite", "l\u00edmite", "critico", "cr\u00edtico"
            },
            // previous words, then typed/fixed pairs
            {"los unos estos esos mis tus sus"},
            {
            "limites", "l\u00edmites", "arboles", "\u00e1rboles", "lideres", "l\u00edderes",
            "solidos", "s\u00f3lidos"
            },
            // previous words, then typed/fixed pairs
            {"una unas esta esa estas esas mi mis tu tus su sus cada"},
            {
            "critica", "cr\u00edtica", "criticas", "cr\u00edticas", "formula", "f\u00f3rmula",
            "mascara", "m\u00e1scara", "fabricas", "f\u00e1bricas", "practicas", "pr\u00e1cticas",
            "operas", "\u00f3peras"
            },
            // previous words, then typed/fixed pairs
            {"\u00e9l ella usted ya todo no aqu\u00ed ah\u00ed c\u00f3mo d\u00f3nde"},
            {
            "esta", "est\u00e1"
            },
            // previous words, then typed/fixed pairs
            {"t\u00fa ya no c\u00f3mo d\u00f3nde"},
            {
            "estas", "est\u00e1s"
            },
            // previous words, then typed/fixed pairs
            {"un"},
            {
            "te", "t\u00e9"
            },
            // previous words, then typed/fixed pairs
            {"he has ha hemos han hab\u00eda hab\u00edan de"},
            {
            "echo", "hecho"
            },
            // previous words, then typed/fixed pairs
            {"por de"},
            {
            "hay", "ah\u00ed"
            },
            // previous words, then typed/fixed pairs
            {"no"},
            {
            "ay", "hay"
            },
            // previous words, then typed/fixed pairs
            {"te me"},
            {
            "valla", "vaya"
            },
            // previous words, then typed/fixed pairs
            {"\u00e9l ella usted no nunca ya se"},
            {
            "tubo", "tuvo"
            },
            // previous words, then typed/fixed pairs
            {"yo \u00e9l ella me te se no"},
            {
            "iva", "iba"
            },
            // previous words, then typed/fixed pairs
            {"\u00e9l ella usted ayer"},
            {
            "llego", "lleg\u00f3", "paso", "pas\u00f3", "hablo", "habl\u00f3",
            "llamo", "llam\u00f3", "dejo", "dej\u00f3", "mando", "mand\u00f3",
            "quedo", "qued\u00f3", "tomo", "tom\u00f3", "miro", "mir\u00f3",
            "entro", "entr\u00f3", "compro", "compr\u00f3", "gano", "gan\u00f3",
            "busco", "busc\u00f3", "cambio", "cambi\u00f3", "llevo", "llev\u00f3",
            "contesto", "contest\u00f3", "termino", "termin\u00f3", "escucho", "escuch\u00f3",
            "pregunto", "pregunt\u00f3", "ayudo", "ayud\u00f3", "pago", "pag\u00f3",
            "olvido", "olvid\u00f3"
            },
            // previous words, then typed/fixed pairs
            {"yo ya te"},
            {
            "ire", "ir\u00e9", "hare", "har\u00e9", "vere", "ver\u00e9", "dire", "dir\u00e9", "sabre", "sabr\u00e9"
            },
            // previous words, then typed/fixed pairs
            {"voy vas va vamos van"},
            {
            "ha", "a"
            },
            // previous words, then typed/fixed pairs
            {"yo te me le lo no ya"},
            {
            "e", "he"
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

    // Words that give away the language of the sentence. Words that exist in both languages
    // ("a", "no", "me", "he", "has", "son", "sin") are left out on purpose.
    private static final java.util.List<String> SPANISH_MARKERS = java.util.Arrays.asList(
            "que", "el", "la", "los", "las", "un", "una", "de", "del", "al", "en", "y", "es",
            "por", "para", "con", "pero", "porque", "como", "cuando", "muy", "ya", "yo", "tu",
            "mi", "su", "se", "te", "le", "lo", "si", "ayer", "hoy", "esta", "estoy", "soy",
            "eres", "tengo", "quiero", "voy", "hay", "nos", "hola");

    private static final java.util.List<String> ENGLISH_MARKERS = java.util.Arrays.asList(
            "the", "an", "my", "your", "his", "her", "its", "our", "their", "i", "i'm", "you",
            "we", "they", "she", "it", "is", "are", "was", "were", "be", "have", "do", "does",
            "did", "don't", "can", "will", "not", "and", "of", "to", "in", "on", "with", "for",
            "this", "that", "what");

    // TRUE: the words before are Spanish; FALSE: English; null: can't tell. The nearest wins.
    @Nullable
    private static Boolean isSpanishSentence(@Nullable final NgramContext ngramContext) {
        for (int n = 1; n <= 3; n++) {
            final String w = prevWord(ngramContext, n);
            if (w == null) break;
            if (ENGLISH_MARKERS.contains(w)) return false;
            if (SPANISH_MARKERS.contains(w)
                    || w.matches(".*[\\u00e1\\u00e9\\u00ed\\u00f3\\u00fa\\u00f1].*")) {
                return true;
            }
        }
        return null;
    }

    // The language the Spanish rules should go by. With another keyboard active and Spanish as
    // a second language, they still apply when the sentence is in Spanish.
    private static Locale spanishRuleLocale(final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            @Nullable final NgramContext ngramContext) {
        if (locales == null || (primary != null && "es".equals(primary.getLanguage()))
                || !Boolean.TRUE.equals(isSpanishSentence(ngramContext))) {
            return primary;
        }
        for (final Locale l : locales) {
            if (l != null && "es".equals(l.getLanguage())) return l;
        }
        return primary;
    }

    private static boolean isSpanish(@Nullable final Locale l) {
        return l != null && "es".equals(l.getLanguage());
    }

    private static boolean isForeign(final SuggestedWordInfo info) {
        final Locale l = info.mSourceDict == null ? null : info.mSourceDict.mLocale;
        return l != null && !l.getLanguage().isEmpty() && !isSpanish(l);
    }

    // English forced corrections ("un" -> "in", "dame" -> "same") must not touch a word that
    // exists in Spanish, with or without accents. Removes them and returns true if so.
    private static boolean dropForeignForcedCorrections(final String typed,
            final SuggestionResults results, final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            @Nullable final NgramContext ngramContext) {
        if (!isSpanishActive(primary, locales) || typed == null || typed.isEmpty()
                || Boolean.FALSE.equals(isSpanishSentence(ngramContext))) {
            return false;
        }
        final String plain = withoutMarks(typed);
        boolean spanishWord = false;
        for (final SuggestedWordInfo info : results) {
            if (info.mSourceDict != null && isSpanish(info.mSourceDict.mLocale)
                    && !info.isKindOf(SuggestedWordInfo.KIND_WHITELIST)
                    && plain.equals(withoutMarks(info.mWord))) {
                spanishWord = true;
                break;
            }
        }
        if (!spanishWord) return false;
        final java.util.Iterator<SuggestedWordInfo> it = results.iterator();
        while (it.hasNext()) {
            final SuggestedWordInfo info = it.next();
            if (info.isKindOf(SuggestedWordInfo.KIND_WHITELIST) && isForeign(info)
                    && !typed.equalsIgnoreCase(info.mWord)) {
                it.remove();
            }
        }
        return true;
    }

    // Swiping gets the English shortcut target instead of the word ("un" arrives as "in").
    // Pairs: what arrives, the Spanish word. "note"/"notes" are common Spanish, so not listed;
    // "time" and "more" are rare Spanish forms and "tome"/"mire" are far more likely.
    private static final String[] SWIPE_FOREIGN_TARGETS = {
            "in", "un", "same", "dame", "have", "nave", "time", "tome", "more", "mire",
            "i'd", "id", "not", "bot"
    };

    // Whether a swiped word should go by the Spanish rules.
    private static boolean isSpanishSwipe(final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            @Nullable final NgramContext ngramContext) {
        final Boolean sentence = isSpanishSentence(ngramContext);
        boolean spanish = isSpanish(primary) && !Boolean.FALSE.equals(sentence);
        if (!spanish && locales != null && Boolean.TRUE.equals(sentence)) {
            for (final Locale l : locales) spanish |= isSpanish(l);
        }
        return spanish;
    }

    // Common Spanish words that the English dictionary only has with a capital ("Julio",
    // "Como"), so swiping can bring the capital in the middle of a sentence.
    private static final java.util.List<String> SWIPE_LOWERCASE = java.util.Arrays.asList(
            "julio", "sol", "victoria", "costa", "camino", "flores", "verde", "dan", "sean",
            "como", "nada", "vida", "ella", "uno", "segundo", "arte", "antigua", "baja",
            "buena", "boca", "palo", "mira", "plato", "amiga", "hermosa", "monte", "roca",
            "dorado", "amarillo", "rica", "rico");

    // The lower case word to put before a swiped "Julio" when she didn't ask for a capital,
    // or null.
    @Nullable
    private static String getSwipeLowercase(final String word) {
        if (word.isEmpty()) return null;
        final String lower = word.toLowerCase(Locale.ROOT);
        final String capitalized = Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
        return word.equals(capitalized) && SWIPE_LOWERCASE.contains(lower) ? lower : null;
    }

    // The Spanish word to put before a swiped English shortcut target, or null.
    @Nullable
    private static String getSwipeSpanishOriginal(final String word, final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            @Nullable final NgramContext ngramContext) {
        if (!isSpanishSwipe(primary, locales, ngramContext)) return null;
        final String lower = word.toLowerCase(Locale.ROOT);
        for (int i = 0; i < SWIPE_FOREIGN_TARGETS.length; i += 2) {
            if (!SWIPE_FOREIGN_TARGETS[i].equals(lower)) continue;
            final String original = SWIPE_FOREIGN_TARGETS[i + 1];
            if (word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT))) {
                return original.toUpperCase(Locale.ROOT);
            }
            // "I'd" is always capitalized, so it says nothing about the shift key.
            return Character.isUpperCase(word.charAt(0)) && !lower.equals("i'd")
                    ? Character.toUpperCase(original.charAt(0)) + original.substring(1)
                    : original;
        }
        return null;
    }

    // Names, brands and chat words she writes on purpose: never auto-corrected.
    private static final java.util.List<String> KEPT_WORDS = java.util.Arrays.asList(
            "aiden", "seida", "gracie", "olivia", "ok", "wey", "un", "okay", "okis", "mija",
            "amix", "bb", "bro", "sis", "match", "link", "chat", "story", "reels", "tiktok",
            "instagram", "netflix", "spotify", "uber", "discord", "youtube", "google", "iphone",
            "app", "wifi", "meme", "gif", "gym", "outfit", "lol", "omg", "idk", "btw", "xdd",
            "uwu", "depa", "uni", "prepa", "nms", "alv", "jsjs", "mmm", "uy", "eh", "wuey",
            "vato", "andrea", "camila", "isabella", "miami", "mafe", "sofi", "dani");

    // Offered with their capital letters, never forced. Pairs: typed, suggestion.
    private static final String[] CAPITAL_SUGGESTIONS = {
            "aiden", "Aiden", "seida", "Seida", "gracie", "Gracie", "olivia", "Olivia",
            "tiktok", "TikTok", "instagram", "Instagram", "netflix", "Netflix",
            "spotify", "Spotify", "uber", "Uber", "discord", "Discord", "youtube", "YouTube",
            "google", "Google", "iphone", "iPhone", "andrea", "Andrea", "camila", "Camila",
            "isabella", "Isabella", "miami", "Miami", "mafe", "Mafe", "sofi", "Sofi",
            "dani", "Dani"
    };

    private static boolean isSpanishActive(final Locale primary,
            @Nullable final java.util.List<Locale> locales) {
        boolean active = isSpanish(primary);
        if (locales != null) {
            for (final Locale l : locales) active |= isSpanish(l);
        }
        return active;
    }

    private static boolean isKeptWord(final String typed, final Locale primary,
            @Nullable final java.util.List<Locale> locales) {
        return typed != null && isSpanishActive(primary, locales)
                && KEPT_WORDS.contains(typed.toLowerCase(Locale.ROOT));
    }

    private static boolean isFromPersonalDictionary(final SuggestedWordInfo info) {
        return info.mSourceDict != null && Dictionary.TYPE_USER.equals(info.mSourceDict.mDictType);
    }

    // A word she added to her personal dictionary stays as typed.
    private static boolean isPersonalWord(final String typed, final SuggestionResults results) {
        for (final SuggestedWordInfo info : results) {
            if (isFromPersonalDictionary(info) && info.mWord.equalsIgnoreCase(typed)) return true;
        }
        return false;
    }

    // "tiktok" -> "TikTok", only when typed all in lower case.
    @Nullable
    private static String getCapitalSuggestion(final String typed) {
        for (int i = 0; i < CAPITAL_SUGGESTIONS.length; i += 2) {
            if (CAPITAL_SUGGESTIONS[i].equals(typed)) return CAPITAL_SUGGESTIONS[i + 1];
        }
        return null;
    }

    // Normal English words and names whose accented "Spanish" twin is rare ("move" -> "mov\u00e9",
    // "Bruno" -> "Bru\u00f1o"), plus "video"/"record", written either way.
    private static final java.util.List<String> NEVER_ACCENTED = java.util.Arrays.asList(
            "video", "videos", "record", "move", "moves", "force", "separate", "continue",
            "continues", "lies", "pure", "inter", "lease", "console", "rode", "probe", "cane",
            "cole", "terminate", "activate", "verge", "rogue", "mandate", "manifesto",
            "concerto", "recipe", "rail", "boxer", "carter", "poster", "alien", "dean", "robin",
            "robinson", "reid", "carlo", "curtis", "bruno", "dana", "colin", "gallon", "madras",
            "adelaide", "jordan", "clement", "harmonica");

    // "region", "Mexico", "senor": known to the English dictionary but not to the Spanish one,
    // which has them with accent or "\u00f1". Returns the Spanish form, or null.
    @Nullable
    private static String getSpanishFormOfForeignWord(final String typed,
            final SuggestionResults results, final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            @Nullable final NgramContext ngramContext) {
        if (typed == null || typed.length() < 4 || !isSpanishActive(primary, locales)) return null;
        final Boolean sentence = isSpanishSentence(ngramContext);
        // With another keyboard active, the sentence has to be clearly Spanish.
        if (Boolean.FALSE.equals(sentence) || (!isSpanish(primary) && sentence == null)) {
            return null;
        }
        final String lower = typed.toLowerCase(Locale.ROOT);
        // Already has accents, or is on the list of words to leave alone
        if (!lower.equals(withoutMarks(typed)) || NEVER_ACCENTED.contains(lower)) return null;
        boolean foreignWord = false;
        String spanishForm = null;
        for (final SuggestedWordInfo info : results) {
            if (info.mSourceDict == null) continue;
            if (isForeign(info)) {
                foreignWord |= info.mWord.equalsIgnoreCase(typed);
            } else if (isSpanish(info.mSourceDict.mLocale) && !isLearned(info)) {
                // Valid in Spanish as typed: nothing to do
                if (info.mWord.equalsIgnoreCase(typed)) return null;
                if (spanishForm == null && lower.equals(withoutMarks(info.mWord))) {
                    spanishForm = info.mWord;
                }
            }
        }
        if (!foreignWord || spanishForm == null) return null;
        return Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(spanishForm.charAt(0)) + spanishForm.substring(1)
                : spanishForm;
    }

    // Spanish "t\u00fa" commands, accented where the stress falls once a pronoun is added.
    private static final java.util.List<String> COMMAND_VERBS = java.util.Arrays.asList(
            "aseg\u00fara", "qu\u00e9da", "f\u00edja", "av\u00edsa", "cu\u00e9nta",
            "ll\u00e1ma", "esp\u00e9ra", "perd\u00f3na", "d\u00e9ja", "lev\u00e1nta",
            "si\u00e9nta", "tranquil\u00edza", "acu\u00e9rda", "expl\u00edca", "m\u00e1nda",
            "m\u00edra", "esc\u00facha", "p\u00e1sa", "t\u00f3ma", "ll\u00e9va", "b\u00fasca",
            "ay\u00fada", "olv\u00edda", "imag\u00edna", "pr\u00e9sta", "ens\u00e9\u00f1a",
            "c\u00e1lla", "b\u00e1ja", "acu\u00e9sta", "despi\u00e9rta", "cu\u00edda",
            "inv\u00edta", "abr\u00e1za", "b\u00e9sa", "m\u00e1rca", "env\u00eda",
            "gu\u00e1rda", "l\u00e1va", "ap\u00fara", "rel\u00e1ja", "c\u00e1lma", "ap\u00e1ga",
            "acomp\u00e1\u00f1a", "reg\u00e1la", "c\u00f3mpra", "recu\u00e9rda", "mu\u00e9stra",
            "pru\u00e9ba", "qu\u00edta", "s\u00e1ca", "m\u00e9te", "s\u00fabe", "mu\u00e9ve",
            "vu\u00e9lve", "devu\u00e9lve", "enti\u00e9nde", "resp\u00f3nde", "pr\u00e9nde",
            "c\u00f3me", "tr\u00e1e", "l\u00e9e", "cr\u00e9e", "\u00f3ye", "\u00e1bre",
            "escr\u00edbe", "p\u00edde", "s\u00edgue", "s\u00edrve", "rep\u00edte");

    private static final java.util.List<String> PRONOUN_INFINITIVES = java.util.Arrays.asList(
            "dar", "decir", "hacer", "poner", "traer", "contar", "mandar", "enviar", "explicar",
            "dejar", "pasar", "llevar", "comprar", "prestar", "mostrar", "pedir", "regalar",
            "ense\u00f1ar", "repetir", "devolver", "quitar");

    // Real words that keep their spelling even though they look like verb + pronoun.
    private static final java.util.List<String> NOT_VERB_PRONOUN = java.util.Arrays.asList(
            "mandala", "mandalas", "mandate");

    // The dictionary lists these without accent, but with "t\u00fa" they carry one.
    private static final java.util.List<String> ACCENT_EVEN_IF_KNOWN = java.util.Arrays.asList(
            "apurate", "creele", "creeme", "creenos", "creete", "llevale", "llevame",
            "llevanos", "llevate", "muestrame", "pasala", "pasale", "pasales", "pasalo",
            "pasame", "pasanos", "pasate", "prestame", "besamela");

    // "la besamela", "con besamela": the sauce.
    private static final java.util.List<String> BEFORE_SAUCE = java.util.Arrays.asList(
            "la", "salsa", "con");

    // Both spellings are real. After these words it's the fruit or "cometer"; anywhere else
    // the accented command is only offered, never forced.
    private static final java.util.List<String> BEFORE_TOMATE = java.util.Arrays.asList(
            "un", "el", "del", "de", "al", "mi", "tu", "su", "este", "ese", "aquel", "cada",
            "con", "en", "sin", "salsa");

    private static final java.util.List<String> BEFORE_COMETE = java.util.Arrays.asList(
            "\u00e9l", "el", "ella", "usted", "quien", "que", "se", "no", "nadie", "alguien",
            "uno", "tambi\u00e9n", "tambien", "siempre", "nunca", "si", "cuando");

    // "T\u00f3mate" / "C\u00f3mete" to show in the bar, or null.
    @Nullable
    private static String getOfferedVerbForm(final Locale spanishLocale, final String typed,
            @Nullable final NgramContext ngramContext) {
        if (!isSpanish(spanishLocale) || typed == null
                || Boolean.FALSE.equals(isSpanishSentence(ngramContext))) {
            return null;
        }
        final String lower = typed.toLowerCase(Locale.ROOT);
        final String p = prevWord(ngramContext, 1);
        final String offered;
        if (lower.equals("tomate") && !BEFORE_TOMATE.contains(p)) {
            offered = "t\u00f3mate";
        } else if (lower.equals("comete") && !BEFORE_COMETE.contains(p)) {
            offered = "c\u00f3mete";
        } else {
            return null;
        }
        return Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(offered.charAt(0)) + offered.substring(1)
                : offered;
    }

    // One-syllable commands: accent only with two pronouns ("dame", but "d\u00e1melo").
    private static final String[] SHORT_COMMANDS = {
            "da", "d\u00e1", "di", "d\u00ed", "haz", "h\u00e1z", "pon", "p\u00f3n",
            "ten", "t\u00e9n"
    };

    private static final String[] DOUBLE_PRONOUNS = {
            "melo", "mela", "melos", "melas", "telo", "tela", "telos", "telas",
            "selo", "sela", "selos", "selas", "noslo", "nosla", "noslos", "noslas"
    };

    private static final String[] SINGLE_PRONOUNS = {
            "me", "te", "se", "nos", "lo", "la", "los", "las", "le", "les"
    };

    private static String accentLastVowel(final String verb, final int fromEnd) {
        final int i = verb.length() - fromEnd;
        final int v = "aei".indexOf(verb.charAt(i));
        return v < 0 ? verb : verb.substring(0, i) + "\u00e1\u00e9\u00ed".charAt(v)
                + verb.substring(i + 1);
    }

    // "diciendo" -> "dici\u00e9ndo". Needs two letters before the ending ("mandola" stays).
    @Nullable
    private static String accentGerund(final String verb) {
        if (verb.equals("dando") || verb.equals("yendo")) return accentLastVowel(verb, 4);
        for (final String end : new String[] { "ando", "iendo", "yendo" }) {
            if (verb.endsWith(end) && verb.length() >= end.length() + 2) {
                return accentLastVowel(verb, 4);
            }
        }
        return null;
    }

    // "asegurate" -> "aseg\u00farate", "damelo" -> "d\u00e1melo", "haciendolo" ->
    // "haci\u00e9ndolo". Takes a lower case word without accents; null if nothing to do.
    @Nullable
    private static String getVerbPronounAccent(final String lower) {
        if (lower.startsWith("grandote") || !lower.equals(withoutAcutes(lower))) return null;
        if (lower.equals("vamonos")) return "v\u00e1monos";
        for (final String pronouns : DOUBLE_PRONOUNS) {
            if (!lower.endsWith(pronouns)) continue;
            final String verb = lower.substring(0, lower.length() - pronouns.length());
            for (int i = 0; i < SHORT_COMMANDS.length; i += 2) {
                if (SHORT_COMMANDS[i].equals(verb)) return SHORT_COMMANDS[i + 1] + pronouns;
            }
            if (PRONOUN_INFINITIVES.contains(verb)) return accentLastVowel(verb, 2) + pronouns;
        }
        for (final String[] group : new String[][] { DOUBLE_PRONOUNS, SINGLE_PRONOUNS }) {
            for (final String pronouns : group) {
                if (!lower.endsWith(pronouns)) continue;
                final String verb = lower.substring(0, lower.length() - pronouns.length());
                final String gerund = accentGerund(verb);
                if (gerund != null) return gerund + pronouns;
                // "se" alone doesn't go with a "t\u00fa" command
                if (pronouns.equals("se")) continue;
                for (final String command : COMMAND_VERBS) {
                    if (withoutMarks(command).equals(verb)) return command + pronouns;
                }
            }
        }
        return null;
    }

    // Only acute accents: "\u00f1" stays.
    private static String withoutAcutes(final String w) {
        return w.replace('\u00e1', 'a').replace('\u00e9', 'e').replace('\u00ed', 'i')
                .replace('\u00f3', 'o').replace('\u00fa', 'u');
    }

    // The same, as typed by her: not for English sentences or words that exist in Spanish
    // without the accent ("tomate", "comete").
    @Nullable
    private static String getTypedVerbFix(final Locale spanishLocale, final String typed,
            @Nullable final NgramContext ngramContext, final SuggestionResults results) {
        if (!isSpanish(spanishLocale) || typed == null || typed.length() < 4
                || Boolean.FALSE.equals(isSpanishSentence(ngramContext))) {
            return null;
        }
        final String lower = typed.toLowerCase(Locale.ROOT);
        final String fixed = getVerbPronounAccent(lower);
        if (fixed == null || NOT_VERB_PRONOUN.contains(lower)) return null;
        if (lower.equals("besamela") && BEFORE_SAUCE.contains(prevWord(ngramContext, 1))) {
            return null;
        }
        for (final SuggestedWordInfo info : results) {
            if (ACCENT_EVEN_IF_KNOWN.contains(lower)) break;
            if (info.mSourceDict != null && isSpanish(info.mSourceDict.mLocale)
                    && !isLearned(info) && info.mWord.equalsIgnoreCase(typed)) {
                return null;
            }
        }
        return Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1)
                : fixed;
    }

    @Nullable
    private static String getListedAccentFix(final String lower,
            @Nullable final NgramContext ngramContext) {
        for (int i = 0; i < ACCENT_ALWAYS.length; i += 2) {
            if (ACCENT_ALWAYS[i].equals(lower)) return ACCENT_ALWAYS[i + 1];
        }
        for (int i = 0; i < PROPER_NAMES.length; i += 2) {
            if (PROPER_NAMES[i].equals(lower)) return PROPER_NAMES[i + 1];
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

    // First word of a sentence that is usually a question: typed/accented pairs.
    private static final String[] QUESTION_WORDS = {
            "que", "qu\u00e9", "como", "c\u00f3mo", "cual", "cu\u00e1l", "cuales", "cu\u00e1les",
            "donde", "d\u00f3nde", "adonde", "ad\u00f3nde", "quien", "qui\u00e9n",
            "quienes", "qui\u00e9nes", "cuanto", "cu\u00e1nto", "cuanta", "cu\u00e1nta",
            "cuantos", "cu\u00e1ntos", "cuantas", "cu\u00e1ntas", "cuando", "cu\u00e1ndo"
    };

    private static final java.util.List<String> AFTER_PREPOSITION = java.util.Arrays.asList(
            "que", "quien", "quienes", "cual", "cuales", "donde");

    // The text before the word, without the spaces. Null if it can't be told apart.
    @Nullable
    private static String textBeforeWord(@Nullable final NgramContext ngramContext,
            @Nullable final String typed) {
        if (ngramContext == null || ngramContext.fullContext == null
                || ngramContext.fullContext.isEmpty()) return null;
        String before = ngramContext.fullContext;
        if (typed != null) {
            if (!before.endsWith(typed)) return null;
            before = before.substring(0, before.length() - typed.length());
        }
        int end = before.length();
        while (end > 0 && " \t\"(\u201c\u00ab".indexOf(before.charAt(end - 1)) >= 0) end--;
        return before.substring(0, end);
    }

    // The accented form when the word opens a sentence. "cuando" starts statements very often
    // ("Cuando llegues..."), so it is only forced after an opening sign; otherwise offered.
    @Nullable
    private static String getQuestionAccent(@Nullable final Locale locale,
            @Nullable final String typed, @Nullable final NgramContext ngramContext,
            final boolean swiped, final boolean offerOnly) {
        if (locale == null || !"es".equals(locale.getLanguage()) || typed == null) return null;
        final String lower = typed.toLowerCase(Locale.ROOT);
        String fixed = null;
        for (int i = 0; i < QUESTION_WORDS.length; i += 2) {
            if (QUESTION_WORDS[i].equals(lower)) fixed = QUESTION_WORDS[i + 1];
        }
        if (fixed == null) return null;
        final String before = textBeforeWord(ngramContext, swiped ? null : typed);
        final char last = before == null || before.isEmpty() ? 0
                : before.charAt(before.length() - 1);
        final boolean afterSign = last == '\u00bf' || last == '\u00a1';
        final boolean starts = before == null
                ? ngramContext != null && ngramContext.isBeginningOfSentenceContext()
                : before.isEmpty() || afterSign || ".?!\n\u2026".indexOf(last) >= 0;
        boolean soft = lower.equals("cuando") && !afterSign;
        if (!starts) {
            // "por que", "a que hora": the question word comes second.
            if (before == null || !AFTER_PREPOSITION.contains(lower)) return null;
            int cut = before.length();
            while (cut > 0 && Character.isLetter(before.charAt(cut - 1))) cut--;
            final String preposition = before.substring(cut).toLowerCase(Locale.ROOT);
            if (!java.util.Arrays.asList("por", "a", "de", "en", "con", "para")
                    .contains(preposition)) return null;
            while (cut > 0 && " \t\"(\u201c\u00ab".indexOf(before.charAt(cut - 1)) >= 0) cut--;
            final char mark = cut == 0 ? 0 : before.charAt(cut - 1);
            final boolean opens = cut == 0 || ".?!\n\u2026\u00bf\u00a1".indexOf(mark) >= 0;
            // In mid sentence only "por que" and "a que" are worth offering.
            if (!opens && !preposition.equals("por") && !preposition.equals("a")) return null;
            // "Para que sepas..." is usually not a question.
            soft = !opens || preposition.equals("para");
        }
        return soft == offerOnly ? fixed : null;
    }

    // Pairs where both forms are common after that word: only offered in the bar.
    private static final String[][] OFFER_AFTER = {
            // previous words, typed, offered
            {"no yo ni", "se", "s\u00e9"},
            // "el iva" can also be "\u00e9l iba" typed fast: offered, never forced
            {"el", "iva", "IVA"},
            {"para a de sin por", "mi", "m\u00ed"},
            {"y eres", "tu", "t\u00fa"},
            {"que claro", "si", "s\u00ed"},
            {"con para", "el", "\u00e9l"},
            {"que", "halla", "haya"},
            {"que", "valla", "vaya"},
            {"que si", "ay", "hay"},
            {"est\u00e1 hasta", "hay", "ah\u00ed"},
            {"yo que", "tubo", "tuvo"},
            {"yo ya no te", "llamare", "llamar\u00e9"},
            {"yo ya no", "podre", "podr\u00e9"},
            {"yo \u00e9l ella no que", "seria", "ser\u00eda"},
    };

    @Nullable
    private static String getOfferedPair(@Nullable final Locale locale,
            @Nullable final String typed, @Nullable final NgramContext ngramContext) {
        if (locale == null || !"es".equals(locale.getLanguage()) || typed == null) return null;
        if (Boolean.FALSE.equals(isSpanishSentence(ngramContext))) return null;
        final String lower = typed.toLowerCase(Locale.ROOT);
        if (lower.equals("dijistes")) return "dijiste";
        if (lower.equals("hicistes")) return "hiciste";
        if (lower.equals("fuistes")) return "fuiste";
        // Opening a sentence: "porque" may be a question, "haber" may be "a ver".
        final String before = textBeforeWord(ngramContext, typed);
        final boolean opens = before == null
                ? ngramContext != null && ngramContext.isBeginningOfSentenceContext()
                : before.isEmpty()
                        || ".?!\n\u2026\u00bf\u00a1".indexOf(before.charAt(before.length() - 1)) >= 0;
        if (opens && lower.equals("porque")) return "por qu\u00e9";
        if (opens && lower.equals("haber")) return "a ver";
        final String p = prevWord(ngramContext, 1);
        if (p == null) return null;
        for (final String[] rule : OFFER_AFTER) {
            if (rule[1].equals(lower)
                    && java.util.Arrays.asList(rule[0].split(" ")).contains(p)) return rule[2];
        }
        return null;
    }

    // "unos carro" -> "carros", "las ni\u00f1o" -> "ni\u00f1as": only offered in the bar.
    private static final java.util.List<String> PLURAL_BEFORE = java.util.Arrays.asList(
            "unos", "unas", "estos", "esos", "esas", "mis", "tus", "sus",
            "muchos", "muchas", "varios", "varias");
    // "los"/"las" may be pronouns ("los llamo"), so they need one of these before them.
    private static final java.util.List<String> BEFORE_LOS = java.util.Arrays.asList(
            "a", "con", "de", "en", "para", "por");
    private static final java.util.List<String> FEMININE_PLURAL = java.util.Arrays.asList(
            "unas", "esas", "muchas", "varias", "las");
    // Words for people and pets that change with the gender, without the final vowel.
    private static final java.util.List<String> GENDERED_STEMS = java.util.Arrays.asList(
            "ni\u00f1", "hij", "herman", "amig", "gat", "perr", "t\u00ed", "abuel", "prim",
            "novi", "chic", "muchach");
    private static final java.util.List<String> NEVER_PLURAL = java.util.Arrays.asList(
            "cada", "como", "contra", "cuando", "desde", "donde", "entre", "hasta", "nada",
            "para", "pero", "sobre", "media", "siete", "nueve", "once", "doce");

    @Nullable
    private static String getOfferedPlural(@Nullable final Locale locale,
            @Nullable final String typed, @Nullable final NgramContext ngramContext,
            @Nullable final SuggestionResults suggestionResults) {
        if (!isSpanish(locale) || typed == null || typed.length() < 4
                || suggestionResults == null
                || Boolean.FALSE.equals(isSpanishSentence(ngramContext))) {
            return null;
        }
        final String determiner = prevWord(ngramContext, 1);
        if (determiner == null) return null;
        if (!PLURAL_BEFORE.contains(determiner)) {
            if (!determiner.equals("los") && !determiner.equals("las")) return null;
            final String before = prevWord(ngramContext, 2);
            if (before == null || !BEFORE_LOS.contains(before)) return null;
        }
        final String lower = typed.toLowerCase(Locale.ROOT);
        final char last = lower.charAt(lower.length() - 1);
        if ("aeo".indexOf(last) < 0 || NEVER_PLURAL.contains(lower)) return null;
        String plural = lower + "s";
        boolean gendered = false;
        if (last != 'e' && GENDERED_STEMS.contains(lower.substring(0, lower.length() - 1))) {
            gendered = true;
            plural = lower.substring(0, lower.length() - 1)
                    + (FEMININE_PLURAL.contains(determiner) ? "as" : "os");
        }
        // Only when the dictionary knows it; the gendered words are known to exist.
        boolean known = gendered;
        for (final SuggestedWordInfo info : suggestionResults) {
            known |= plural.equalsIgnoreCase(info.mWord);
        }
        if (!known) return null;
        return Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(plural.charAt(0)) + plural.substring(1) : plural;
    }

    private static String getSpanishAccentFix(final Locale locale, final String typed,
            @Nullable final NgramContext ngramContext,
            @Nullable final SuggestionResults suggestionResults) {
        if (locale == null || !"es".equals(locale.getLanguage()) || typed == null) return null;
        // "my nose", "the cafe": don't add Spanish fixes inside an English sentence.
        if (Boolean.FALSE.equals(isSpanishSentence(ngramContext))) return null;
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
            @Nullable final NgramContext ngramContext,
            @Nullable final java.util.List<Locale> locales
    ) {
        final String typedWordString = wordComposer.getTypedWord();
        final Locale spanishLocale = spanishRuleLocale(locale, locales, ngramContext);
        final boolean keptSpanishWord = wordComposer.isComposingWord()
                && dropForeignForcedCorrections(typedWordString, suggestionResults, locale,
                        locales, ngramContext);
        final boolean keepAsTyped = wordComposer.isComposingWord()
                && (isKeptWord(typedWordString, locale, locales)
                        || isPersonalWord(typedWordString, suggestionResults));
        final String capitalized = keepAsTyped ? getCapitalSuggestion(typedWordString) : null;
        if (capitalized != null) {
            suggestionResults.add(new SuggestedWordInfo(capitalized, "" /* prevWordsContext */,
                    SuggestedWordInfo.MAX_SCORE - 2, SuggestedWordInfo.KIND_CORRECTION,
                    Dictionary.DICTIONARY_USER_TYPED,
                    SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                    SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
        }
        boolean hasOwnFix = false;
        if (wordComposer.isComposingWord() && !keepAsTyped) {
            String accentFix = getRepeatedYesFix(spanishLocale, typedWordString, ngramContext);
            if (accentFix == null) {
                accentFix = getQuestionAccent(spanishLocale, typedWordString, ngramContext,
                        false /* swiped */, false /* offerOnly */);
            }
            if (accentFix == null) {
                accentFix = getSpanishAccentFix(spanishLocale, typedWordString, ngramContext,
                        suggestionResults);
            }
            if (accentFix == null) {
                accentFix = getTypedVerbFix(spanishLocale, typedWordString, ngramContext,
                        suggestionResults);
            }
            if (accentFix == null) {
                accentFix = getSpanishFormOfForeignWord(typedWordString, suggestionResults,
                        locale, locales, ngramContext);
            }
            hasOwnFix = accentFix != null;
            if (accentFix != null) {
                suggestionResults.add(new SuggestedWordInfo(accentFix, "" /* prevWordsContext */,
                        SuggestedWordInfo.MAX_SCORE - 1, SuggestedWordInfo.KIND_WHITELIST,
                        Dictionary.DICTIONARY_USER_TYPED,
                        SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                        SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
            }
        }
        String offeredVerb = wordComposer.isComposingWord() && !keepAsTyped
                ? getOfferedVerbForm(spanishLocale, typedWordString, ngramContext) : null;
        if (offeredVerb == null && wordComposer.isComposingWord() && !keepAsTyped) {
            offeredVerb = getQuestionAccent(spanishLocale, typedWordString, ngramContext,
                    false /* swiped */, true /* offerOnly */);
        }
        if (offeredVerb == null && wordComposer.isComposingWord() && !keepAsTyped) {
            offeredVerb = getOfferedPair(spanishLocale, typedWordString, ngramContext);
        }
        // A word with its own fix (missing accent, typo) goes first; the plural can wait.
        if (offeredVerb == null && wordComposer.isComposingWord() && !keepAsTyped
                && !hasOwnFix) {
            offeredVerb = getOfferedPlural(spanishLocale, typedWordString, ngramContext,
                    suggestionResults);
        }
        if (offeredVerb != null) {
            suggestionResults.add(new SuggestedWordInfo(offeredVerb, "" /* prevWordsContext */,
                    SuggestedWordInfo.MAX_SCORE - 2, SuggestedWordInfo.KIND_CORRECTION,
                    Dictionary.DICTIONARY_USER_TYPED,
                    SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                    SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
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
                || isInformalSpanishChange(spanishLocale, typedWordString, suggestionResults.first().mWord)
                || isRejectedCorrection(typedWordString)
                || keepAsTyped
                || offeredVerb != null
                // Spanish word without its accent: don't turn it into an English one
                || (keptSpanishWord && isForeign(suggestionResults.first()))
                || isDeliberateSpelling(spanishLocale, typedWordString)
                // Unknown word with a capital typed by hand: probably a name
                || (sourceDictionaryOfRemovedWord == null && isNameChange(spanishLocale,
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
                    keyboard.mId.mNumberRow, ngramContext, mDictionaryFacilitator.getLocales())
        );
    }

    // Spanish: swiping also gives forms like "musica" or "enserio", because they are in the
    // dictionary. Puts the fixed word first and keeps the swiped one right after it.
    // The typing rules, applied to the swiped word. The fix goes first in the bar; a doubtful
    // pair is only offered, right after the swiped word.
    private static void addSwipeAccentFix(final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            final ArrayList<SuggestedWordInfo> suggestions,
            @Nullable final NgramContext ngramContext, @Nullable final String rejected,
            @Nullable final SuggestionResults results) {
        if (suggestions.isEmpty()) return;
        final SuggestedWordInfo top = suggestions.get(0);
        final String word = top.mWord;
        if (word.isEmpty() || isRejectedCorrection(word) || isFromPersonalDictionary(top)) return;
        final Locale locale = spanishRuleLocale(primary, locales, ngramContext);
        final boolean spanish = isSpanish(locale)
                && !Boolean.FALSE.equals(isSpanishSentence(ngramContext));
        String fixed = null;
        if (spanish) {
            fixed = getQuestionAccent(locale, word, ngramContext,
                    true /* swiped */, false /* offerOnly */);
            if (fixed == null) {
                fixed = getSpanishAccentFix(locale, word, ngramContext, results);
            }
        }
        if (!isKeptWord(word, primary, locales)) {
            if (fixed == null) fixed = getTypedVerbFix(locale, word, ngramContext, results);
            if (fixed == null) {
                fixed = getSpanishFormOfForeignWord(word, results, primary, locales,
                        ngramContext);
            }
        }
        int position = 0;
        if (fixed == null && spanish) {
            position = 1;
            fixed = getOfferedVerbForm(locale, word, ngramContext);
            if (fixed == null) {
                fixed = getQuestionAccent(locale, word, ngramContext,
                        true /* swiped */, true /* offerOnly */);
            }
            if (fixed == null) fixed = getOfferedPair(locale, word, ngramContext);
        }
        // Two words ("en serio") are left to typing: a swipe is one word.
        if (fixed == null || fixed.indexOf(' ') >= 0) return;
        if (word.length() > 1 && word.equals(word.toUpperCase(primary))) {
            fixed = fixed.toUpperCase(primary);
        } else if (Character.isUpperCase(word.charAt(0))) {
            fixed = Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1);
        }
        if (fixed.equals(rejected)) return;
        suggestions.add(position, new SuggestedWordInfo(fixed, "" /* prevWordsContext */,
                top.mScore, SuggestedWordInfo.KIND_CORRECTION, top.mSourceDict,
                SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
    }

    private static void addSwipeSpanishOriginal(final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            final ArrayList<SuggestedWordInfo> suggestions,
            @Nullable final NgramContext ngramContext, @Nullable final String rejected) {
        if (suggestions.isEmpty()) return;
        final SuggestedWordInfo top = suggestions.get(0);
        if (top.mWord.isEmpty() || isRejectedCorrection(top.mWord)
                || isFromPersonalDictionary(top)) return;
        final String original =
                getSwipeSpanishOriginal(top.mWord, primary, locales, ngramContext);
        if (original == null || original.equals(rejected)) return;
        suggestions.add(0, new SuggestedWordInfo(original, "" /* prevWordsContext */, top.mScore,
                SuggestedWordInfo.KIND_CORRECTION, top.mSourceDict,
                SuggestedWordInfo.NOT_AN_INDEX /* indexOfTouchPointOfSecondWord */,
                SuggestedWordInfo.NOT_A_CONFIDENCE /* autoCommitFirstWordConfidence */));
    }

    // Puts the lower case word first and keeps the capitalized one right after it.
    private static void addSwipeLowercase(final Locale primary,
            @Nullable final java.util.List<Locale> locales,
            final ArrayList<SuggestedWordInfo> suggestions,
            @Nullable final NgramContext ngramContext, @Nullable final String rejected) {
        if (suggestions.isEmpty() || !isSpanishSwipe(primary, locales, ngramContext)) return;
        final SuggestedWordInfo top = suggestions.get(0);
        if (isRejectedCorrection(top.mWord) || isFromPersonalDictionary(top)) return;
        final String lower = getSwipeLowercase(top.mWord);
        if (lower == null || lower.equals(rejected)) return;
        suggestions.add(0, new SuggestedWordInfo(lower, "" /* prevWordsContext */, top.mScore,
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
            Log.i(TAG, "Swipe: Swapping top candidate as it was previously rejected by user");
            suggestionsContainer.add(1, rejected);
        }
        addSwipeSpanishOriginal(locale, mDictionaryFacilitator.getLocales(),
                suggestionsContainer, ngramContext, wordComposer.getRejectedBatchModeSuggestion());
        // With shift (also the automatic one at the start) the capital is wanted
        if (!isFirstCharCapitalized && !isAllUpperCase) {
            addSwipeLowercase(locale, mDictionaryFacilitator.getLocales(), suggestionsContainer,
                    ngramContext, wordComposer.getRejectedBatchModeSuggestion());
        }
        addSwipeAccentFix(locale, mDictionaryFacilitator.getLocales(), suggestionsContainer,
                ngramContext, wordComposer.getRejectedBatchModeSuggestion(), suggestionResults);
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
            "tb", "xfa", "xk", "qsy", "grax", "tkm");

    // "sisisi" -> "s\u00eds\u00eds\u00ed": three or more, as "Sisi" is a name.
    @Nullable
    private static String getRepeatedYesFix(@Nullable final Locale locale,
            @Nullable final String typed, @Nullable final NgramContext ngramContext) {
        if (!isSpanish(locale) || typed == null
                || Boolean.FALSE.equals(isSpanishSentence(ngramContext))
                || !typed.toLowerCase(Locale.ROOT).matches("(si){3,}")) {
            return null;
        }
        return typed.replace('i', '\u00ed').replace('I', '\u00cd');
    }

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
                // "nononono", "yayaya": a syllable repeated on purpose
                || t.matches("(no){3,}|(ya){3,}|(va){3,}|(ay){3,}|(ok){3,}")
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

    // Learned from her typing, typos included: it doesn't prove that a word is well written.
    private static boolean isLearned(final SuggestedWordInfo info) {
        return info.mSourceDict != null
                && Dictionary.TYPE_USER_HISTORY.equals(info.mSourceDict.mDictType);
    }

    /** True for forms that are only a missing accent or a known slip: not worth learning. */
    public static boolean isSpanishSlip(final String word) {
        final String lower = word.toLowerCase(Locale.ROOT);
        if (lower.matches("(si){3,}")) return true;
        for (final String[] list : new String[][] {ACCENT_ALWAYS, TYPO_ALWAYS, PROPER_NAMES}) {
            for (int i = 0; i < list.length; i += 2) {
                if (list[i].equals(lower)) return true;
            }
        }
        return getVerbPronounAccent(lower) != null && !NOT_VERB_PRONOUN.contains(lower);
    }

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
