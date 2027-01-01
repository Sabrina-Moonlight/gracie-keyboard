package org.futo.inputmethod.latin;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Finds where the opening mark goes when "?", "!" or a closing bracket or angle quote is typed in Spanish. */
public final class SpanishOpeningSign {
    private static final int MAX_SENTENCE = 150;

    // A sentence ends at a new line, or at a mark followed by a space.
    private static final Pattern SENTENCE_END = Pattern.compile("\n|[.?!\u2026]+\\s");

    // The marked part can also start after a colon or a semicolon ("3:30" has no space).
    private static final Pattern CLAUSE_END = Pattern.compile("[:;]\\s+");

    // "Hola, \u00bfc\u00f3mo est\u00e1s?": the question starts after the comma.
    private static final Pattern QUESTION_AFTER_COMMA = Pattern.compile(
            ",\\s+((y |pero )?(qu\u00e9|c\u00f3mo|cu\u00e1l(es)?|cu\u00e1ndo|d\u00f3nde|"
                    + "ad\u00f3nde|qui\u00e9n(es)?|cu\u00e1nt[oa]s?|por qu\u00e9)(?!\\p{L}))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final List<String> ENGLISH = Arrays.asList(
            "the", "you", "your", "is", "are", "was", "what", "how", "why", "who", "where",
            "when", "do", "does", "did", "can", "will", "my", "it", "this", "that", "and",
            "of", "to", "i", "i'm", "sure", "right", "yes");

    private SpanishOpeningSign() {}

    /** The mark that pairs with the typed one, or 0 if the typed one has none. */
    public static char openingFor(final char close) {
        switch (close) {
            case '?': return '\u00bf';
            case '!': return '\u00a1';
            case ')': return '(';
            case '>': return '<';
            case ']': return '[';
            case '}': return '{';
            case '\u00bb': return '\u00ab';
            default: return 0;
        }
    }

    /**
     * @param before the text before the cursor, ending with the closing mark (and maybe spaces)
     * @param close one of the marks known to {@link #openingFor}
     * @return the index where the opening mark goes, or -1 if none should be added
     */
    public static int indexFor(final String before, final char close) {
        final char open = openingFor(close);
        int end = before.length();
        while (end > 0 && before.charAt(end - 1) == ' ') end--;
        // At least one letter or digit has to come right before the closing mark.
        // This also leaves ":)" and "->" alone.
        if (open == 0 || end < 2 || before.charAt(end - 1) != close
                || !Character.isLetterOrDigit(before.charAt(end - 2))) return -1;
        final String body = before.substring(0, end - 1);
        final boolean bracket = close != '?' && close != '!';
        int start = 0;
        final java.util.regex.Matcher ends = SENTENCE_END.matcher(body);
        while (ends.find()) start = ends.end();
        // Already opened by hand: nothing to add. Brackets may span several sentences of a line.
        final String opened = body.substring(bracket ? body.lastIndexOf('\n') + 1 : start);
        if (count(opened, open) > count(opened, close)) return -1;
        final java.util.regex.Matcher clause = CLAUSE_END.matcher(body);
        while (clause.find()) start = Math.max(start, clause.end());
        if (bracket) start = Math.max(start, body.lastIndexOf(", ") + 1);
        while (start < body.length() && Character.isWhitespace(body.charAt(start))) start++;
        String sentence = body.substring(start);
        if (bracket) {
            // "1)" and "a)" are list markers.
            return sentence.length() > MAX_SENTENCE || sentence.contains("://")
                    || sentence.contains("@") || sentence.contains("=")
                    || sentence.matches("\\p{N}+|\\p{L}") ? -1 : start;
        }
        final java.util.regex.Matcher comma = QUESTION_AFTER_COMMA.matcher(sentence);
        int afterComma = -1;
        while (comma.find()) afterComma = comma.start(1);
        if (afterComma >= 0) {
            start += afterComma;
            sentence = sentence.substring(afterComma);
        }
        // Long texts, links and addresses are left alone.
        if (sentence.length() > MAX_SENTENCE || sentence.contains("://")
                || sentence.contains("@") || sentence.contains("=")
                || sentence.matches("(?s).*\\p{L}\\.\\p{L}.*")) return -1;
        for (final String word : sentence.toLowerCase(Locale.ROOT).split("[^\\p{L}']+")) {
            if (ENGLISH.contains(word)) return -1;
        }
        return start;
    }

    private static int count(final String text, final char mark) {
        int total = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == mark) total++;
        }
        return total;
    }
}
