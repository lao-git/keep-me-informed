package io.github.laogit.keepmeinformed.article;

import io.github.laogit.keepmeinformed.domain.ReviewStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ArticleRepository extends JpaRepository<ArticleEntity, Long>, JpaSpecificationExecutor<ArticleEntity> {

    boolean existsByDedupeKey(String dedupeKey);

    List<ArticleEntity> findByDedupeKeyIn(Collection<String> dedupeKeys);

    @EntityGraph(attributePaths = "feed")
    List<ArticleEntity> findByReviewStatusIn(Collection<ReviewStatus> statuses);

    @EntityGraph(attributePaths = "feed")
    @Query("select a from ArticleEntity a order by a.id asc")
    List<ArticleEntity> findAllWithFeed();

    @EntityGraph(attributePaths = "feed")
    Optional<ArticleEntity> findWithFeedById(Long id);
}
