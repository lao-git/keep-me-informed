package io.github.laogit.keepmeinformed.ingestion;

import io.github.laogit.keepmeinformed.common.Texts;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Builds the stable dedupe key stored on every article.
 *
 * <p>The identity preference is:</p>
 * <ol>
 *   <li>the normalized article link, when the link is a valid {@code http(s)} URL;</li>
 *   <li>otherwise the feed URL plus the entry's external id (RSS {@code guid} or Atom
 *       {@code id});</li>
 *   <li>otherwise the feed URL plus the plain-text title and published time.</li>
 * </ol>
 *
 * <p>Every key is the lowercase hex SHA-256 of that identity string (64 characters).
 * Fallback identities join their parts with a newline so different part boundaries
 * cannot collide.</p>
 */
public final class DedupeKeyGenerator {

    private static final Set<String> TRACKING_PARAMETERS = Set.of(
            "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
            "mc_cid", "mc_eid", "igshid", "_hsenc", "_hsmi", "mkt_tok");

    private DedupeKeyGenerator() {
    }

    /**
     * Computes the dedupe key for one parsed entry of the given feed.
     */
    public static String generate(String feedUrl, ParsedFeedItem item) {
        Objects.requireNonNull(feedUrl, "feedUrl");
        Objects.requireNonNull(item, "item");
        String normalizedLink = normalizeArticleLink(item.url());
        if (normalizedLink != null) {
            return sha256Hex(normalizedLink);
        }
        String normalizedFeedUrl = feedUrl.trim();
        String externalId = Texts.blankToNull(item.externalId());
        if (externalId != null) {
            return sha256Hex(normalizedFeedUrl + "\n" + externalId);
        }
        String title = item.title() == null ? "" : item.title().trim();
        String published = item.publishedAt() == null ? "" : item.publishedAt().toString();
        return sha256Hex(normalizedFeedUrl + "\n" + title + "\n" + published);
    }

    /**
     * Normalizes an article link for dedupe comparison: trims it, strips the fragment,
     * lowercases the scheme and host, removes default ports and drops common tracking
     * parameters (all {@code utm_*} plus click ids such as {@code fbclid} and
     * {@code gclid}).
     *
     * @return the normalized link, or {@code null} when the input is not a valid
     *         {@code http(s)} URL with a host
     */
    public static String normalizeArticleLink(String rawLink) {
        if (rawLink == null) {
            return null;
        }
        String trimmed = rawLink.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            return null;
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return null;
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return null;
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return null;
        }
        host = host.toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65_535)) {
            return null;
        }
        if ((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443)) {
            port = -1;
        }
        StringBuilder normalized = new StringBuilder();
        normalized.append(scheme).append("://");
        String userInfo = uri.getRawUserInfo();
        if (userInfo != null && !userInfo.isEmpty()) {
            normalized.append(userInfo).append('@');
        }
        normalized.append(host);
        if (port != -1) {
            normalized.append(':').append(port);
        }
        String rawPath = uri.getRawPath();
        if (rawPath != null) {
            normalized.append(rawPath);
        }
        String query = filterQuery(uri.getRawQuery());
        if (query != null && !query.isEmpty()) {
            normalized.append('?').append(query);
        }
        return normalized.toString();
    }

    /**
     * Returns the lowercase hex SHA-256 digest of the UTF-8 encoded value (64 chars).
     */
    public static String sha256Hex(String value) {
        Objects.requireNonNull(value, "value");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available in this JVM", ex);
        }
    }

    private static String filterQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return rawQuery;
        }
        List<String> kept = new ArrayList<>();
        for (String part : rawQuery.split("&", -1)) {
            if (part.isEmpty()) {
                continue;
            }
            int equals = part.indexOf('=');
            String name = (equals < 0 ? part : part.substring(0, equals)).toLowerCase(Locale.ROOT);
            if (name.startsWith("utm_") || TRACKING_PARAMETERS.contains(name)) {
                continue;
            }
            kept.add(part);
        }
        return String.join("&", kept);
    }
}
