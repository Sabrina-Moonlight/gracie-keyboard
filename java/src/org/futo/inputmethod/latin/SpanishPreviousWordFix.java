package org.futo.inputmethod.latin;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fixes a Spanish word that can only be judged once the next one has been typed. */
public final class SpanishPreviousWordFix {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String END = "(?=[ .,;:?!]+$)";

    // "a hecho" -> "ha hecho"
    private static final Pattern HA = Pattern.compile(
            // Only at the start or after a subject/pronoun: "voy a Estado..." stays.
            "(?:(?:^|[.,?!\u00bf\u00a1\n])[ ]*|(?<![\\p{L}\\p{N}])"
            + "(?:\u00e9l|ella|usted|no|me|te|se|le|lo|la|nos|ya|qui\u00e9n|quien) +)"
            + "(a)(?= +"
            + "(hecho|ido|sido|estado|visto|dicho|llegado|venido|podido|salido)" + END + ")", FLAGS);

    // "no se" -> "no s\u00e9", only where it cannot be "no se puede" or "no se ve": before a
    // punctuation mark or a word that never follows the pronoun. "lo se" is always "lo s\u00e9".
    private static final Pattern NO_SE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])no +(se)(?=[.,;:?!]+ *$|(?: +(?:si|qu[e\u00e9]|c[o\u00f3]mo"
            + "|d[o\u00f3]nde|ad[o\u00f3]nde|cu[a\u00e1]ndo|cu[a\u00e1]nt[oa]s?|cu[a\u00e1]l(?:es)?"
            + "|qui[e\u00e9]n(?:es)?|por +qu[e\u00e9]|nada|bien|ni|mucho|yo))" + END + ")", FLAGS);
    private static final Pattern LO_SE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])lo +(se)" + END, FLAGS);

    // "haber si" at the start of a sentence or after a comma -> "a ver si"
    private static final Pattern A_VER = Pattern.compile(
            "(?:^|[.,?!\u00bf\u00a1\n])[ ]*(haber)(?= +si" + END + ")", FLAGS);

    // "alo mejor" -> "a lo mejor"
    private static final Pattern A_LO = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(alo)(?= +mejor" + END + ")", FLAGS);

    // "sino quieres" opening a sentence -> "si no quieres"
    private static final Pattern SI_NO = Pattern.compile(
            "(?:^|[.?!\\u00bf\\u00a1\\n])[ ]*(sino)(?= +(?:puedes|puedo|quieres|quiero|vienes|vienen"
            + "|vas|llegas|tienes|sabes|hay)[ .,;:?!]+$)", FLAGS);

    // "de de" -> "de". Only words that are never doubled on purpose ("no no", "la la" stay).
    private static final Pattern REPEATED = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(de|en|con|del|el|los|las|por)( +\\1)" + END, FLAGS);

    // Wrong article before a noun with one clear gender: "un casa" -> "una casa". Nouns that
    // take "un" anyway ("un agua") or work with both ("el papa", "el cura") are not listed, and
    // "la"/"el" skip words that may be verbs ("yo la trabajo", "\u00e9l pregunta").
    private static final String FEMININE = "cosa|vez|persona|pel\u00edcula|hora|semana|noche|mesa"
            + "|cama|foto|puerta|ventana|calle|ciudad|canci\u00f3n|raz\u00f3n|idea|respuesta"
            + "|vida|escuela|fiesta|playa|comida|bebida|llamada";
    private static final String MASCULINE =
            "d\u00eda|mapa|problema|sistema|idioma|celular|tel\u00e9fono|perro";
    private static final Pattern UN = article("un", FEMININE + "|casa|pregunta|carta|tienda");
    private static final Pattern EL = article("el", FEMININE);
    private static final Pattern UNA = article("una", MASCULINE + "|libro|carro|mensaje|trabajo");
    private static final Pattern LA = article("la", MASCULINE);

    // The noun is matched in lower case only: "el Playa del Carmen" is a name.
    private static Pattern article(final String article, final String nouns) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(" + article + ")(?= +(?-i:" + nouns + ")"
                + "[ .,;:?!]+$)", FLAGS);
    }

    private SpanishPreviousWordFix() {}

    /**
     * @param before the text before the cursor, ending with a space or a punctuation mark
     * @return the same text with the earlier word fixed, or null if there is nothing to fix
     */
    public static String fix(final String before) {
        String result = replace(HA, before, "ha");
        if (result == null) result = replace(NO_SE, before, "s\u00e9");
        if (result == null) result = replace(LO_SE, before, "s\u00e9");
        if (result == null) result = replace(A_VER, before, "a ver");
        if (result == null) result = replace(A_LO, before, "a lo");
        if (result == null) result = replace(SI_NO, before, "si no");
        if (result == null) result = replace(UN, before, "una");
        if (result == null) result = replace(EL, before, "la");
        if (result == null) result = replace(UNA, before, "un");
        if (result == null) result = replace(LA, before, "el");
        if (result == null) result = removeRepeated(before);
        return result;
    }

    private static String removeRepeated(final String text) {
        final Matcher m = REPEATED.matcher(text);
        if (!m.find()) return null;
        return text.substring(0, m.end(1)) + text.substring(m.end(2));
    }

    private static String replace(final Pattern pattern, final String text, final String fixed) {
        final Matcher m = pattern.matcher(text);
        if (!m.find()) return null;
        final String typed = m.group(1);
        final String word = typed.length() > 1 && typed.equals(typed.toUpperCase())
                ? fixed.toUpperCase() : Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + word + text.substring(m.end(1));
    }
}
