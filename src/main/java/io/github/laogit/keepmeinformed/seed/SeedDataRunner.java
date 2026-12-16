package io.github.laogit.keepmeinformed.seed;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import io.github.laogit.keepmeinformed.feed.FeedEntity;
import io.github.laogit.keepmeinformed.feed.FeedRepository;
import io.github.laogit.keepmeinformed.profile.InterestProfileEntity;
import io.github.laogit.keepmeinformed.profile.InterestProfileRepository;
import io.github.laogit.keepmeinformed.profile.ProfileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Seeds the first-run profile and default feeds from configuration. A marker row in
 * {@code app_meta} makes seeding a one-time event, so feeds the reader deletes on
 * purpose are not recreated on the next restart.
 */
@Component
@Order(0)
public class SeedDataRunner implements ApplicationRunner, Ordered {

    private static final Logger log = LoggerFactory.getLogger(SeedDataRunner.class);
    private static final String SEED_MARKER = "seed_v1";

    private final JdbcClient jdbcClient;
    private final InterestProfileRepository profileRepository;
    private final FeedRepository feedRepository;
    private final KmiProperties properties;
    private final Clock clock;

    public SeedDataRunner(JdbcClient jdbcClient, InterestProfileRepository profileRepository,
                          FeedRepository feedRepository, KmiProperties properties, Clock clock) {
        this.jdbcClient = jdbcClient;
        this.profileRepository = profileRepository;
        this.feedRepository = feedRepository;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        long seeded = jdbcClient.sql("select count(*) from app_meta where meta_key = :key")
                .param("key", SEED_MARKER)
                .query(Long.class)
                .single();
        if (seeded > 0) {
            return;
        }

        Instant now = clock.instant();
        int seededFeeds = 0;
        if (profileRepository.count() == 0) {
            List<String> interests = ProfileService.normalizeInterests(properties.profile().interests());
            profileRepository.save(InterestProfileEntity.create(interests, now));
        }
        for (KmiProperties.Ingestion.Feed configured : properties.ingestion().feeds()) {
            String url = configured.url().trim();
            if (!feedRepository.existsByUrl(url)) {
                feedRepository.save(FeedEntity.create(configured.name().trim(), url, now));
                seededFeeds++;
            }
        }
        jdbcClient.sql("insert into app_meta (meta_key, meta_value) values (:key, :value)")
                .param("key", SEED_MARKER)
                .param("value", now.toString())
                .update();
        log.info("seed_complete profileSeeded={} feedsSeeded={}", profileRepository.count() > 0, seededFeeds);
    }

    @Override
    public int getOrder() {
        return 0;
    }
}
