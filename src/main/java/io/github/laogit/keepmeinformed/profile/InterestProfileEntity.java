package io.github.laogit.keepmeinformed.profile;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import org.hibernate.annotations.BatchSize;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The single reader of this local app. The profile is a singleton row so relevance
 * always has one clear meaning.
 */
@Entity
@Table(name = "interest_profiles")
public class InterestProfileEntity {

    public static final long SINGLETON_ID = 1L;
    public static final int MAX_INTERESTS = 20;
    public static final int MIN_INTERESTS = 1;
    public static final int MAX_INTEREST_LENGTH = 60;

    @Id
    private Long id;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(nullable = false)
    private long revision;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "profile_interests", joinColumns = @JoinColumn(name = "profile_id"))
    @OrderColumn(name = "interest_order")
    @Column(name = "interest", nullable = false, length = 120)
    @BatchSize(size = 10)
    private List<String> interests = new ArrayList<>();

    protected InterestProfileEntity() {
        // for JPA
    }

    private InterestProfileEntity(Long id, List<String> interests, Instant now) {
        this.id = Objects.requireNonNull(id);
        this.updatedAt = Objects.requireNonNull(now);
        this.revision = 1L;
        replaceInterests(interests);
    }

    public static InterestProfileEntity create(List<String> interests, Instant now) {
        return new InterestProfileEntity(SINGLETON_ID, interests, now);
    }

    public void updateInterests(List<String> interests, Instant now) {
        replaceInterests(interests);
        this.updatedAt = Objects.requireNonNull(now);
        this.revision++;
    }

    private void replaceInterests(List<String> replacement) {
        Objects.requireNonNull(replacement, "interests");
        if (replacement.size() < MIN_INTERESTS || replacement.size() > MAX_INTERESTS) {
            throw new IllegalArgumentException("interests must contain between " + MIN_INTERESTS + " and " + MAX_INTERESTS + " entries");
        }
        this.interests.clear();
        this.interests.addAll(replacement);
    }

    public Long getId() {
        return id;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getRevision() {
        return revision;
    }

    public List<String> getInterests() {
        return List.copyOf(interests);
    }
}
