package org.futo.inputmethod.latin;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fixes an English word that can only be judged once the next one has been typed. */
public final class EnglishPreviousWordFix {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE;
    private static final String END = "(?=[ .,;:?!]+$)";

    // "its fine" / "its okay" -> "it's ..."
    private static final Pattern ITS = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(its)(?= +"
            + "(fine|okay|ok|a|an|the|not|going)"
            + END + ")", FLAGS);

    // "your welcome" -> "you're welcome"
    private static final Pattern YOURE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(your)(?= +welcome" + END + ")", FLAGS);

    // "your right" / "your wrong" when meaning "you're"
    private static final Pattern YOURE2 = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(your)(?= +(sure|welcome|going|not)" + END + ")", FLAGS);

    // "im going" -> "I'm going" (only uncapitalized im as whole word)
    private static final Pattern IM = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(im)(?= +"
            + "(going|coming|doing|trying|looking|being|not|so|very|really|just|already|"
            + "here|there|fine|ok|okay|good|sorry|happy|sad|tired|ready|sure|back)"
            + END + ")", FLAGS);

    // "dont / doesnt / didnt / wont / cant / isnt / arent / wasnt / werent / hasnt / havent / hadnt"
    // only when written without apostrophe as single token before space/punct
    private static final Pattern CONTRACTION = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(dont|doesnt|didnt|wont|cant|isnt|arent|wasnt|werent|"
            + "hasnt|havent|hadnt|wouldnt|couldnt|shouldnt|mustnt|neednt|mightnt|"
            + "theyre|youre|weve|theyve|youve|ive|thats|whats|whos|wheres|heres|theres|"
            + "hes|shes)" + END, FLAGS);

    // "alot of" -> "a lot"
    private static final Pattern ALOT = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(alot)(?= +(of|more|less|to)" + END + ")", FLAGS);

    // "aswell" -> "as well"
    private static final Pattern ASWELL = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(aswell)" + END, FLAGS);

    // "thankyou" -> "thank you"
    private static final Pattern THANKYOU = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(thankyou)" + END, FLAGS);

    // "infront" -> "in front"
    private static final Pattern INFRONT = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(infront)(?= +(of)" + END + ")", FLAGS);

    // "eachother" -> "each other"
    private static final Pattern EACHOTHER = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(eachother)" + END, FLAGS);

    // "nevermind" -> "never mind" (when not the brand)
    private static final Pattern NEVERMIND = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(nevermind)" + END, FLAGS);

    // "noone" -> "no one"
    private static final Pattern NOONE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(noone)" + END, FLAGS);

    // repeated function words: "the the" "to to" "and and"
    private static final Pattern REPEATED = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(the|to|and|of|a|an|for|in|on|at|by|or|but|if)( +\\1)" + END, FLAGS);

    // "should of" / "would of" / "could of" -> "should have" etc.
    private static final Pattern OF_HAVE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(should|would|could|must) +(of)" + END, FLAGS);

    private EnglishPreviousWordFix() {}

    public static String fix(final String before) {
        String result = replace(ITS, before, "it's");
        if (result == null) result = replace(YOURE, before, "you're");
        if (result == null) result = replace(YOURE2, before, "you're");
        if (result == null) result = replace(IM, before, "I'm");
        if (result == null) result = fixContraction(before);
        if (result == null) result = replace(ALOT, before, "a lot");
        if (result == null) result = replace(ASWELL, before, "as well");
        if (result == null) result = replace(THANKYOU, before, "thank you");
        if (result == null) result = replace(INFRONT, before, "in front");
        if (result == null) result = replace(EACHOTHER, before, "each other");
        if (result == null) result = replace(NEVERMIND, before, "never mind");
        if (result == null) result = replace(NOONE, before, "no one");
        if (result == null) result = fixOfHave(before);
        if (result == null) result = removeRepeated(before);
        return result;
    }

    private static String fixOfHave(final String text) {
        final Matcher m = OF_HAVE.matcher(text);
        if (!m.find()) return null;
        final String modal = m.group(1);
        final String fixed = modal + " have";
        // preserve capitalization of modal only
        final String out = Character.isUpperCase(modal.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + out + text.substring(m.end(2));
    }

    private static String fixContraction(final String text) {
        final Matcher m = CONTRACTION.matcher(text);
        if (!m.find()) return null;
        final String typed = m.group(1);
        final String lower = typed.toLowerCase();
        final String fixed;
        switch (lower) {
            case "dont": fixed = "don't"; break;
            case "doesnt": fixed = "doesn't"; break;
            case "didnt": fixed = "didn't"; break;
            case "wont": fixed = "won't"; break;
            case "cant": fixed = "can't"; break;
            case "isnt": fixed = "isn't"; break;
            case "arent": fixed = "aren't"; break;
            case "wasnt": fixed = "wasn't"; break;
            case "werent": fixed = "weren't"; break;
            case "hasnt": fixed = "hasn't"; break;
            case "havent": fixed = "haven't"; break;
            case "hadnt": fixed = "hadn't"; break;
            case "wouldnt": fixed = "wouldn't"; break;
            case "couldnt": fixed = "couldn't"; break;
            case "shouldnt": fixed = "shouldn't"; break;
            case "mustnt": fixed = "mustn't"; break;
            case "neednt": fixed = "needn't"; break;
            case "mightnt": fixed = "mightn't"; break;
            case "theyre": fixed = "they're"; break;
            case "youre": fixed = "you're"; break;
            case "weve": fixed = "we've"; break;
            case "theyve": fixed = "they've"; break;
            case "youve": fixed = "you've"; break;
            case "ive": fixed = "I've"; break;
            case "thats": fixed = "that's"; break;
            case "whats": fixed = "what's"; break;
            case "whos": fixed = "who's"; break;
            case "wheres": fixed = "where's"; break;
            case "heres": fixed = "here's"; break;
            case "theres": fixed = "there's"; break;
            case "hes": fixed = "he's"; break;
            case "shes": fixed = "she's"; break;
            default: return null;
        }
        final String word = typed.equals(typed.toUpperCase()) && typed.length() > 1
                ? fixed.toUpperCase()
                : Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + word + text.substring(m.end(1));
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
                ? fixed.toUpperCase()
                : Character.isUpperCase(typed.charAt(0))
                ? Character.toUpperCase(fixed.charAt(0)) + fixed.substring(1) : fixed;
        return text.substring(0, m.start(1)) + word + text.substring(m.end(1));
    }
}
