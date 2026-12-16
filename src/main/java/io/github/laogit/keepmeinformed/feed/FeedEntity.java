package io.github.laogit.keepmeinformed.feed;

import io.github.laogit.keepmeinformed.common.Texts;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "feeds")
public class FeedEntity {

    public static final int MAX_NAME_LENGTH = 120;
    public static final int MAX_URL_LENGTH = 1024;
    public static final int MAX_MESSAGE_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = MAX_NAME_LENGTH)
    private String name;

    @Column(nullable = false, unique = true, length = MAX_URL_LENGTH)
    private String url;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_fetched_at")
    private Instant lastFetchedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_fetch_status", length = 20)
    private FetchStatus lastFetchStatus;

    @Column(name = "last_fetch_message", length = MAX_MESSAGE_LENGTH)
    private String lastFetchMessage;

    protected FeedEntity() {
        // for JPA
    }

    private FeedEntity(String name, String url, Instant createdAt) {
        this.name = Objects.requireNonNull(name);
        this.url = Objects.requireNonNull(url);
        this.active = true;
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public static FeedEntity create(String name, String url, Instant createdAt) {
        return new FeedEntity(name, url, createdAt);
    }

    public void markFetchSuccess(Instant fetchedAt, String message) {
        this.lastFetchedAt = Objects.requireNonNull(fetchedAt);
        this.lastFetchStatus = FetchStatus.OK;
        this.lastFetchMessage = Texts.truncateNullable(message, MAX_MESSAGE_LENGTH);
    }

    public void markFetchError(Instant fetchedAt, String message) {
        this.lastFetchedAt = Objects.requireNonNull(fetchedAt);
        this.lastFetchStatus = FetchStatus.ERROR;
        this.lastFetchMessage = Texts.truncateNullable(message, MAX_MESSAGE_LENGTH);
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getUrl() {
        return url;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getLastFetchedAt() {
        return lastFetchedAt;
    }

    public FetchStatus getLastFetchStatus() {
        return lastFetchStatus;
    }

    public String getLastFetchMessage() {
        return lastFetchMessage;
    }
}
