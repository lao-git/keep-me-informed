package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewEngineType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A structured review. The constructor is the contract boundary: engines (including the
 * LLM parser) must produce a valid result or fail with an exception.
 */
public record ReviewResult(
        Category category,
        List<String> subjects,
        int relevance,
        int impact,
        String summary,
        String relevanceRationale,
        String impactRationale,
        ReviewEngineType engine,
        String model
) {

    public static final int MAX_SUBJECTS = 5;
    public static final int MAX_SUBJECT_LENGTH = 80;
    public static final int MAX_SUMMARY_LENGTH = 2000;
    public static final int MAX_RATIONALE_LENGTH = 1000;
    public static final int MAX_MODEL_LENGTH = 120;

    public ReviewResult {
        if (category == null) {
            throw new IllegalArgumentException("category is required");
        }
        engine = Objects.requireNonNull(engine, "engine");
        if (relevance < 0 || relevance > 100) {
            throw new IllegalArgumentException("relevance must be between 0 and 100");
        }
        if (impact < 0 || impact > 100) {
            throw new IllegalArgumentException("impact must be between 0 and 100");
        }
        subjects = normalizeSubjects(subjects);
        summary = requireText(summary, MAX_SUMMARY_LENGTH, "summary");
        relevanceRationale = requireText(relevanceRationale, MAX_RATIONALE_LENGTH, "relevanceRationale");
        impactRationale = requireText(impactRationale, MAX_RATIONALE_LENGTH, "impactRationale");
        if (model != null) {
            model = model.trim();
            if (model.isEmpty()) {
                model = null;
            } else if (model.length() > MAX_MODEL_LENGTH) {
                throw new IllegalArgumentException("model must be at most " + MAX_MODEL_LENGTH + " characters");
            }
        }
    }

    /**
     * Priority is round(0.5 * relevance + 0.5 * impact), computed with half-up rounding.
     */
    public int priority() {
        return (relevance + impact + 1) / 2;
    }

    public ReviewResult withEngine(ReviewEngineType newEngine, String newModel) {
        return new ReviewResult(category, subjects, relevance, impact, summary,
                relevanceRationale, impactRationale, newEngine, newModel);
    }

    private static List<String> normalizeSubjects(List<String> raw) {
        if (raw == null) {
            throw new IllegalArgumentException("subjects are required");
        }
        List<String> cleaned = new ArrayList<>();
        for (String subject : raw) {
            if (subject == null || subject.isBlank()) {
                continue;
            }
            String trimmed = subject.trim();
            if (trimmed.length() > MAX_SUBJECT_LENGTH) {
                throw new IllegalArgumentException("each subject must be at most " + MAX_SUBJECT_LENGTH + " characters");
            }
            boolean duplicate = cleaned.stream().anyMatch(existing -> existing.toLowerCase(Locale.ROOT).equals(trimmed.toLowerCase(Locale.ROOT)));
            if (!duplicate) {
                cleaned.add(trimmed);
            }
        }
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("at least one subject is required");
        }
        if (cleaned.size() > MAX_SUBJECTS) {
            throw new IllegalArgumentException("at most " + MAX_SUBJECTS + " subjects are allowed");
        }
        return List.copyOf(cleaned);
    }

    private static String requireText(String value, int maxLength, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " must be at most " + maxLength + " characters");
        }
        return trimmed;
    }
}
