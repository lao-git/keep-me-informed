package io.github.laogit.keepmeinformed.review;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Small, deterministic text helpers shared by the heuristic reviewer and the LLM
 * prompt builder. Tokenisation is deliberately simple and locale independent:
 *
 * <ul>
 *   <li>Text is split into runs of Unicode letters/digits; apostrophes are dropped and
 *       every other character (whitespace, punctuation, hyphens) separates tokens.</li>
 *   <li>Tokens are lower-cased with {@link Locale#ROOT} and lightly singularised so
 *       "markets" matches "market" and "policies" matches "policy". A small irregular
 *       table covers the common newsroom exceptions ("crises", "movies", "houses").</li>
 *   <li>Stopwords are dropped only by {@link #contentTokens(String)}; phrase matching
 *       works on content tokens so "state of emergency" and "rate decision" behave
 *       predictably.</li>
 * </ul>
 */
final class ReviewText {

    private static final Map<String, String> IRREGULAR_SINGULARS = Map.ofEntries(
            Map.entry("news", "news"),
            Map.entry("series", "series"),
            Map.entry("species", "species"),
            Map.entry("crises", "crisis"),
            Map.entry("analyses", "analysis"),
            Map.entry("theses", "thesis"),
            Map.entry("hypotheses", "hypothesis"),
            Map.entry("diagnoses", "diagnosis"),
            Map.entry("children", "child"),
            Map.entry("women", "woman"),
            Map.entry("men", "man"),
            Map.entry("movies", "movie"),
            Map.entry("cookies", "cookie"),
            Map.entry("zombies", "zombie"),
            Map.entry("selfies", "selfie"),
            Map.entry("calories", "calorie"),
            Map.entry("brownies", "brownie"),
            Map.entry("cases", "case"),
            Map.entry("houses", "house"),
            Map.entry("uses", "use"),
            Map.entry("causes", "cause"),
            Map.entry("responses", "response"),
            Map.entry("releases", "release"),
            Map.entry("increases", "increase"),
            Map.entry("decreases", "decrease"),
            Map.entry("promises", "promise"),
            Map.entry("courses", "course"),
            Map.entry("forces", "force"),
            Map.entry("sources", "source"),
            Map.entry("resources", "resource"),
            Map.entry("bases", "base"),
            Map.entry("phases", "phase"),
            Map.entry("purchases", "purchase"),
            Map.entry("expenses", "expense"),
            Map.entry("licenses", "license"),
            Map.entry("defenses", "defense"),
            Map.entry("offenses", "offense"),
            Map.entry("rises", "rise"),
            Map.entry("raises", "raise"),
            Map.entry("surprises", "surprise"),
            Map.entry("exercises", "exercise"),
            Map.entry("enterprises", "enterprise"),
            Map.entry("franchises", "franchise")
    );

    private static final Set<String> STOPWORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "been", "being", "but", "by",
            "can", "could", "did", "do", "does", "doing", "for", "from", "had", "has",
            "have", "having", "he", "her", "hers", "him", "his", "how", "i", "if",
            "in", "into", "is", "it", "its", "may", "me", "might", "more", "most", "my",
            "no", "nor", "not", "of", "on", "once", "only", "or", "other", "our", "ours",
            "out", "over", "own", "same", "she", "should", "so", "some", "such", "than",
            "that", "the", "their", "theirs", "them", "then", "there", "these", "they",
            "this", "those", "through", "to", "too", "under", "until", "up", "very",
            "was", "we", "were", "what", "when", "where", "which", "while", "who",
            "whom", "why", "will", "with", "would", "you", "your", "yours"
    );

    private static final Set<String> APOSTROPHES = Set.of("'", "\u2019");

    private ReviewText() {
    }

    /**
     * All normalized tokens in {@code text}, including stopwords, in reading order.
     */
    static List<String> tokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isLetterOrDigit(codePoint)) {
                current.appendCodePoint(codePoint);
            } else if (!isApostrophe(codePoint)) {
                flush(current, tokens);
            }
        }
        flush(current, tokens);
        return List.copyOf(tokens);
    }

    /**
     * Normalized tokens without stopwords. Used for keyword, signal and phrase checks.
     */
    static List<String> contentTokens(String text) {
        List<String> all = tokens(text);
        if (all.isEmpty()) {
            return List.of();
        }
        List<String> content = new ArrayList<>(all.size());
        for (String token : all) {
            if (!STOPWORDS.contains(token)) {
                content.add(token);
            }
        }
        return List.copyOf(content);
    }

    static boolean isStopword(String normalizedToken) {
        return STOPWORDS.contains(normalizedToken);
    }

    /**
     * True when {@code phrase} occurs as a contiguous run inside {@code tokens}.
     */
    static boolean containsPhrase(List<String> tokens, List<String> phrase) {
        if (phrase == null || phrase.isEmpty() || tokens == null || tokens.size() < phrase.size()) {
            return false;
        }
        int lastStart = tokens.size() - phrase.size();
        for (int start = 0; start <= lastStart; start++) {
            boolean matches = true;
            for (int offset = 0; offset < phrase.size(); offset++) {
                if (!tokens.get(start + offset).equals(phrase.get(offset))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return true;
            }
        }
        return false;
    }

    /**
     * Lower-cases and removes a trailing plural. Exposed for tests and lexicon loading.
     */
    static String singularize(String token) {
        String irregular = IRREGULAR_SINGULARS.get(token);
        if (irregular != null) {
            return irregular;
        }
        int length = token.length();
        if (length <= 3) {
            return token;
        }
        if (token.endsWith("ies") && length > 4) {
            return token.substring(0, length - 3) + "y";
        }
        if (token.endsWith("ses") || token.endsWith("xes") || token.endsWith("zes")
                || token.endsWith("ches") || token.endsWith("shes")) {
            return token.substring(0, length - 2);
        }
        if (token.endsWith("s") && !token.endsWith("ss") && !token.endsWith("us") && !token.endsWith("is")) {
            return token.substring(0, length - 1);
        }
        return token;
    }

    private static boolean isApostrophe(int codePoint) {
        return APOSTROPHES.contains(new String(Character.toChars(codePoint)));
    }

    private static void flush(StringBuilder current, List<String> tokens) {
        if (current.length() == 0) {
            return;
        }
        String lowered = current.toString().toLowerCase(Locale.ROOT);
        tokens.add(singularize(lowered));
        current.setLength(0);
    }
}
