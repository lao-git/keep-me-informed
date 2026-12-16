package io.github.laogit.keepmeinformed.review;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared, dependency-free builders for review tests: KmiProperties records, review
 * inputs and OpenAI-compatible JSON bodies.
 */
final class ReviewTestFixtures {

    static final Instant PUBLISHED = Instant.parse("2026-03-10T08:30:00Z");
    static final String MODEL = "fake-model";
    static final String API_KEY = "test-api-key-123";
    static final List<String> DEFAULT_INTERESTS = List.of("artificial intelligence", "world affairs");

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ReviewTestFixtures() {
    }

    static JsonMapper mapper() {
        return MAPPER;
    }

    static KmiProperties properties(KmiProperties.Review.Mode mode, String baseUrl, String apiKey,
                                    String model, Duration timeout) {
        return new KmiProperties(
                new KmiProperties.Profile(DEFAULT_INTERESTS),
                new KmiProperties.Ingestion(List.of(), Duration.ofMinutes(15), Duration.ofSeconds(5), 25,
                        Duration.ofSeconds(2), Duration.ofSeconds(5), false),
                new KmiProperties.Review(mode),
                new KmiProperties.Llm(baseUrl, apiKey, model, timeout));
    }

    static KmiProperties properties(KmiProperties.Review.Mode mode) {
        return properties(mode, "", "", "", Duration.ofSeconds(2));
    }

    static KmiProperties llmProperties(String baseUrl, String apiKey, String model, Duration timeout) {
        return properties(KmiProperties.Review.Mode.LLM, baseUrl, apiKey, model, timeout);
    }

    static KmiProperties llmProperties(String baseUrl) {
        return llmProperties(baseUrl, API_KEY, MODEL, Duration.ofSeconds(2));
    }

    static ReviewInput input(String title, String excerpt) {
        return input(title, excerpt, DEFAULT_INTERESTS);
    }

    static ReviewInput input(String title, String excerpt, List<String> interests) {
        return new ReviewInput(title, "Example Source", "https://example.test/story", "Reporter",
                excerpt, PUBLISHED, interests);
    }

    /**
     * Wraps model content in an OpenAI chat-completion envelope that also carries
     * unknown top-level and per-choice fields, exercising ignoreUnknown handling.
     */
    static String completion(String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", content);
        Map<String, Object> choice = new LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("message", message);
        choice.put("finish_reason", "stop");
        choice.put("logprobs", null);
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("prompt_tokens", 100);
        usage.put("completion_tokens", 50);
        usage.put("total_tokens", 150);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "chatcmpl-test");
        body.put("object", "chat.completion");
        body.put("created", 1);
        body.put("model", MODEL);
        body.put("choices", List.of(choice));
        body.put("usage", usage);
        return MAPPER.writeValueAsString(body);
    }

    static String reviewJson(String category, List<String> subjects, int relevance, int impact,
                             String summary, String relevanceRationale, String impactRationale) {
        Map<String, Object> body = reviewMap(category, subjects, relevance, impact, summary,
                relevanceRationale, impactRationale);
        return MAPPER.writeValueAsString(body);
    }

    static Map<String, Object> reviewMap(String category, List<String> subjects, int relevance, int impact,
                                         String summary, String relevanceRationale, String impactRationale) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("category", category);
        body.put("subjects", subjects);
        body.put("relevance", relevance);
        body.put("impact", impact);
        body.put("summary", summary);
        body.put("relevanceRationale", relevanceRationale);
        body.put("impactRationale", impactRationale);
        return body;
    }

    static String validContent() {
        return reviewJson("TECHNOLOGY", List.of("Artificial intelligence", "OpenAI"), 82, 64,
                "A new model was announced.",
                "Matches the artificial intelligence interest strongly; world affairs is not covered.",
                "Significant for the technology sector and many users.");
    }
}
