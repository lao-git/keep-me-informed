package io.github.laogit.keepmeinformed.ingestion;

import com.rometools.rome.feed.synd.SyndContent;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.feed.synd.SyndFeed;
import com.rometools.rome.feed.synd.SyndLink;
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SyndFeedInput;
import io.github.laogit.keepmeinformed.common.Texts;
import org.springframework.stereotype.Component;
import org.xml.sax.InputSource;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Parses RSS 2.0/1.0 and Atom documents with Rome.
 *
 * <p>DOCTYPE declarations are rejected outright, which blocks XXE file reads and
 * entity-expansion ("billion laughs") attacks. Entries without a non-blank plain-text
 * title or without a valid {@code http(s)} link are skipped; at most {@code maxItems}
 * valid entries are returned in feed order.</p>
 */
@Component
public class SyndFeedParser {

    /**
     * Parses a feed document.
     *
     * @param body     raw feed bytes
     * @param maxItems maximum number of valid entries to return
     * @return valid entries in feed order
     * @throws FeedFetchException when the document is empty or not a valid feed
     */
    public List<ParsedFeedItem> parse(byte[] body, int maxItems) {
        if (maxItems < 1) {
            throw new IllegalArgumentException("maxItems must be at least 1");
        }
        if (body == null || body.length == 0) {
            throw new FeedFetchException("Feed returned an empty response.");
        }
        SyndFeed feed = readFeed(body);
        List<SyndEntry> entries = feed.getEntries();
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<ParsedFeedItem> items = new ArrayList<>();
        for (SyndEntry entry : entries) {
            if (items.size() >= maxItems) {
                break;
            }
            ParsedFeedItem item = toItem(entry);
            if (item != null) {
                items.add(item);
            }
        }
        return List.copyOf(items);
    }

    private static SyndFeed readFeed(byte[] body) {
        try {
            SyndFeedInput input = new SyndFeedInput();
            // Reject every DOCTYPE so external entities (XXE) and entity expansion
            // (billion laughs) are never processed.
            input.setAllowDoctypes(false);
            return input.build(new InputSource(new ByteArrayInputStream(body)));
        } catch (FeedException | RuntimeException ex) {
            throw new FeedFetchException("Could not parse feed: " + FeedFetchException.conciseMessage(ex), ex);
        } catch (StackOverflowError ex) {
            // Pathologically deep nesting in untrusted XML must not abort the run.
            throw new FeedFetchException("Could not parse feed: markup is too deeply nested.", ex);
        }
    }

    private static ParsedFeedItem toItem(SyndEntry entry) {
        if (entry == null) {
            return null;
        }
        String title = HtmlText.toPlainText(rawTitle(entry));
        if (title == null) {
            return null;
        }
        String link = selectLink(entry);
        if (link == null) {
            return null;
        }
        String externalId = Texts.blankToNull(entry.getUri());
        String author = HtmlText.toPlainText(entry.getAuthor());
        String summary = extractSummary(entry);
        Instant publishedAt = extractPublishedAt(entry);
        return new ParsedFeedItem(title, link, externalId, author, summary, publishedAt);
    }

    private static String rawTitle(SyndEntry entry) {
        String title = entry.getTitle();
        if (title == null && entry.getTitleEx() != null) {
            title = entry.getTitleEx().getValue();
        }
        return title;
    }

    /**
     * Picks the article link: for Atom, an alternate (or untyped) link wins, then any
     * other valid link; for RSS, the item's link. Links that are not absolute http(s)
     * URLs with a host are rejected.
     */
    private static String selectLink(SyndEntry entry) {
        List<SyndLink> links = entry.getLinks();
        if (links != null && !links.isEmpty()) {
            String fallback = null;
            for (SyndLink link : links) {
                if (link == null) {
                    continue;
                }
                String href = link.getHref();
                if (href == null || href.isBlank()) {
                    continue;
                }
                String candidate = href.trim();
                if (DedupeKeyGenerator.normalizeArticleLink(candidate) == null) {
                    continue;
                }
                String rel = link.getRel();
                boolean alternate = rel == null || rel.isBlank() || "alternate".equalsIgnoreCase(rel.trim());
                if (alternate) {
                    return candidate;
                }
                if (fallback == null) {
                    fallback = candidate;
                }
            }
            if (fallback != null) {
                return fallback;
            }
        }
        String link = entry.getLink();
        if (link == null || link.isBlank()) {
            return null;
        }
        String candidate = link.trim();
        return DedupeKeyGenerator.normalizeArticleLink(candidate) == null ? null : candidate;
    }

    /**
     * Prefers the plain-text description/summary, then the first usable content block.
     */
    private static String extractSummary(SyndEntry entry) {
        SyndContent description = entry.getDescription();
        String summary = description == null ? null : HtmlText.toPlainText(description.getValue());
        if (summary != null) {
            return summary;
        }
        List<SyndContent> contents = entry.getContents();
        if (contents != null) {
            for (SyndContent content : contents) {
                if (content == null) {
                    continue;
                }
                String candidate = HtmlText.toPlainText(content.getValue());
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static Instant extractPublishedAt(SyndEntry entry) {
        Date published = entry.getPublishedDate();
        if (published == null) {
            published = entry.getUpdatedDate();
        }
        return published == null ? null : published.toInstant();
    }
}
