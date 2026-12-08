package com.alien.common.util;

import com.alien.common.gameplay.hive.location.HiveLocation;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/**
 * Rewrites "queen" as "empress" in hive-voiced lines when an empress sits the hive's throne, keeping case and grammar
 * ("a queen" to "an empress", "queen's", "queens", "QUEEN"). Whole words only; queen-ruled hives get the text back
 * untouched. Only for lines about the hive's own ruler, not daughters, rivals or captives.
 */
public final class RoyalText {

    private static final Pattern ARTICLE = Pattern.compile("\\b([Aa]) (queen)\\b");

    private static final Pattern WORD = Pattern.compile("\\b(QUEEN|Queen|queen)(S|s|'s|'S)?\\b");

    private RoyalText() {}

    /** As {@link #forRuler(String, boolean)}, with the ruler read from the hive. */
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
