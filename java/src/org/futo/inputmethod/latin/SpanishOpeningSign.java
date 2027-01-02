package org.futo.inputmethod.latin;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Spanish and bracket pairing: when a closing mark is typed, find where the opening goes;
 * when an opening mark is typed, optionally insert the matching close after the cursor.
 */
public final class SpanishOpeningSign {
    private static final int MAX_SENTENCE = 150;

    // A sentence ends at a new line, or at a mark followed by a space.
    private static final Pattern SENTENCE_END = Pattern.compile("\n|[.?!\u2026]+\\s");

    // The marked part can also start after a colon or a semicolon ("3:30" has no space).
    private static final Pattern CLAUSE_END = Pattern.compile("[:;]\\s+");

    // "Hola, \u00bfc\u00f3mo est\u00e1s?": the question starts after the comma.
    private static final Pattern QUESTION_AFTER_COMMA = Pattern.compile(
            ",\\s+(" + questionStart() + ")",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "Ma\u00f1ana, puedo hacer eso?": a yes/no question that starts with a verb after the comma.
    // "o" is not a lead word: "Vienes hoy, o vas el lunes?" is a single question.
    private static final Pattern VERB_QUESTION_AFTER_COMMA = Pattern.compile(
            ",\\s*(?=((y|pero|entonces) )?((de verdad|en serio) )?((ya|no|t\u00fa|yo) )?((me|te|nos|se|le|lo|la) )?"
                    + "(puedo|puedes|puede|podemos|pueden|podr[i\u00ed]as?|podr[i\u00ed]amos"
                    + "|quieres|quiere|quieren|queremos|tienes|tiene|tienen|tenemos"
                    + "|sabes|sabe|vienes|viene|vienen|vas|va|vamos|van|est\u00e1s?|est\u00e1n"
                    + "|estamos|estas (bien|libre|ah[i\u00ed]|seguro|segura)|es|son|eres|hay"
                    + "|qu\\u00e9|nos vemos|(me|nos) \\p{L}+[ae]s|ya \\p{L}+[ai]ste|crees|debo|debemos|deber[i\u00ed]as?|has|ayudas|parece|gustar[i\u00ed]a)"
                    + "(?!\\p{L}))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "... de verdad no puedes ver el error?": a second question may start here, with no comma
    // to show where. Then no sign is better than a sign in the wrong place.
    private static final Pattern UNMARKED_QUESTION = Pattern.compile(
            "(?<!\\p{L})((no|ya|me|te|nos) ){0,2}(puedo|puedes|podemos|podr[i\\u00ed]as|quieres"
                    + "|tienes|sabes|vienes|vas|crees|ayudas)(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Openings where the whole sentence is the question, however long the lead is.
    private static final Pattern WHOLE_QUESTION = Pattern.compile(
            "^(si|cuando|" + questionStart() + ")(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "Oye, compraste pan?": a call or greeting with its comma is never part of the question.
    private static final Pattern CALL_WITH_COMMA = Pattern.compile(
            "^((hola+|hey|oye|oiga|perd[o\u00f3]n|disculpa|amor|bueno|gracias),\\s*)+",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Informal typing without commas: these calls are still left outside the question.
    private static final Pattern CALL_WITHOUT_COMMA = Pattern.compile(
            "^((hola+|holi+|hey|ey+|oye|oiga|ja(ja)+|j(aja)+)\\s+)+(?=\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "ya llegu\u00e9 d\u00f3nde est\u00e1s?": an unmistakable question after a statement, no comma.
    // Not after words that tie it to what comes before ("no s\u00e9 d\u00f3nde est\u00e1s").
    private static final Pattern MIDDLE_QUESTION = Pattern.compile(
            "(?<=\\s)(?<!(?<!\\p{L})(que|si|cuando|porque|s\u00e9|se|saber|sabes|dime|decir|ver"
                    + "|t\u00fa|tu|yo|a|de|como|donde|y|pero|me|te|nos|no) )"
                    + "((y|pero) )?("
                    + "((de verdad|en serio) )?(no )?((me|nos) )?(puedes|ayudas)"
                    + "|(a )?d[o\u00f3]nde (est[a\u00e1]s|vas|andas)"
                    + "|(qu[e\u00e9]) (haces|tal|onda|pas[o\u00f3])"
                    + "|c[o\u00f3]mo (est[a\u00e1]s|te fue|vas)"
                    + "|a qu[e\u00e9] hora|cu[a\u00e1]ndo (vienes|vas|llegas)"
                    + "|por qu[e\u00e9] no"
                    + "|(en serio|de verdad)$"
                    + ")(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // With no split point found, \u00bf is added only if the text clearly opens a question.
    private static final Pattern CLEAR_OPENING = Pattern.compile(
            "^((y|pero|o|entonces|ma\u00f1ana|hoy|ahora|luego) )?((no|ya|t\u00fa|me|te|nos|se|le|lo|la"
                    + "|de verdad|en serio) )*("
                    + "(" + questionStart() + ")"
                    + "|(si|cuando|puedo|puedes|puede|podemos|pueden|podr[i\u00ed]as?|quiero|quieres"
                    + "|quiere|quieren|queremos|tienes|tiene|tienen|tenemos|sabes|sabe|vienes|viene"
                    + "|vienen|voy|vas|va|vamos|van|est\u00e1s?|est\u00e1n|estamos|es|son|eres|hay|has|crees"
                    + "|debo|debemos|deber[i\u00ed]as?|ayudas|parece|gusta|gust\u00f3|acuerdas|dime"
                    + "|en serio|de verdad|verdad|a las?)(?!\\p{L})"
                    + "|(?<=(me|nos) )\\p{L}+[ae]s(?!\\p{L})"
                    + "|(?!triste|chiste)\\p{L}+[ai]ste(?!\\p{L})"
                    + ")",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "Vienes, no?": only the tag is the question.
    private static final Pattern TAG_QUESTION = Pattern.compile(
            ",\\s+((o no|no|verdad|cierto|ok|vale|s\u00ed|si|eh|ya|y (t\u00fa|tu|vos|usted))\\s*)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "Hola como estas?": the question starts after the greeting, even without a comma.
    private static final Pattern QUESTION_AFTER_GREETING = Pattern.compile(
            "^((hola+|holi+|holis|hey|ey+|oye|oie|bueno|pues|amor|buenas( tardes| noches)?|"
                    + "buenos d[\u00edi]as|gracias|perd[o\\u00f3]n|(muy |todo )?bien|(ja){2,}|j(aja)+),?\\s+)+"
                    + "(?=" + questionStart() + "|en serio|de verdad|(me|nos) \\p{L}+[ae]s(?!\\p{L})|y (t\u00fa|tu|vos|usted)(?!\\p{L}))",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Smileys are not brackets.
    private static final Pattern SMILEY = Pattern.compile("[:;=]-?[()\\[\\]]");

    // Words that start a question; without accents only in unambiguous expressions.
    private static String questionStart() {
        return "(y |pero |o )?((a|de|en|por|con|para) )?"
                + "((qu\u00e9|c\u00f3mo|cu\u00e1l(es)?|cu\u00e1ndo|d\u00f3nde|ad\u00f3nde|"
                + "qui\u00e9n(es)?|cu\u00e1nt[oa]s?)(?!\\p{L})"
                + "|como (est[a\u00e1]s?|te|va|vas|andas|amaneciste|sigues)(?!\\p{L})"
                + "|que (tal|haces|onda|pas[o\u00f3])(?!\\p{L})"
                + "|donde (est[a\u00e1]s?|andas|vas)(?!\\p{L}))";
    }

    private static final List<String> ENGLISH = Arrays.asList(
            "the", "you", "your", "is", "are", "was", "what", "how", "why", "who", "where",
            "when", "do", "does", "did", "can", "will", "my", "it", "this", "that", "and",
            "of", "to", "i", "i'm", "sure", "right", "yes");

    private SpanishOpeningSign() {}

    /** The opening mark that pairs with the typed closing one, or 0 if none. */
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

    /** The closing mark that pairs with the typed opening one, or 0 if none. */
    public static char closingFor(final char open) {
        switch (open) {
            case '\u00bf': return '?';
            case '\u00a1': return '!';
            case '(': return ')';
            case '<': return '>';
            case '[': return ']';
            case '{': return '}';
            case '\u00ab': return '\u00bb';
            // Quotes close themselves. They are not in openingFor: a typed quote adds nothing before.
            case '"': return '"';
            case '\'': return '\'';
            default: return 0;
        }
    }

    /** True if this code point is an opening mark we auto-complete with a closing pair. */
    public static boolean isAutoCloseableOpen(final int codePoint) {
        return closingFor((char) codePoint) != 0;
    }

    public static boolean isQuote(final int codePoint) {
        return codePoint == '"' || codePoint == '\'';
    }

    /**
     * True if the character typed right after "<" shows it was not a pair: "<3", "a < b",
     * "<=", "<-" and "<<" must stay as typed.
     */
    public static boolean cancelsAnglePair(final int codePoint) {
        return codePoint == ' ' || codePoint == '\n' || codePoint == '=' || codePoint == '-' || codePoint == '<'
                || Character.isDigit(codePoint);
    }

    /**
     * A quote opens a pair only where a quotation can start, and when no other one is waiting
     * to be closed in the line. So the apostrophe of "don't" and closing quotes stay single.
     */
    private static boolean quoteOpensPair(final String before, final char quote) {
        final int last = before.length() - 1;
        if (last == 0) return true;
        final char prev = before.charAt(last - 1);
        if (!Character.isWhitespace(prev) && "([{<=\u00ab\u00bf\u00a1\u2014".indexOf(prev) < 0
                && !(isQuote(prev) && prev != quote)) return false;
        int open = 0;
        for (int i = before.lastIndexOf('\n') + 1; i < last; i++) {
            if (before.charAt(i) != quote) continue;
            // An apostrophe inside a word is not a quote.
            if (quote == '\'' && i > 0 && Character.isLetterOrDigit(before.charAt(i - 1))
                    && Character.isLetterOrDigit(before.charAt(i + 1))) continue;
            open++;
        }
        return open % 2 == 0;
    }

    /** True if this code point is a closing mark we may insert an opening for. */
    public static boolean isAutoOpenableClose(final int codePoint) {
        return openingFor((char) codePoint) != 0;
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
        final String opened = SMILEY.matcher(
                body.substring(bracket ? body.lastIndexOf('\n') + 1 : start)).replaceAll("");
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
        if (close == '?') {
            final java.util.regex.Matcher verb = VERB_QUESTION_AFTER_COMMA.matcher(sentence);
            while (verb.find()) afterComma = Math.max(afterComma, verb.end());
        }
        final java.util.regex.Matcher tag = TAG_QUESTION.matcher(sentence);
        if (tag.find()) afterComma = tag.start(1);
        if (afterComma < 0) {
            final java.util.regex.Matcher greeting = QUESTION_AFTER_GREETING.matcher(sentence);
            if (greeting.find()) afterComma = greeting.end();
        }
        final java.util.regex.Matcher call = CALL_WITH_COMMA.matcher(sentence);
        if (call.find()) afterComma = Math.max(afterComma, call.end());
        final java.util.regex.Matcher bare = CALL_WITHOUT_COMMA.matcher(sentence);
        if (bare.find()) afterComma = Math.max(afterComma, bare.end());
        if (close == '?' && afterComma < 0 && !WHOLE_QUESTION.matcher(sentence).find()) {
            final java.util.regex.Matcher middle = MIDDLE_QUESTION.matcher(sentence);
            if (middle.find()) afterComma = middle.start();
        }
        if (close == '?' && afterComma < 0 && !CLEAR_OPENING.matcher(sentence).find()) return -1;
        if (afterComma >= 0) {
            start += afterComma;
            sentence = sentence.substring(afterComma);
        }
        if (close == '?' && !WHOLE_QUESTION.matcher(sentence).find()) {
            final java.util.regex.Matcher unmarked = UNMARKED_QUESTION.matcher(sentence);
            // Up to two words before the verb ("ma\u00f1ana t\u00fa puedes") are a normal question.
            if (unmarked.find()
                    && sentence.substring(0, unmarked.start()).trim().split("\\s+").length > 2) {
                return -1;
            }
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

    /**
     * Whether we should insert the matching close right after an opening mark just typed.
     * Skips emoticons and incomplete pairs already balanced in the immediate context.
     */
    public static boolean shouldInsertCloseAfterOpen(final String beforeIncludingOpen, final char open) {
        final char close = closingFor(open);
        if (close == 0) return false;
        if (beforeIncludingOpen.isEmpty()) return false;
        final int last = beforeIncludingOpen.length() - 1;
        if (beforeIncludingOpen.charAt(last) != open) return false;
        // ":(" ":)" style: letter/digit not required before open, but avoid after colon without space.
        if (last >= 1) {
            final char prev = beforeIncludingOpen.charAt(last - 1);
            if (prev == ':' || prev == ';') return false;
            // "<<" and "5<" are operators.
            if (open == '<' && (prev == '<' || Character.isDigit(prev))) return false;
        }
        if (isQuote(open)) return quoteOpensPair(beforeIncludingOpen, open);
        // A stray closing mark earlier in the line ("1) algo (") does not close this one.
        return true;
    }

    /**
     * If the text right before the cursor is open+close (pair just inserted, cursor between them
     * after moving? or open alone with close after), detect a paired delete.
     * @param textBefore cursor-before text
     * @param textAfter  cursor-after text (may be null)
     * @return 2 if should delete open before and close after; 1 if only one char; 0 if not our case
     */
    public static int pairedDeleteLength(final CharSequence textBefore, final CharSequence textAfter) {
        if (textBefore == null || textBefore.length() == 0) return 0;
        final int beforeCp = Character.codePointBefore(textBefore, textBefore.length());
        final char open = (char) beforeCp;
        final char close = closingFor(open);
        if (close == 0) return 0;
        if (textAfter != null && textAfter.length() > 0
                && textAfter.charAt(0) == close) {
            return Character.charCount(beforeCp) + 1;
        }
        // Also: text before ends with open+close and cursor is after the close (user typed both
        // and cursor advanced past close — rare). Prefer normal delete then.
        return 0;
    }

    /**
     * @return the index of the opening mark that matches the closing mark ending {@code text},
     *     or -1 if the text does not end with a closing mark or it has no opening one
     */
    public static int matchingOpenIndex(final CharSequence text) {
        if (text == null || text.length() == 0) return -1;
        final char close = text.charAt(text.length() - 1);
        final char open = openingFor(close);
        if (open == 0) return -1;
        int depth = 0;
        for (int i = text.length() - 1; i >= 0; i--) {
            if (text.charAt(i) == close) {
                depth++;
            } else if (text.charAt(i) == open && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** Identifies an opening mark by the text that leads up to it. */
    public static String pairKey(final CharSequence text, final int openIndex) {
        return text.subSequence(Math.max(0, openIndex - 24), openIndex + 1).toString();
    }

    private static int count(final String text, final char mark) {
        int total = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == mark) total++;
        }
        return total;
    }
}
