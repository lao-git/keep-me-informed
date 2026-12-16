package io.github.laogit.keepmeinformed.article;

import io.github.laogit.keepmeinformed.domain.Category;
import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.web.error.ApiException;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Read side of the reviewed feed: filtering, sorting and pagination.
 */
@Service
public class ArticleService {

    public static final int MAX_PAGE_SIZE = 100;
    public static final int DEFAULT_PAGE_SIZE = 30;
    private static final int MAX_FILTER_LENGTH = 100;

    private final ArticleRepository articleRepository;

    public ArticleService(ArticleRepository articleRepository) {
        this.articleRepository = articleRepository;
    }

    @Transactional(readOnly = true)
    public ArticleListResponse list(String categoryRaw, String subjectRaw, String queryRaw, String sortRaw, int page, int limit) {
        if (page < 0) {
            throw ApiException.badRequest("invalid_pagination", "page must be 0 or greater.");
        }
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw ApiException.badRequest("invalid_pagination", "limit must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        Category category = parseCategory(categoryRaw);
        String subject = normalizeFilter(subjectRaw, "subject");
        String query = normalizeFilter(queryRaw, "q");
        Sort sort = parseSort(sortRaw);

        Specification<ArticleEntity> specification = buildSpecification(category, subject, query);
        Pageable pageable = PageRequest.of(page, limit, sort);
        Page<ArticleEntity> result = articleRepository.findAll(specification, pageable);
        List<ArticleResponse> items = result.getContent().stream()
                .map(ArticleResponse::from)
                .toList();
        return new ArticleListResponse(items, result.getTotalElements(), page, limit, result.hasNext());
    }

    @Transactional(readOnly = true)
    public ArticleResponse get(long id) {
        ArticleEntity article = articleRepository.findById(id)
                .filter(entity -> entity.getReviewStatus() == ReviewStatus.REVIEWED)
                .orElseThrow(() -> ApiException.notFound("article_not_found", "No reviewed article with id " + id + " was found."));
        return ArticleResponse.from(article);
    }

    private static Category parseCategory(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return Category.parse(raw).orElseThrow(() -> ApiException.badRequest(
                "invalid_category",
                "Unknown category '" + raw.trim() + "'. Allowed: " + Arrays.stream(Category.values()).map(Enum::name).collect(Collectors.joining(", ")) + "."));
    }

    private static String normalizeFilter(String raw, String parameter) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_FILTER_LENGTH) {
            throw ApiException.badRequest("invalid_parameter", "Parameter '" + parameter + "' must be at most " + MAX_FILTER_LENGTH + " characters.");
        }
        return trimmed;
    }

    private static Sort parseSort(String raw) {
        String value = raw == null || raw.isBlank() ? "priority" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "priority" -> Sort.by(
                    Sort.Order.desc("priorityScore"),
                    Sort.Order.desc("publishedAt").nullsLast(),
                    Sort.Order.desc("id"));
            case "relevance" -> Sort.by(
                    Sort.Order.desc("relevanceScore"),
                    Sort.Order.desc("priorityScore"),
                    Sort.Order.desc("id"));
            case "impact" -> Sort.by(
                    Sort.Order.desc("impactScore"),
                    Sort.Order.desc("priorityScore"),
                    Sort.Order.desc("id"));
            case "newest" -> Sort.by(
                    Sort.Order.desc("publishedAt").nullsLast(),
                    Sort.Order.desc("id"));
            default -> throw ApiException.badRequest("invalid_sort", "Unknown sort '" + raw.trim() + "'. Allowed: priority, relevance, impact, newest.");
        };
    }

    private static Specification<ArticleEntity> buildSpecification(Category category, String subject, String query) {
        String subjectLower = subject == null ? null : subject.toLowerCase(Locale.ROOT);
        String likePattern = query == null ? null : "%" + escapeLike(query.toLowerCase(Locale.ROOT)) + "%";
        return (root, criteriaQuery, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("reviewStatus"), ReviewStatus.REVIEWED));
            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }
            if (subjectLower != null) {
                predicates.add(subjectExists(root, criteriaQuery, cb, subjectLower, false));
            }
            if (likePattern != null) {
                Join<ArticleEntity, FeedEntity> feed = root.join("feed", JoinType.INNER);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.<String>get("title")), likePattern, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.<String>get("summary"), "")), likePattern, '\\'),
                        cb.like(cb.lower(feed.<String>get("name")), likePattern, '\\'),
                        cb.like(cb.lower(cb.coalesce(root.<String>get("reviewSummary"), "")), likePattern, '\\'),
                        subjectExists(root, criteriaQuery, cb, likePattern, true)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Builds an EXISTS subquery over the element collection so joins never duplicate
     * article rows (which keeps pagination and counts accurate).
     */
    private static Predicate subjectExists(Root<ArticleEntity> root,
                                           jakarta.persistence.criteria.CriteriaQuery<?> criteriaQuery,
                                           jakarta.persistence.criteria.CriteriaBuilder cb,
                                           String value,
                                           boolean like) {
        Subquery<Long> subquery = criteriaQuery.subquery(Long.class);
        Root<ArticleEntity> subRoot = subquery.from(ArticleEntity.class);
        Join<ArticleEntity, String> subjectJoin = subRoot.join("subjects");
        Predicate valuePredicate = like
                ? cb.like(cb.lower(subjectJoin), value, '\\')
                : cb.equal(cb.lower(subjectJoin), value);
        subquery.select(subRoot.<Long>get("id")).where(cb.equal(subRoot.get("id"), root.get("id")), valuePredicate);
        return cb.exists(subquery);
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
