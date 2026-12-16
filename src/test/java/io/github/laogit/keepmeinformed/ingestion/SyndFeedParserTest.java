package io.github.laogit.keepmeinformed.ingestion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SyndFeedParserTest {

    private static final String RSS_FIXTURE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"
                 xmlns:content="http://purl.org/rss/1.0/modules/content/"
                 xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>Example News</title>
                <link>https://example.com/</link>
                <description>Example feed</description>
                <item>
                  <title>AI &amp; &lt;b&gt;Policy&lt;/b&gt;: what's next?</title>
                  <link>https://example.com/story/ai-policy?utm_source=rss&amp;utm_medium=feed#top</link>
                  <guid isPermaLink="false">story-ai-1</guid>
                  <dc:creator>Jane Doe</dc:creator>
                  <pubDate>Mon, 01 Jan 2024 10:00:00 GMT</pubDate>
                  <description><![CDATA[<p>Summary &amp; <b>bold</b> <em>text</em>.</p>]]></description>
                </item>
                <item>
                  <title>Second &amp;mdash; story</title>
                  <link>https://example.com/story/second</link>
                  <guid>https://example.com/story/second</guid>
                  <pubDate>Tue, 02 Jan 2024 11:30:00 GMT</pubDate>
                  <description></description>
                  <content:encoded><![CDATA[<div>Full <strong>content</strong> only</div>]]></content:encoded>
                </item>
                <item>
                  <title>Missing link</title>
                  <description>No link here</description>
                </item>
                <item>
                  <title>   </title>
                  <link>https://example.com/story/blank-title</link>
                </item>
                <item>
                  <title>Script link</title>
                  <link>javascript:alert(1)</link>
                </item>
                <item>
                  <title>Relative link</title>
                  <link>/story/relative</link>
                </item>
              </channel>
            </rss>
            """;

    private static final String ATOM_FIXTURE = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Example</title>
              <id>urn:uuid:feed-1</id>
              <updated>2024-02-01T00:00:00Z</updated>
              <entry>
                <title>Atom &lt;em&gt;Story&lt;/em&gt; &amp;amp; more</title>
                <id>urn:uuid:entry-1</id>
                <link rel="self" href="https://example.com/atom/self/1"/>
                <link rel="alternate" type="text/html" href="https://example.com/atom/story-1#section"/>
                <published>2024-01-15T08:30:00Z</published>
                <updated>2024-01-16T09:00:00Z</updated>
                <author>
                  <name>Alice Example</name>
                  <email>alice@example.com</email>
                </author>
                <summary type="html">&lt;p&gt;Short &amp;amp; sweet &amp;mdash; summary&lt;/p&gt;</summary>
                <content type="html">&lt;p&gt;Full content ignored because summary exists&lt;/p&gt;</content>
              </entry>
              <entry>
                <title>Updated only</title>
                <id>urn:uuid:entry-2</id>
                <link href="https://example.com/atom/story-2"/>
                <updated>2024-01-17T12:00:00Z</updated>
                <author>
                  <name>Bob</name>
                </author>
                <content type="html">&lt;p&gt;Content &lt;strong&gt;fallback&lt;/strong&gt;&lt;/p&gt;</content>
              </entry>
              <entry>
                <title>No link entry</title>
                <id>urn:uuid:entry-3</id>
                <updated>2024-01-18T12:00:00Z</updated>
                <summary>No link</summary>
              </entry>
            </feed>
            """;

    private final SyndFeedParser parser = new SyndFeedParser();

    @Test
    void parsesRss20EntriesInFeedOrder() {
        List<ParsedFeedItem> items = parse(RSS_FIXTURE, 25);

        assertThat(items).hasSize(2);
        ParsedFeedItem first = items.get(0);
        assertThat(first.title()).isEqualTo("AI & Policy: what's next?");
        assertThat(first.url()).isEqualTo("https://example.com/story/ai-policy?utm_source=rss&utm_medium=feed#top");
        assertThat(first.externalId()).isEqualTo("story-ai-1");
        assertThat(first.author()).isEqualTo("Jane Doe");
        assertThat(first.summary()).isEqualTo("Summary & bold text.");
        assertThat(first.publishedAt()).isEqualTo(Instant.parse("2024-01-01T10:00:00Z"));

        ParsedFeedItem second = items.get(1);
        assertThat(second.title()).isEqualTo("Second \u2014 story");
        assertThat(second.url()).isEqualTo("https://example.com/story/second");
        assertThat(second.externalId()).isEqualTo("https://example.com/story/second");
        assertThat(second.author()).isNull();
        assertThat(second.summary()).isEqualTo("Full content only");
        assertThat(second.publishedAt()).isEqualTo(Instant.parse("2024-01-02T11:30:00Z"));
    }

    @Test
    void parsesAtomEntriesWithAlternateLinkAuthorAndSummaryFallback() {
        List<ParsedFeedItem> items = parse(ATOM_FIXTURE, 25);

        assertThat(items).hasSize(2);
        ParsedFeedItem first = items.get(0);
        assertThat(first.title()).isEqualTo("Atom Story & more");
        assertThat(first.url()).isEqualTo("https://example.com/atom/story-1#section");
        assertThat(first.externalId()).isEqualTo("urn:uuid:entry-1");
        assertThat(first.author()).isEqualTo("Alice Example");
        assertThat(first.summary()).isEqualTo("Short & sweet \u2014 summary");
        assertThat(first.publishedAt()).isEqualTo(Instant.parse("2024-01-15T08:30:00Z"));

        ParsedFeedItem second = items.get(1);
        assertThat(second.title()).isEqualTo("Updated only");
        assertThat(second.url()).isEqualTo("https://example.com/atom/story-2");
        assertThat(second.externalId()).isEqualTo("urn:uuid:entry-2");
        assertThat(second.author()).isEqualTo("Bob");
        assertThat(second.summary()).isEqualTo("Content fallback");
        assertThat(second.publishedAt()).isEqualTo(Instant.parse("2024-01-17T12:00:00Z"));
    }

    @Test
    void stripsHtmlAndDecodesEntitiesInTitlesAndSummaries() {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0">
                  <channel>
                    <title>Entities</title>
                    <link>https://example.com/</link>
                    <description>d</description>
                    <item>
                      <title>Fish&amp;nbsp;&amp;amp;chips &amp;mdash; &lt;b&gt;best&lt;/b&gt;</title>
                      <link>https://example.com/entities</link>
                      <description><![CDATA[Price &#8212; &euro;5 &nbsp; <i>deal</i>]]></description>
                    </item>
                  </channel>
                </rss>
                """;

        List<ParsedFeedItem> items = parse(xml, 25);

        assertThat(items).hasSize(1);
        assertThat(items.get(0).title()).isEqualTo("Fish &chips \u2014 best");
        assertThat(items.get(0).summary()).isEqualTo("Price \u2014 \u20AC5 deal");
    }

    @Test
    void acceptsNonAlternateAtomLinkWhenNoAlternateExists() {
        String xml = """
                <?xml version="1.0" encoding="utf-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <title>Self links</title>
                  <id>urn:uuid:feed</id>
                  <updated>2024-01-01T00:00:00Z</updated>
                  <entry>
                    <title>Self only</title>
                    <id>urn:uuid:self</id>
                    <link rel="self" href="https://example.com/entry/self"/>
                    <updated>2024-01-02T03:04:05Z</updated>
                  </entry>
                </feed>
                """;

        List<ParsedFeedItem> items = parse(xml, 25);

        assertThat(items).hasSize(1);
        assertThat(items.get(0).url()).isEqualTo("https://example.com/entry/self");
        assertThat(items.get(0).publishedAt()).isEqualTo(Instant.parse("2024-01-02T03:04:05Z"));
    }

    @Test
    void keepsEntriesWithoutOptionalFields() {
        String xml = """
                <?xml version="1.0"?>
                <rss version="2.0"><channel><title>T</title><link>https://example.com</link><description>d</description>
                  <item><title>Bare</title><link>https://example.com/bare</link></item>
                </channel></rss>
                """;

        List<ParsedFeedItem> items = parse(xml, 25);

        assertThat(items).hasSize(1);
        ParsedFeedItem item = items.get(0);
        assertThat(item.title()).isEqualTo("Bare");
        assertThat(item.url()).isEqualTo("https://example.com/bare");
        // Rome falls back to the item link when an RSS item has no guid.
        assertThat(item.externalId()).isEqualTo("https://example.com/bare");
        assertThat(item.author()).isNull();
        assertThat(item.summary()).isNull();
        assertThat(item.publishedAt()).isNull();
    }

    @Test
    void skipsEntriesWithMissingOrInvalidLinksAndBlankTitles() {
        String xml = """
                <?xml version="1.0"?>
                <rss version="2.0"><channel><title>T</title><link>https://example.com</link><description>d</description>
                  <item><title>No link</title><description>d</description></item>
                  <item><title>Script link</title><link>javascript:alert(1)</link></item>
                  <item><title>Relative link</title><link>/relative</link></item>
                  <item><title>Mailto link</title><link>mailto:someone@example.com</link></item>
                  <item><title>   </title><link>https://example.com/blank-title</link></item>
                  <item><title>&lt;b&gt; &lt;/b&gt;</title><link>https://example.com/markup-title</link></item>
                  <item><title>&amp;nbsp;</title><link>https://example.com/nbsp-title</link></item>
                  <item><link>https://example.com/missing-title</link><description>d</description></item>
                  <item><title>Good one</title><link>https://example.com/good-1</link></item>
                  <item><title>Good two</title><link>https://example.com/good-2</link></item>
                </channel></rss>
                """;

        List<ParsedFeedItem> items = parse(xml, 25);

        assertThat(items).extracting(ParsedFeedItem::title).containsExactly("Good one", "Good two");
        assertThat(items).extracting(ParsedFeedItem::url)
                .containsExactly("https://example.com/good-1", "https://example.com/good-2");
    }

    @Test
    void capsItemsAtMaxInFeedOrder() {
        List<ParsedFeedItem> items = parse(rssWithItems(30), 25);

        assertThat(items).hasSize(25);
        assertThat(items.get(0).title()).isEqualTo("Story 1");
        assertThat(items.get(0).url()).isEqualTo("https://example.com/story/1");
        assertThat(items.get(24).title()).isEqualTo("Story 25");
        assertThat(items).extracting(ParsedFeedItem::title)
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 25)
                        .mapToObj(index -> "Story " + index)
                        .toList());
    }

    @Test
    void invalidEntriesDoNotConsumeItemQuota() {
        String xml = "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>T</title>"
                + "<link>https://example.com</link><description>d</description>"
                + "<item><title>Invalid</title></item>"
                + "<item><title> </title><link>https://example.com/blank</link></item>"
                + "<item><title>Story 1</title><link>https://example.com/story/1</link></item>"
                + "<item><title>Story 2</title><link>https://example.com/story/2</link></item>"
                + "<item><title>Story 3</title><link>https://example.com/story/3</link></item>"
                + "<item><title>Story 4</title><link>https://example.com/story/4</link></item>"
                + "</channel></rss>";

        List<ParsedFeedItem> items = parse(xml, 3);

        assertThat(items).extracting(ParsedFeedItem::title).containsExactly("Story 1", "Story 2", "Story 3");
    }

    @Test
    void returnsEmptyListForFeedWithoutItems() {
        String xml = """
                <?xml version="1.0"?>
                <rss version="2.0"><channel><title>Empty</title><link>https://example.com</link><description>d</description>
                </channel></rss>
                """;

        assertThat(parse(xml, 25)).isEmpty();
    }

    @Test
    void rejectsDoctypeWithExternalEntityWithoutReadingFiles(@TempDir Path tempDir) throws IOException {
        Path secret = tempDir.resolve("secret.txt");
        Files.writeString(secret, "TOP-SECRET-FILE-CONTENT", StandardCharsets.UTF_8);
        String xml = """
                <?xml version="1.0"?>
                <!DOCTYPE rss [<!ENTITY xxe SYSTEM "%s">]>
                <rss version="2.0"><channel><title>X</title><link>https://example.com</link><description>d</description>
                  <item><title>&xxe;</title><link>https://example.com/leak</link><description>&xxe;</description></item>
                </channel></rss>
                """.formatted(secret.toUri().toASCIIString());

        assertThatThrownBy(() -> parser.parse(xml.getBytes(StandardCharsets.UTF_8), 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageStartingWith("Could not parse feed:")
                .hasMessageContaining("DOCTYPE")
                .hasMessageNotContaining("TOP-SECRET-FILE-CONTENT");
    }

    @Test
    void rejectsExternalDtdWithoutRequestingIt() {
        try (LocalFeedServer server = new LocalFeedServer()) {
            server.route("/evil.dtd", 200, "<!ENTITY xxe SYSTEM \"file:///etc/passwd\">");
            String xml = """
                    <?xml version="1.0"?>
                    <!DOCTYPE rss SYSTEM "%s">
                    <rss version="2.0"><channel><title>X</title><link>https://example.com</link><description>d</description>
                      <item><title>&xxe;</title><link>https://example.com/leak</link></item>
                    </channel></rss>
                    """.formatted(server.url("/evil.dtd"));

            assertThatThrownBy(() -> parser.parse(xml.getBytes(StandardCharsets.UTF_8), 25))
                    .isInstanceOf(FeedFetchException.class)
                    .hasMessageContaining("DOCTYPE");
            assertThat(server.requests()).isEmpty();
        }
    }

    @Test
    void rejectsBillionLaughsDoctype() {
        String xml = """
                <?xml version="1.0"?>
                <!DOCTYPE lolz [
                  <!ENTITY lol "lol">
                  <!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
                  <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
                ]>
                <rss version="2.0"><channel><title>X</title><link>https://example.com</link><description>d</description>
                  <item><title>&lol3;</title><link>https://example.com/leak</link><description>&lol3;</description></item>
                </channel></rss>
                """;

        assertThatThrownBy(() -> parser.parse(xml.getBytes(StandardCharsets.UTF_8), 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageContaining("DOCTYPE")
                .hasMessageNotContaining("lollol");
    }

    @Test
    void reportsClearErrorForMalformedXml() {
        String xml = "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><item><title>Broken";

        assertThatThrownBy(() -> parser.parse(xml.getBytes(StandardCharsets.UTF_8), 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageStartingWith("Could not parse feed:")
                .hasMessageNotContaining("\n")
                .satisfies(error -> assertThat(error.getMessage().length()).isLessThanOrEqualTo(300));
    }

    @Test
    void reportsClearErrorForNonFeedDocument() {
        byte[] html = "<html><body>Not a feed</body></html>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> parser.parse(html, 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageStartingWith("Could not parse feed:");
    }

    @Test
    void rejectsUndefinedEntity() {
        String xml = """
                <?xml version="1.0"?>
                <rss version="2.0"><channel><title>T</title><link>https://example.com</link><description>d</description>
                  <item><title>Fish&nbsp;Chips</title><link>https://example.com/x</link></item>
                </channel></rss>
                """;

        assertThatThrownBy(() -> parser.parse(xml.getBytes(StandardCharsets.UTF_8), 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageStartingWith("Could not parse feed:");
    }

    @Test
    void rejectsEmptyOrMissingBody() {
        assertThatThrownBy(() -> parser.parse(new byte[0], 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessage("Feed returned an empty response.");
        assertThatThrownBy(() -> parser.parse(null, 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessage("Feed returned an empty response.");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidMaxItems(int maxItems) {
        assertThatThrownBy(() -> parser.parse(RSS_FIXTURE.getBytes(StandardCharsets.UTF_8), maxItems))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toleratesInvalidUtf8BytesByReportingAParseError() {
        byte[] garbage = {(byte) 0xFF, (byte) 0xFE, 0x00, 0x01, 0x02};

        assertThatThrownBy(() -> parser.parse(garbage, 25))
                .isInstanceOf(FeedFetchException.class)
                .hasMessageStartingWith("Could not parse feed:");
    }

    private List<ParsedFeedItem> parse(String xml, int maxItems) {
        return parser.parse(xml.getBytes(StandardCharsets.UTF_8), maxItems);
    }

    private static String rssWithItems(int count) {
        StringBuilder xml = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0"><channel><title>T</title><link>https://example.com</link><description>d</description>
                """);
        for (int index = 1; index <= count; index++) {
            xml.append("<item><title>Story ").append(index).append("</title>")
                    .append("<link>https://example.com/story/").append(index).append("</link></item>");
        }
        xml.append("</channel></rss>");
        return xml.toString();
    }
}
