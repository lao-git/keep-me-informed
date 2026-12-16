package io.github.laogit.keepmeinformed.pipeline;

import io.github.laogit.keepmeinformed.config.KmiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Registers the periodic refresh. Scheduling is programmatic so the configured
 * {@link java.time.Duration} values can be used directly and disabled in tests.
 */
@Component
@Order(20)
public class IngestionScheduler implements ApplicationRunner, Ordered {

    private static final Logger log = LoggerFactory.getLogger(IngestionScheduler.class);

    private final NewsPipelineService pipelineService;
    private final KmiProperties properties;
    private final TaskScheduler taskScheduler;

    public IngestionScheduler(NewsPipelineService pipelineService, KmiProperties properties, TaskScheduler taskScheduler) {
        this.pipelineService = pipelineService;
        this.properties = properties;
        // Resolve the scheduler eagerly so the app fails fast when scheduling is enabled
        // but no TaskScheduler bean exists.
        this.taskScheduler = taskScheduler;
    }

    @Override
    public void run(ApplicationArguments args) {
        KmiProperties.Ingestion ingestion = properties.ingestion();
        if (!ingestion.schedulingEnabled()) {
            log.info("ingestion_scheduler_disabled");
            return;
        }
        Instant firstRun = Instant.now().plus(ingestion.initialDelay());
        taskScheduler.scheduleWithFixedDelay(this::poll, firstRun, ingestion.pollInterval());
        log.info("ingestion_scheduler_started initialDelay={} pollInterval={}", ingestion.initialDelay(), ingestion.pollInterval());
    }

    private void poll() {
        try {
            pipelineService.runIfIdle().ifPresentOrElse(
                    report -> log.info("scheduled_refresh_complete newArticles={} reviewed={}",
                            report.ingestion().newArticles(), report.review().reviewed()),
                    () -> log.info("scheduled_refresh_skipped reason=busy"));
        } catch (RuntimeException ex) {
            log.error("scheduled_refresh_failed", ex);
        }
    }

    @Override
    public int getOrder() {
        return 20;
    }
}
