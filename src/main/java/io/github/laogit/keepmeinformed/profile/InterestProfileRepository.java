package io.github.laogit.keepmeinformed.profile;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface InterestProfileRepository extends JpaRepository<InterestProfileEntity, Long> {

    @EntityGraph(attributePaths = "interests")
    Optional<InterestProfileEntity> findWithInterestsById(Long id);
}
