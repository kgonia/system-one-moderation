package org.systemonemoderation;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.jboss.logmanager.ExtLogRecord;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.systemonemoderation.application.GuildConfigurationService;
import org.systemonemoderation.application.GuildExceptionService;
import org.systemonemoderation.application.InstanceConfig;
import org.systemonemoderation.application.InstanceConfig.BootstrapConfig;
import org.systemonemoderation.application.InstanceConfig.ContextBufferConfig;
import org.systemonemoderation.application.InstanceConfig.DecisionEngineConfig;
import org.systemonemoderation.application.InstanceConfig.DiscordConfig;
import org.systemonemoderation.application.InstanceConfig.MediaClassifierConfig;
import org.systemonemoderation.application.InstanceConfig.PurgeConfig;
import org.systemonemoderation.application.ModerationRuleService;
import org.systemonemoderation.application.ViolationPurgeScheduler;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.GuildExceptionRepository;
import org.systemonemoderation.domain.port.ModerationRuleRepository;
import org.systemonemoderation.domain.port.ViolationRecordRepository;
import org.systemonemoderation.testsupport.FakeDiscordModerationPort;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-009: Purge Expired Violation Records (real PostgreSQL via Dev Services + Flyway + jOOQ + Scheduler Service).
 */
@QuarkusTest
@Tag("UC-009")
@DisplayName("UC-009: Purge Expired Violation Records")
class UC009PurgeExpiredViolationRecordsTest {

    private static final long GUILD_A = 190_000_000_000_000_001L;
    private static final long GUILD_B = 190_000_000_000_000_002L;
    private static final long ADMIN_A = 290_000_000_000_000_001L;
    private static final long MOD_A = 290_000_000_000_000_010L;
    private static final long MOD_B = 290_000_000_000_000_020L;
    private static final long AUTHOR_SENSITIVE = 987_654_321_123_456L;

    private static final AtomicLong MSG_SEQ = new AtomicLong(790_000L);

    @Inject
    ViolationPurgeScheduler purgeScheduler;

    @Inject
    InstanceConfig injectedConfig;

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    GuildExceptionService exceptionService;

    @Inject
    ModerationRuleService ruleService;

    @Inject
    ViolationRecordRepository violationRecordRepository;

    @Inject
    GuildExceptionRepository exceptionRepository;

    @Inject
    ModerationRuleRepository ruleRepository;

    @Inject
    FakeDiscordModerationPort fakeDiscord;

    @Inject
    DSLContext dsl;

    private Logger purgeLogger;
    private CapturingLogHandler logHandler;

    @BeforeEach
    void setUp() {
        dsl.deleteFrom(DSL.table(DSL.name("guild_exception"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("violation_record"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("moderation_rule"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("exemption"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("blocked_domain"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("global_blocked_domain"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("escalation_step"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("guild"))).execute();

        fakeDiscord.reset();
        fakeDiscord.grantAdmin(GUILD_A, ADMIN_A);
        fakeDiscord.grantModerator(GUILD_A, MOD_A);
        fakeDiscord.grantModerator(GUILD_B, MOD_B);

        guildConfigService.getOrInitialize(GUILD_A);
        guildConfigService.getOrInitialize(GUILD_B);

        purgeLogger = Logger.getLogger(ViolationPurgeScheduler.class.getName());
        logHandler = new CapturingLogHandler();
        purgeLogger.addHandler(logHandler);
    }

    @AfterEach
    void tearDown() {
        if (purgeLogger != null && logHandler != null) {
            purgeLogger.removeHandler(logHandler);
        }
    }

    @Test
    @DisplayName("UC-009 Main Success Scenario, BR-001, FR-019, NFR-004, C-007: Purge expired Violation Records across all statuses and Guilds while preserving non-expired records and other Guild data")
    void purgeExpiredAcrossAllStatusesAndGuildsPreservingNonExpired() {
        ModerationRule keepRule = ruleService.addRule(GUILD_A, ADMIN_A, "keep_rule", "Must survive purge", null);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Expired records across all 4 statuses in GUILD_A + 1 in GUILD_B
        ViolationRecord expPending = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.PENDING_REVIEW, null, "expired pending", now.minusSeconds(10));
        ViolationRecord expEnforced = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.ENFORCED, ActionType.WARN, "expired enforced", now.minusMinutes(5));
        ViolationRecord expPardoned = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.PARDONED, null, "expired pardoned", now.minusHours(1));
        ViolationRecord expShadow = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.SHADOW_LOGGED, null, "expired shadow", now.minusDays(1));
        ViolationRecord expGuildB = seedViolation(GUILD_B, AUTHOR_SENSITIVE, ViolationStatus.ENFORCED, ActionType.DELETE, "expired guild b", now.minusSeconds(2));

        // Non-expired records in GUILD_A and GUILD_B
        ViolationRecord activeA = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.ENFORCED, ActionType.WARN, "active a", now.plusMinutes(5));
        ViolationRecord activeB = seedViolation(GUILD_B, AUTHOR_SENSITIVE, ViolationStatus.PENDING_REVIEW, null, "active b", now.plusDays(30));

        int purged = purgeScheduler.purgeExpiredRecords();
        assertEquals(5, purged);

        // Postconditions read back from PostgreSQL: all 5 expired deleted
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, expPending.id()).isEmpty());
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, expEnforced.id()).isEmpty());
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, expPardoned.id()).isEmpty());
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, expShadow.id()).isEmpty());
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_B, expGuildB.id()).isEmpty());

        // Non-expired records and other Guild data remain untouched
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, activeA.id()).isPresent());
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_B, activeB.id()).isPresent());
        assertTrue(ruleRepository.findByGuildAndId(GUILD_A, keepRule.id()).isPresent());
    }

    @Test
    @DisplayName("UC-009 BR-002, UC-007 BR-001: Detach linked Guild Exceptions before deleting expired Violation Records without detaching non-expired links")
    void detachAndPreserveGuildExceptionsBeforeDeletingExpiredViolations() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ViolationRecord expiredPardonA = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.PARDONED, null, "old pardon", now.minusMinutes(1));
        ViolationRecord activePardonB = seedViolation(GUILD_B, AUTHOR_SENSITIVE, ViolationStatus.PARDONED, null, "recent pardon", now.plusDays(20));

        GuildException excA = exceptionService.saveException(
                GUILD_A, MOD_A, "Acceptable local joke", "Community meme", expiredPardonA.id()
        );
        GuildException excB = exceptionService.saveException(
                GUILD_B, MOD_B, "Guild B allowed phrase", "Context", activePardonB.id()
        );

        int purged = purgeScheduler.purgeExpiredRecords();
        assertEquals(1, purged);

        // Expired Violation Record deleted; its Guild Exception survives with source link cleared
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, expiredPardonA.id()).isEmpty());
        GuildException survivedA = exceptionRepository.findByGuildAndId(GUILD_A, excA.id()).orElseThrow();
        assertNull(survivedA.sourceViolationRecordId());
        assertEquals("Acceptable local joke", survivedA.exampleText());
        assertEquals("Community meme", survivedA.rationale());

        // Non-expired Violation Record and its Guild Exception link remain intact
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_B, activePardonB.id()).isPresent());
        GuildException intactB = exceptionRepository.findByGuildAndId(GUILD_B, excB.id()).orElseThrow();
        assertEquals(activePardonB.id(), intactB.sourceViolationRecordId());
    }

    @Test
    @DisplayName("UC-009 BR-003: Default batch size is 500 and purge loops cleanly across bounded batches")
    void boundedBatchDeletionRespectsBatchSizeAndLoopsUntilComplete() {
        assertEquals(500, injectedConfig.purge().batchSize());

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        for (int i = 1; i <= 7; i++) {
            seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.ENFORCED, ActionType.WARN, "batch-" + i, now.minusMinutes(i));
        }
        ViolationRecord activeKeep = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.ENFORCED, ActionType.WARN, "keep", now.plusDays(10));

        // Verify repository enforces bounded batch size = 3 per call
        int firstBatch = violationRecordRepository.detachAndDeleteExpiredBatch(now, 3);
        assertEquals(3, firstBatch);

        // Verify scheduler with batchSize = 3 finishes the remaining 4 expired rows in two bounded batches (3 + 1)
        ViolationPurgeScheduler smallBatchScheduler = new ViolationPurgeScheduler(
                violationRecordRepository,
                configWithBatchSize(injectedConfig, 3)
        );
        int remainingPurged = smallBatchScheduler.purgeExpiredRecords();
        assertEquals(4, remainingPurged);

        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, activeKeep.id()).isPresent());
        assertEquals(0, smallBatchScheduler.purgeExpiredRecords());
    }

    @Test
    @DisplayName("UC-009 BR-004, C-007: Purge logs record only aggregate count and execution duration without message excerpts or user IDs")
    void privacyPreservingPurgeLogging() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String sensitiveExcerpt = "PRIVATE_SENSITIVE_MESSAGE_EXCERPT_991";
        seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.ENFORCED, ActionType.WARN, sensitiveExcerpt, now.minusMinutes(2));
        seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.SHADOW_LOGGED, null, sensitiveExcerpt, now.minusMinutes(3));

        int purged = purgeScheduler.purgeExpiredRecords();
        assertEquals(2, purged);

        assertTrue(
                logHandler.records().stream().anyMatch(r -> r.level().intValue() >= Level.INFO.intValue()
                        && r.message().contains("2")
                        && r.message().contains("ms")),
                "BR-004: Expected INFO log containing aggregate purged count and duration in ms, captured: " + logHandler.messages()
        );
        for (String msg : logHandler.messages()) {
            assertFalse(msg.contains(sensitiveExcerpt), "BR-004: Message excerpt leaked into purge logs");
            assertFalse(msg.contains(Long.toString(AUTHOR_SENSITIVE)), "BR-004: Discord user ID leaked into purge logs");
        }
    }

    @Test
    @DisplayName("UC-009 A1: No expired Violation Records completes cleanly with zero deletions and preserves non-expired records")
    void noExpiredViolationRecordsReturnsZeroCleanly() {
        // Empty table
        assertEquals(0, purgeScheduler.purgeExpiredRecords());

        // Only non-expired records present
        OffsetDateTime future = OffsetDateTime.now(ZoneOffset.UTC).plusDays(15);
        ViolationRecord active = seedViolation(GUILD_A, AUTHOR_SENSITIVE, ViolationStatus.PENDING_REVIEW, null, "still active", future);

        assertEquals(0, purgeScheduler.purgeExpiredRecords());
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, active.id()).isPresent());
    }

    private ViolationRecord seedViolation(
            long guildId,
            long authorUserId,
            ViolationStatus status,
            ActionType appliedAction,
            String excerpt,
            OffsetDateTime expiresAt
    ) {
        OffsetDateTime createdAt = expiresAt.minusDays(30);
        return violationRecordRepository.insert(new ViolationRecord(
                null,
                guildId,
                null,
                590_001L,
                MSG_SEQ.incrementAndGet(),
                authorUserId,
                excerpt,
                DetectionSource.DECISION_ENGINE,
                "spam_scam",
                new BigDecimal("0.9400"),
                ConfidenceZone.HIGH,
                status,
                appliedAction,
                null,
                status == ViolationStatus.PARDONED ? MOD_A : null,
                status == ViolationStatus.PARDONED ? createdAt.plusMinutes(1) : null,
                createdAt,
                expiresAt
        ));
    }

    private static InstanceConfig configWithBatchSize(InstanceConfig delegate, int customBatchSize) {
        PurgeConfig customPurge = new PurgeConfig() {
            @Override
            public String cron() {
                return delegate.purge().cron();
            }

            @Override
            public int batchSize() {
                return customBatchSize;
            }
        };
        return new InstanceConfig() {
            @Override
            public DiscordConfig discord() {
                return delegate.discord();
            }

            @Override
            public DecisionEngineConfig decisionEngine() {
                return delegate.decisionEngine();
            }

            @Override
            public MediaClassifierConfig mediaClassifier() {
                return delegate.mediaClassifier();
            }

            @Override
            public ContextBufferConfig contextBuffer() {
                return delegate.contextBuffer();
            }

            @Override
            public BootstrapConfig bootstrap() {
                return delegate.bootstrap();
            }

            @Override
            public PurgeConfig purge() {
                return customPurge;
            }
        };
    }

    private static final class CapturingLogHandler extends Handler {
        private final List<CapturedRecord> records = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            if (record == null) {
                return;
            }
            String formatted = (record instanceof ExtLogRecord ext)
                    ? ext.getFormattedMessage()
                    : String.valueOf(record.getMessage());
            records.add(new CapturedRecord(record.getLevel(), formatted == null ? "" : formatted));
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        List<CapturedRecord> records() {
            return List.copyOf(records);
        }

        List<String> messages() {
            return records.stream().map(CapturedRecord::message).toList();
        }

        private record CapturedRecord(Level level, String message) {
        }
    }
}
