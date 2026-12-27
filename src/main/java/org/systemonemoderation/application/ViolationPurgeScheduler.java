package org.systemonemoderation.application;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;
import org.systemonemoderation.domain.port.ViolationRecordRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * UC-009: Scheduled retention purge of expired Violation Records across all Guilds.
 */
@ApplicationScoped
public class ViolationPurgeScheduler {

    private static final Logger LOG = Logger.getLogger(ViolationPurgeScheduler.class);

    private final ViolationRecordRepository violationRecordRepository;
    private final InstanceConfig config;

    @Inject
    public ViolationPurgeScheduler(ViolationRecordRepository violationRecordRepository, InstanceConfig config) {
        this.violationRecordRepository = violationRecordRepository;
        this.config = config;
    }

    // UC-009 BR-001 / BR-002 / BR-003 / BR-004: Purge expired records in bounded batches with privacy-safe logging.
    @Scheduled(cron = "{som.purge.cron}")
    void runScheduledPurge() {
        purgeExpiredRecords();
    }

    public int purgeExpiredRecords() {
        long startNanos = System.nanoTime();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int batchSize = Math.max(1, config.purge().batchSize());
        int totalPurged = 0;

        while (true) {
            int deleted = violationRecordRepository.detachAndDeleteExpiredBatch(now, batchSize);
            totalPurged += deleted;
            if (deleted < batchSize) {
                break;
            }
        }

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        // UC-009 BR-004: Log aggregate purge count and duration only; never log message excerpts or user IDs.
        if (totalPurged > 0) {
            LOG.infof("Purged %d expired Violation Record(s) in %d ms", totalPurged, elapsedMs);
        }
        return totalPurged;
    }
}
