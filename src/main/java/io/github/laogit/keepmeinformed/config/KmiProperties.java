package io.github.laogit.keepmeinformed.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;

/**
 * Application configuration under {@code kmi.*}.
 *
 * <p>Bean validation makes malformed configuration fail at startup instead of during a
 * request. Values can be overridden with environment variables (for example
 * {@code KMI_LLM_BASE_URL}) or by editing {@code application.yml}.</p>
 */
@Validated
@ConfigurationProperties(prefix = "kmi")
public record KmiProperties(
        @Valid @NotNull Profile profile,
        @Valid @NotNull Ingestion ingestion,
        @Valid @NotNull Review review,
        @Valid @NotNull Llm llm
) {

    /**
     * Cross-field check: choosing LLM-only review mode without an endpoint and model is
     * a configuration error and must fail at startup, not on every article.
     */
    @AssertTrue(message = "kmi.review.mode=llm requires kmi.llm.base-url and kmi.llm.model to be configured")
    public boolean isLlmModeConfigured() {
        if (review == null || review.mode() != Review.Mode.LLM) {
            return true;
        }
        return llm != null && llm.configured();
    }

    public record Profile(
            @NotNull @Size(min = 1, max = 20, message = "kmi.profile.interests must contain between 1 and 20 interests")
            List<@NotBlank(message = "interests must not be blank") @Size(max = 60, message = "each interest must be at most 60 characters") String> interests
    ) {
    }

    public record Ingestion(
            @NotNull @Size(max = 50, message = "kmi.ingestion.feeds supports at most 50 feeds")
            List<@Valid Feed> feeds,
            @NotNull Duration pollInterval,
            @NotNull Duration initialDelay,
            @Min(value = 1, message = "kmi.ingestion.max-items-per-feed must be at least 1")
            @Max(value = 100, message = "kmi.ingestion.max-items-per-feed must be at most 100")
            int maxItemsPerFeed,
            @NotNull Duration connectTimeout,
            @NotNull Duration requestTimeout,
            boolean schedulingEnabled
    ) {

        public record Feed(
                @NotBlank(message = "feed name must not be blank") @Size(max = 120, message = "feed name must be at most 120 characters") String name,
                @NotBlank(message = "feed URL must not be blank") @Size(max = 1024, message = "feed URL must be at most 1024 characters")
                @Pattern(regexp = "(?i)https?://\\S+", message = "feed URL must start with http:// or https://")
                String url
        ) {
        }

        @AssertTrue(message = "kmi.ingestion durations must be positive (initial-delay may be zero)")
        public boolean isTimingValid() {
            return positive(pollInterval) && nonNegative(initialDelay) && positive(connectTimeout) && positive(requestTimeout);
        }

        private static boolean positive(Duration value) {
            return value != null && !value.isZero() && !value.isNegative();
        }

        private static boolean nonNegative(Duration value) {
            return value != null && !value.isNegative();
        }
    }

    public record Review(@NotNull Mode mode) {

        public enum Mode {
            AUTO,
            HEURISTIC,
            LLM
        }
    }

    public record Llm(
            @NotNull String baseUrl,
            @NotNull String apiKey,
            @NotNull String model,
            @NotNull Duration timeout
    ) {

        /**
         * An OpenAI-compatible endpoint needs a base URL and model. API keys are optional
         * so local runtimes such as Ollama can be used without one.
         */
        public boolean configured() {
            return !baseUrl.isBlank() && !model.isBlank();
        }

        @AssertTrue(message = "kmi.llm.timeout must be positive")
        public boolean isTimeoutValid() {
            return timeout != null && !timeout.isZero() && !timeout.isNegative();
        }

        /**
         * A blank base URL means "LLM not configured" (allowed in auto/heuristic mode).
         * A non-blank value must be an absolute http(s) URL so misconfiguration fails at
         * startup instead of every review failing at runtime.
         */
        @AssertTrue(message = "kmi.llm.base-url must be blank or an absolute http(s) URL with a host")
        public boolean isBaseUrlValid() {
            if (baseUrl == null || baseUrl.isBlank()) {
                return true;
            }
            try {
                URI uri = new URI(baseUrl.trim());
                String scheme = uri.getScheme();
                return scheme != null
                        && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                        && uri.getHost() != null
                        && !uri.getHost().isBlank();
            } catch (URISyntaxException ex) {
                return false;
            }
        }
    }
}
