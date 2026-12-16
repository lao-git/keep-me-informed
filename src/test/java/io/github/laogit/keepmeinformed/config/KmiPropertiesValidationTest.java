package io.github.laogit.keepmeinformed.config;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class KmiPropertiesValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void acceptsAValidConfiguration() {
        assertThat(validator.validate(valid())).isEmpty();
    }

    @Test
    void rejectsBlankOrEmptyInterests() {
        KmiProperties empty = withInterests(List.of());
        assertThat(violations(empty)).anyMatch(message -> message.contains("between 1 and 20"));

        KmiProperties blank = withInterests(List.of("  "));
        assertThat(violations(blank)).anyMatch(message -> message.contains("must not be blank"));

        List<String> tooMany = IntStream.range(0, 21).mapToObj(i -> "topic " + i).toList();
        assertThat(violations(withInterests(tooMany))).anyMatch(message -> message.contains("between 1 and 20"));
    }

    @Test
    void rejectsNonHttpFeedUrlsAndInvalidTimings() {
        KmiProperties.Ingestion badFeed = new KmiProperties.Ingestion(
                List.of(new KmiProperties.Ingestion.Feed("Bad", "ftp://example.test/feed")),
                Duration.ofMinutes(15), Duration.ofSeconds(5), 25, Duration.ofSeconds(10), Duration.ofSeconds(20), true);
        KmiProperties withBadFeed = new KmiProperties(valid().profile(), badFeed, valid().review(), valid().llm());
        assertThat(violations(withBadFeed)).anyMatch(message -> message.contains("http:// or https://"));

        KmiProperties.Ingestion badTiming = new KmiProperties.Ingestion(
                List.of(), Duration.ZERO, Duration.ofSeconds(5), 25, Duration.ofSeconds(10), Duration.ofSeconds(20), true);
        KmiProperties withBadTiming = new KmiProperties(valid().profile(), badTiming, valid().review(), valid().llm());
        assertThat(violations(withBadTiming)).anyMatch(message -> message.contains("durations must be positive"));

        KmiProperties.Ingestion tooManyItems = new KmiProperties.Ingestion(
                List.of(), Duration.ofMinutes(15), Duration.ofSeconds(5), 101, Duration.ofSeconds(10), Duration.ofSeconds(20), true);
        KmiProperties withTooManyItems = new KmiProperties(valid().profile(), tooManyItems, valid().review(), valid().llm());
        assertThat(violations(withTooManyItems)).anyMatch(message -> message.contains("at most 100"));
    }

    @Test
    void llmIsOnlyConfiguredWithBaseUrlAndModel() {
        assertThat(valid().llm().configured()).isFalse();
        assertThat(new KmiProperties.Llm("http://localhost:11434/v1", "", "llama3", Duration.ofSeconds(5)).configured()).isTrue();
        assertThat(new KmiProperties.Llm("http://localhost:11434/v1", "", "", Duration.ofSeconds(5)).configured()).isFalse();
        assertThat(new KmiProperties.Llm("", "key", "model", Duration.ofSeconds(5)).configured()).isFalse();

        KmiProperties.Llm badTimeout = new KmiProperties.Llm("", "", "", Duration.ZERO);
        KmiProperties props = new KmiProperties(valid().profile(), valid().ingestion(), valid().review(), badTimeout);
        assertThat(violations(props)).anyMatch(message -> message.contains("timeout must be positive"));
    }

    @Test
    void rejectsMalformedLlmBaseUrlAndUnconfiguredLlmModeAtStartup() {
        KmiProperties.Llm malformed = new KmiProperties.Llm("not-a-url", "", "model", Duration.ofSeconds(5));
        KmiProperties withMalformed = new KmiProperties(valid().profile(), valid().ingestion(),
                new KmiProperties.Review(KmiProperties.Review.Mode.AUTO), malformed);
        assertThat(violations(withMalformed)).anyMatch(message -> message.contains("kmi.llm.base-url must be blank or an absolute http(s) URL"));

        KmiProperties.Llm ftp = new KmiProperties.Llm("ftp://example.test/v1", "", "model", Duration.ofSeconds(5));
        KmiProperties withFtp = new KmiProperties(valid().profile(), valid().ingestion(),
                new KmiProperties.Review(KmiProperties.Review.Mode.AUTO), ftp);
        assertThat(violations(withFtp)).anyMatch(message -> message.contains("kmi.llm.base-url"));

        KmiProperties.Llm local = new KmiProperties.Llm("http://127.0.0.1:11434/v1", "", "llama3", Duration.ofSeconds(5));
        KmiProperties withLocal = new KmiProperties(valid().profile(), valid().ingestion(),
                new KmiProperties.Review(KmiProperties.Review.Mode.LLM), local);
        assertThat(violations(withLocal)).isEmpty();

        KmiProperties llmModeUnconfigured = new KmiProperties(valid().profile(), valid().ingestion(),
                new KmiProperties.Review(KmiProperties.Review.Mode.LLM), new KmiProperties.Llm("", "", "", Duration.ofSeconds(5)));
        assertThat(violations(llmModeUnconfigured)).anyMatch(message -> message.contains("kmi.review.mode=llm requires"));

        // Base URL alone without a model is still not a complete LLM configuration.
        KmiProperties llmModeBaseOnly = new KmiProperties(valid().profile(), valid().ingestion(),
                new KmiProperties.Review(KmiProperties.Review.Mode.LLM),
                new KmiProperties.Llm("http://127.0.0.1:11434/v1", "", "", Duration.ofSeconds(5)));
        assertThat(violations(llmModeBaseOnly)).anyMatch(message -> message.contains("kmi.review.mode=llm requires"));
    }

    private KmiProperties valid() {
        return new KmiProperties(
                new KmiProperties.Profile(List.of("artificial intelligence", "world affairs")),
                new KmiProperties.Ingestion(List.of(new KmiProperties.Ingestion.Feed("BBC News", "https://feeds.bbci.co.uk/news/rss.xml")),
                        Duration.ofMinutes(15), Duration.ofSeconds(5), 25, Duration.ofSeconds(10), Duration.ofSeconds(20), true),
                new KmiProperties.Review(KmiProperties.Review.Mode.AUTO),
                new KmiProperties.Llm("", "", "", Duration.ofSeconds(45)));
    }

    private KmiProperties withInterests(List<String> interests) {
        return new KmiProperties(new KmiProperties.Profile(interests), valid().ingestion(), valid().review(), valid().llm());
    }

    private List<String> violations(KmiProperties properties) {
        Set<ConstraintViolation<KmiProperties>> violations = validator.validate(properties);
        return violations.stream().map(ConstraintViolation::getMessage).toList();
    }
}
