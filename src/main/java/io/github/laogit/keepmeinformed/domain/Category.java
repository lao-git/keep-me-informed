package io.github.laogit.keepmeinformed.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * The single category assigned to a reviewed story.
 */
public enum Category {
    WORLD("World"),
    POLITICS("Politics"),
    BUSINESS("Business"),
    TECHNOLOGY("Technology"),
    SCIENCE("Science"),
    HEALTH("Health"),
    CLIMATE("Climate"),
    CULTURE("Culture"),
    SPORTS("Sports"),
    OTHER("Other");

    private final String label;

    Category(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /**
     * Parses a category name or label case-insensitively.
     */
    public static Optional<Category> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(category -> category.name().equals(normalized) || category.label.toUpperCase(Locale.ROOT).equals(normalized))
                .findFirst();
    }
}
