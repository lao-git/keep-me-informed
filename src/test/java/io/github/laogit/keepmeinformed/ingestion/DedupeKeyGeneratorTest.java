package io.github.laogit.keepmeinformed.ingestion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class DedupeKeyGeneratorTest {

    private static final String FEED_URL = "https://example.com/feed.xml";
    private static final Instant PUBLISHED = Instant.parse("2024-01-01T10:00:00Z");

    @Test
    void sha256HexMatchesKnownVectors() {
        assertThat(DedupeKeyGenerator.sha256Hex(""))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(DedupeKeyGenerator.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void hashesTheNormalizedLinkWhenPresent() {
        ParsedFeedItem item = item("  HTTPS://Example.COM:443/story/1?utm_source=rss&id=7#top  ",
                "guid-1", "Title", PUBLISHED);

        String key = DedupeKeyGenerator.generate(FEED_URL, item);

        assertThat(key).isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/story/1?id=7"));
        assertThat(key).matches("[0-9a-f]{64}");
    }

    @Test
    void sameNormalizedLinkProducesTheSameKey() {
        String expected = DedupeKeyGenerator.sha256Hex("https://example.com/story/1?id=7");
        String[] variants = {
                "https://example.com/story/1?id=7",
                "  https://EXAMPLE.com:443/story/1?id=7&utm_source=newsletter#comments  ",
                "HTTPS://example.com/story/1?fbclid=abc&id=7&gclid=xyz&utm_medium=email",
                "https://example.com/story/1?id=7&utm_campaign=launch&utm_term=ai&utm_content=body"
        };
        for (String variant : variants) {
            assertThat(DedupeKeyGenerator.generate(FEED_URL, item(variant, "guid-1", "Title", PUBLISHED)))
                    .as("variant %s", variant)
                    .isEqualTo(expected);
        }
    }

    @Test
    void differentLinksProduceDifferentKeys() {
        String first = DedupeKeyGenerator.generate(FEED_URL, item("https://example.com/story/1", null, "Title", PUBLISHED));
        String second = DedupeKeyGenerator.generate(FEED_URL, item("https://example.com/story/2", null, "Title", PUBLISHED));
        String secure = DedupeKeyGenerator.generate(FEED_URL, item("https://example.com/story/1", null, "Title", PUBLISHED));
        String insecure = DedupeKeyGenerator.generate(FEED_URL, item("http://example.com/story/1", null, "Title", PUBLISHED));

        assertThat(first).isNotEqualTo(second).isNotEqualTo(insecure);
        assertThat(first).isEqualTo(secure);
    }

    @Test
    void linkTakesPrecedenceOverExternalIdAndTitle() {
        ParsedFeedItem item = item("https://example.com/story/1", "guid-1", "Title", PUBLISHED);

        String key = DedupeKeyGenerator.generate(FEED_URL, item);

        assertThat(key).isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/story/1"));
        assertThat(key).isNotEqualTo(DedupeKeyGenerator.sha256Hex(FEED_URL + "\n" + "guid-1"));
    }

    @Test
    void fallsBackToFeedUrlAndExternalIdWhenLinkIsNotHttp() {
        String expected = DedupeKeyGenerator.sha256Hex("https://example.com/feed.xml\nguid-99");
        String[] badLinks = {"/relative/story", "javascript:alert(1)", "", null};

        for (String badLink : badLinks) {
            ParsedFeedItem item = item(badLink, "  guid-99  ", "Title", PUBLISHED);
            assertThat(DedupeKeyGenerator.generate("  https://example.com/feed.xml  ", item))
                    .as("link %s", badLink)
                    .isEqualTo(expected);
        }
    }

    @Test
    void externalIdFallbackDependsOnTheFeed() {
        ParsedFeedItem item = item("/relative", "guid-99", "Title", PUBLISHED);

        String firstFeed = DedupeKeyGenerator.generate("https://example.com/feed-a.xml", item);
        String secondFeed = DedupeKeyGenerator.generate("https://example.com/feed-b.xml", item);

        assertThat(firstFeed).isNotEqualTo(secondFeed);
        assertThat(firstFeed).isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/feed-a.xml\nguid-99"));
    }

    @Test
    void fallsBackToFeedUrlTitleAndPublishedWhenExternalIdIsMissing() {
        ParsedFeedItem item = item(null, null, "  Some title  ", PUBLISHED);

        String key = DedupeKeyGenerator.generate(FEED_URL, item);

        assertThat(key).isEqualTo(DedupeKeyGenerator.sha256Hex(
                "https://example.com/feed.xml\nSome title\n2024-01-01T10:00:00Z"));
    }

    @Test
    void titleFallbackHandlesBlankExternalIdAndMissingPublishedTime() {
        ParsedFeedItem item = item("/relative", "   ", "Title", null);

        String key = DedupeKeyGenerator.generate(FEED_URL, item);

        assertThat(key).isEqualTo(DedupeKeyGenerator.sha256Hex("https://example.com/feed.xml\nTitle\n"));
    }

    @Test
    void titleFallbackChangesWithTitleOrPublishedTime() {
        ParsedFeedItem original = item(null, null, "Title", PUBLISHED);
        ParsedFeedItem otherTitle = item(null, null, "Other title", PUBLISHED);
        ParsedFeedItem otherTime = item(null, null, "Title", PUBLISHED.plusSeconds(1));

        String base = DedupeKeyGenerator.generate(FEED_URL, original);
        assertThat(base)
                .isNotEqualTo(DedupeKeyGenerator.generate(FEED_URL, otherTitle))
                .isNotEqualTo(DedupeKeyGenerator.generate(FEED_URL, otherTime));
    }

    @Test
    void generateIsDeterministic() {
        ParsedFeedItem item = item("https://example.com/story/1?utm_source=a", "guid-1", "Title", PUBLISHED);

        String first = DedupeKeyGenerator.generate(FEED_URL, item);
        String second = DedupeKeyGenerator.generate(FEED_URL, item);

        assertThat(first).isEqualTo(second).matches("[0-9a-f]{64}");
    }

    @Test
    void normalizesSchemeHostPortFragmentAndTrackingParameters() {
        assertThat(DedupeKeyGenerator.normalizeArticleLink(
                "  HTTPS://Example.COM:443/Path/To?utm_source=newsletter&id=7&fbclid=abc&gclid=xyz&utm_medium=email#section  "))
                .isEqualTo("https://example.com/Path/To?id=7");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("HTTP://EXAMPLE.com:80/story?a=1&b=2"))
                .isEqualTo("http://example.com/story?a=1&b=2");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("https://example.com/story?utm_source=a&UTM_MEDIUM=b&FBCLID=c"))
                .isEqualTo("https://example.com/story");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("https://example.com/story?utm=keep&ref=keep&id=1"))
                .isEqualTo("https://example.com/story?utm=keep&ref=keep&id=1");
    }

    @Test
    void keepsNonDefaultPortsAndEmptyPaths() {
        assertThat(DedupeKeyGenerator.normalizeArticleLink("http://example.com:8080/story"))
                .isEqualTo("http://example.com:8080/story");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("https://example.com:80/story"))
                .isEqualTo("https://example.com:80/story");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("http://example.com:443/story"))
                .isEqualTo("http://example.com:443/story");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("https://example.com")).isEqualTo("https://example.com");
        assertThat(DedupeKeyGenerator.normalizeArticleLink("https://example.com/")).isEqualTo("https://example.com/");
    }

    @Test
    void dropsAllCommonClickIds() {
        assertThat(DedupeKeyGenerator.normalizeArticleLink(
                "https://example.com/story?fbclid=1&gclid=2&dclid=3&msclkid=4&mc_cid=5&mc_eid=6&igshid=7&yclid=8&id=keep"))
                .isEqualTo("https://example.com/story?id=keep");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            "ftp://example.com/feed",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "mailto:someone@example.com",
            "//example.com/story",
            "/relative/story",
            "not a url",
            "http://",
            "https:///path",
            "http://exa mple.com/story",
            "http://example.com:70000/story",
            "http://example.com:0/story"
    })
    void rejectsLinksThatAreNotHttpUrlsWithAHost(String raw) {
        assertThat(DedupeKeyGenerator.normalizeArticleLink(raw)).isNull();
    }

    private static ParsedFeedItem item(String url, String externalId, String title, Instant publishedAt) {
        return new ParsedFeedItem(title, url, externalId, null, null, publishedAt);
    }
}
