package io.github.laogit.keepmeinformed.feed;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FeedRepository extends JpaRepository<FeedEntity, Long> {

    boolean existsByUrl(String url);

    List<FeedEntity> findByActiveTrueOrderByIdAsc();

    List<FeedEntity> findAllByOrderByIdAsc();
}
