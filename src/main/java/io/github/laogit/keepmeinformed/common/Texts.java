package io.github.laogit.keepmeinformed.common;

/**
 * Small, allocation-light helpers for untrusted text that is about to be stored.
 */
public final class Texts {

    private Texts() {
    }

    public static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() <= maxLength) {
            return trimmed;
        }
        return trimmed.substring(0, maxLength).trim();
    }

    public static String truncateNullable(String value, int maxLength) {
        String cleaned = blankToNull(value);
        return cleaned == null ? null : truncate(cleaned, maxLength);
    }
}
