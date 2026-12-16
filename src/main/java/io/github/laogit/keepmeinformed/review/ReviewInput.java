package io.github.laogit.keepmeinformed.review;

import java.time.Instant;
import java.util.List;

/**
 * Everything a review engine needs to judge one article. It carries no JPA entities,
 * so engines can be tested without a database.
 */
public record ReviewInput(
        String title,
        String source,
        String url,
        String author,
        String excerpt,
        Instant publishedAt,
        List<String> interests
) {

    public ReviewInput {
        title = title == null ? "" : title.trim();
        source = source == null ? "" : source.trim();
        url = url == null ? "" : url.trim();
        author = author == null || author.isBlank() ? null : author.trim();
        excerpt = excerpt == null ? "" : excerpt.trim();
        interests = interests == null ? List.of() : List.copyOf(interests);
    }
}
