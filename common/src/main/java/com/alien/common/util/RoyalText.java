package com.alien.common.util;

import com.alien.common.gameplay.hive.location.HiveLocation;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/**
 * [stated] Oct 19 - "many of them specify queen even if an empress hive does them please have an optional text that
 * replaces the word queen or queen's with empress or empress's if its an empress sitting hive".
 * <p>
 * One place every hive-voiced line goes through: hand it the text and the hive, and if an EMPRESS sits that hive's
 * throne every "queen" in it becomes "empress", keeping the line's own capitals and grammar - "a queen" becomes "an
 * empress", "queen's" "empress's", "queens" "empresses", "QUEEN" "EMPRESS". A queen-ruled hive's text comes back
 * untouched. Whole words only, so a word merely containing the letters is never rewritten.
 * </p>
 * <p>
 * Only for lines spoken BY the hive about its ruler. A line about some other queen - a daughter being raised, a rival,
 * a captive - is about a queen whatever the hive is, and is not passed through here.
 * </p>
 */
public final class RoyalText {

    private static final Pattern ARTICLE = Pattern.compile("\\b([Aa]) (queen)\\b");

    private static final Pattern WORD = Pattern.compile("\\b(QUEEN|Queen|queen)(S|s|'s|'S)?\\b");

    private RoyalText() {}

    /** As {@link #forRuler(String, boolean)}, the ruler read from the hive: an empress sits it or not. */
    public static String forHive(String text, @Nullable HiveLocation location) {
        return forRuler(text, location != null && location.hasSittingEmpress());
    }

    /** The text with its queen rewritten as an empress when {@code empress}; untouched otherwise. */
    public static String forRuler(String text, boolean empress) {
        if (!empress || text == null || text.isEmpty()) {
            return text;
        }

        // "a queen" -> "an empress": the article changes with the vowel.
        var withArticles = ARTICLE.matcher(text).replaceAll(match -> match.group(1) + "n " + match.group(2));
        var out = new StringBuilder();
        var matcher = WORD.matcher(withArticles);

        while (matcher.find()) {
            var word = matcher.group(1);
            var suffix = matcher.group(2);
            var empressWord = switch (word) {
                case "QUEEN" -> "EMPRESS";
                case "Queen" -> "Empress";
                default -> "empress";
            };

            String replacement;

            if (suffix == null) {
                replacement = empressWord;
            } else if (suffix.equalsIgnoreCase("s")) {
                // queens -> empresses
                replacement = empressWord + (word.equals("QUEEN") ? "ES" : "es");
            } else {
                replacement = empressWord + suffix;
            }

            matcher.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(replacement));
        }

        matcher.appendTail(out);
        return out.toString();
    }
}
