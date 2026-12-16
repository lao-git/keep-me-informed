package io.github.laogit.keepmeinformed.ingestion;

import org.springframework.web.util.HtmlUtils;

import java.util.Locale;
import java.util.Set;

/**
 * Converts untrusted feed markup (titles, summaries, author names) into plain text.
 *
 * <p>Tags, comments and script/style blocks are removed, the common HTML entities are
 * decoded exactly once (never recursively) and whitespace is collapsed. The result is
 * intended to be stored and rendered as text, never as HTML.</p>
 */
final class HtmlText {

    private static final Set<String> BLOCK_TAGS = Set.of(
            "address", "article", "aside", "blockquote", "br", "dd", "div", "dl", "dt",
            "figcaption", "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6",
            "header", "hr", "li", "main", "nav", "ol", "p", "pre", "section", "table",
            "tbody", "td", "tfoot", "th", "thead", "tr", "ul");

    private HtmlText() {
    }

    /**
     * Returns plain text for the given markup, or {@code null} when nothing readable
     * remains.
     */
    static String toPlainText(String html) {
        if (html == null || html.isBlank()) {
            return null;
        }
        String unwrapped = html.replace("<![CDATA[", "").replace("]]>", "");
        String markupFree = stripMarkup(unwrapped);
        String decoded = decodeEntities(markupFree);
        return collapseWhitespace(decoded);
    }

    private static String stripMarkup(String input) {
        StringBuilder out = new StringBuilder(input.length());
        int length = input.length();
        int index = 0;
        while (index < length) {
            char current = input.charAt(index);
            if (current != '<') {
                out.append(current);
                index++;
                continue;
            }
            if (input.startsWith("<!--", index)) {
                int end = input.indexOf("-->", index + 4);
                index = end < 0 ? length : end + 3;
                continue;
            }
            if (index + 1 < length && (input.charAt(index + 1) == '!' || input.charAt(index + 1) == '?')) {
                int end = input.indexOf('>', index + 2);
                index = end < 0 ? length : end + 1;
                continue;
            }
            int cursor = index + 1;
            boolean closing = false;
            if (cursor < length && input.charAt(cursor) == '/') {
                closing = true;
                cursor++;
            }
            if (cursor >= length || !Character.isLetter(input.charAt(cursor))) {
                // A lone '<' in running text (for example "5 < 10") is kept.
                out.append(current);
                index++;
                continue;
            }
            int nameStart = cursor;
            while (cursor < length && isTagNameChar(input.charAt(cursor))) {
                cursor++;
            }
            int close = findTagEnd(input, cursor);
            if (close < 0) {
                // An unterminated tag is not trustworthy markup; keep the rest as text.
                out.append(input, index, length);
                break;
            }
            String tagName = input.substring(nameStart, cursor).toLowerCase(Locale.ROOT);
            if (!closing && (tagName.equals("script") || tagName.equals("style"))) {
                boolean selfClosing = close > nameStart && input.charAt(close - 1) == '/';
                index = selfClosing ? close + 1 : skipElementContent(input, close + 1, tagName);
                out.append(' ');
                continue;
            }
            if (BLOCK_TAGS.contains(tagName)) {
                out.append(' ');
            }
            index = close + 1;
        }
        return out.toString();
    }

    private static boolean isTagNameChar(char value) {
        return Character.isLetterOrDigit(value) || value == '-' || value == '_' || value == ':' || value == '.';
    }

    /**
     * Finds the closing {@code >} of a tag while ignoring angle brackets inside quoted
     * attribute values.
     */
    private static int findTagEnd(String input, int from) {
        char quote = 0;
        for (int i = from; i < input.length(); i++) {
            char value = input.charAt(i);
            if (quote != 0) {
                if (value == quote) {
                    quote = 0;
                }
            } else if (value == '"' || value == '\'') {
                quote = value;
            } else if (value == '>') {
                return i;
            }
        }
        return -1;
    }

    private static int skipElementContent(String input, int from, String tagName) {
        String closing = "</" + tagName;
        int index = from;
        while (index < input.length()) {
            int found = indexOfIgnoreCase(input, closing, index);
            if (found < 0) {
                return input.length();
            }
            int after = found + closing.length();
            if (after >= input.length()) {
                return input.length();
            }
            char next = input.charAt(after);
            if (next == '>' || next == '/' || Character.isWhitespace(next)) {
                int end = input.indexOf('>', after);
                return end < 0 ? input.length() : end + 1;
            }
            index = after;
        }
        return input.length();
    }

    private static int indexOfIgnoreCase(String haystack, String needle, int fromIndex) {
        int limit = haystack.length() - needle.length();
        for (int i = Math.max(0, fromIndex); i <= limit; i++) {
            if (haystack.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    private static String decodeEntities(String text) {
        // Spring's encoder covers HTML 4 named and numeric entities; &apos; is the one
        // common entity it leaves alone. Replacing it before unescaping keeps decoding
        // single-pass, so "&amp;lt;" becomes "&lt;" rather than "<".
        return HtmlUtils.htmlUnescape(text.replace("&apos;", "'"));
    }

    private static String collapseWhitespace(String text) {
        StringBuilder out = new StringBuilder(text.length());
        boolean pendingSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char value = text.charAt(i);
            if (Character.isHighSurrogate(value)) {
                if (i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                    appendSeparator(out, pendingSpace);
                    pendingSpace = false;
                    out.append(value).append(text.charAt(i + 1));
                    i++;
                }
                continue;
            }
            if (Character.isLowSurrogate(value)) {
                continue;
            }
            if (isWhitespace(value) || Character.isISOControl(value) || value == '\u200B' || value == '\uFEFF') {
                pendingSpace = true;
                continue;
            }
            appendSeparator(out, pendingSpace);
            pendingSpace = false;
            out.append(value);
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static boolean isWhitespace(char value) {
        return Character.isWhitespace(value) || Character.isSpaceChar(value);
    }

    private static void appendSeparator(StringBuilder out, boolean pendingSpace) {
        if (pendingSpace && out.length() > 0) {
            out.append(' ');
        }
    }
}
