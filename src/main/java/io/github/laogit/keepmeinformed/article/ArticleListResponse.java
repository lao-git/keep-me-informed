package io.github.laogit.keepmeinformed.article;

import java.util.List;

public record ArticleListResponse(
        List<ArticleResponse> items,
        long total,
        int page,
        int limit,
        boolean hasMore
) {

    public ArticleListResponse {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
