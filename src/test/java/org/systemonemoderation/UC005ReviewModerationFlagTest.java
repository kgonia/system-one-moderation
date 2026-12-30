package org.systemonemoderation;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.systemonemoderation.application.GuildConfigurationService;
import org.systemonemoderation.application.ModerationReviewService;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.ViolationRecordRepository;
import org.systemonemoderation.testsupport.FakeDiscordModerationPort;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-005: Review Moderation Flag (real PostgreSQL via Dev Services + Flyway + jOOQ + Services).
 */
@QuarkusTest
@Tag("UC-005")
@DisplayName("UC-005: Review Moderation Flag")
class UC005ReviewModerationFlagTest {

    private static final long GUILD_A = 150_000_000_000_000_001L;
    private static final long GUILD_B = 150_000_000_000_000_002L;
    private static final long ADMIN_A = 250_000_000_000_000_001L;
    private static final long MODERATOR_A = 250_000_000_000_000_010L;
    private static final long MODERATOR_B = 250_000_000_000_000_020L;
    private static final long REGULAR_MEMBER = 250_000_000_000_000_099L;
    private static final long AUTHOR_1 = 350_000_000_000_000_001L;
    private static final long MOD_LOG_CHANNEL_A = 450_000_000_000_000_001L;
    private static final long CHAT_CHANNEL_A = 450_000_000_000_000_010L;

    private static final AtomicLong MSG_SEQ = new AtomicLong(750_000L);

    @Inject
    ModerationReviewService reviewService;

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    ViolationRecordRepository violationRecordRepository;

    @Inject
    FakeDiscordModerationPort fakeDiscord;

    @Inject
    DSLContext dsl;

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
        fakeDiscord.grantModerator(GUILD_A, MODERATOR_A);
        fakeDiscord.grantModerator(GUILD_B, MODERATOR_B);

        guildConfigService.getOrInitialize(GUILD_A);
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, MOD_LOG_CHANNEL_A, true, null, null, null, null, null, null, 30);
    }

    @Test
    @DisplayName("UC-005 Main Success Scenario, BR-001, BR-002, BR-003, BR-004, FR-011: Approve PendingReview flag records reviewer pair, enforces via UC-006, and updates Moderation Log")
    void approvePendingFlagEnforcesAndRecordsReviewerAuditPair() {
        long logMessageId = 950_001L;
        ViolationRecord pending = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, logMessageId);

        ViolationRecord result = reviewService.approveFlag(GUILD_A, MODERATOR_A, pending.id());

        assertEquals(ViolationStatus.ENFORCED, result.status());
        assertEquals(ActionType.WARN, result.appliedAction());
        assertEquals(MODERATOR_A, result.reviewedByUserId());
        assertNotNull(result.reviewedAt());

        // Postcondition: read back persisted state from PostgreSQL
        ViolationRecord persisted = violationRecordRepository.findByGuildAndId(GUILD_A, pending.id()).orElseThrow();
        assertEquals(ViolationStatus.ENFORCED, persisted.status());
        assertEquals(ActionType.WARN, persisted.appliedAction());
        assertEquals(MODERATOR_A, persisted.reviewedByUserId());
        assertNotNull(persisted.reviewedAt());
        assertEquals(1, violationRecordRepository.countActiveEnforced(GUILD_A, AUTHOR_1, OffsetDateTime.now(ZoneOffset.UTC)));

        // UC-006 executed & Moderation Log updated
        assertEquals(1, fakeDiscord.deletedMessages().size());
        assertEquals(1, fakeDiscord.directMessages().size());
        assertEquals(1, fakeDiscord.updatedLogs().size());
        assertEquals(logMessageId, fakeDiscord.updatedLogs().getFirst().moderationLogMessageId());
        assertEquals(ViolationStatus.ENFORCED, fakeDiscord.updatedLogs().getFirst().record().status());
        assertFalse(fakeDiscord.updatedLogs().getFirst().offerSaveExceptionButton());

        // BR-001: Guild Administrator also holds moderator review privileges
        ViolationRecord pending2 = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_002L);
        ViolationRecord adminApproved = reviewService.approveFlag(GUILD_A, ADMIN_A, pending2.id());
        assertEquals(ViolationStatus.ENFORCED, adminApproved.status());
        assertEquals(ActionType.TIMEOUT, adminApproved.appliedAction()); // 2nd active violation escalates to Timeout
        assertEquals(ADMIN_A, adminApproved.reviewedByUserId());
        assertNotNull(adminApproved.reviewedAt());
    }

    @Test
    @DisplayName("UC-005 A1, BR-001: Reject users without Guild Moderator privileges in the target Guild without altering record or executing enforcement")
    void rejectUnauthorizedReviewerWithoutAlteringRecord() {
        ViolationRecord pending = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_010L);

        assertThrows(SecurityException.class, () -> reviewService.approveFlag(GUILD_A, REGULAR_MEMBER, pending.id()));
        assertThrows(SecurityException.class, () -> reviewService.pardonViolation(GUILD_A, REGULAR_MEMBER, pending.id()));
        // Moderator from GUILD_B has no privileges in GUILD_A
        assertThrows(SecurityException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_B, pending.id()));
        assertThrows(SecurityException.class, () -> reviewService.pardonViolation(GUILD_A, MODERATOR_B, pending.id()));

        // Failure Postcondition: untouched
        ViolationRecord persisted = violationRecordRepository.findByGuildAndId(GUILD_A, pending.id()).orElseThrow();
        assertEquals(ViolationStatus.PENDING_REVIEW, persisted.status());
        assertNull(persisted.reviewedByUserId());
        assertNull(persisted.reviewedAt());
        assertTrue(fakeDiscord.deletedMessages().isEmpty());
        assertTrue(fakeDiscord.executedActions().isEmpty());
        assertTrue(fakeDiscord.updatedLogs().isEmpty());
    }

    @Test
    @DisplayName("UC-005 A2, BR-003, BR-004, FR-011: Pardon PendingReview and Enforced Timeout records lifts timeout (tolerating already-expired), updates log with Save Exception button, and removes from escalation count")
    void pardonPendingAndEnforcedTimeoutRecords() {
        // 1) Pardon PendingReview -> no timeout lift, Save Exception button offered
        ViolationRecord pending = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_020L);
        ViolationRecord pardonedPending = reviewService.pardonViolation(GUILD_A, MODERATOR_A, pending.id());

        assertEquals(ViolationStatus.PARDONED, pardonedPending.status());
        assertEquals(MODERATOR_A, pardonedPending.reviewedByUserId());
        assertNotNull(pardonedPending.reviewedAt());
        assertTrue(fakeDiscord.liftedTimeouts().isEmpty());
        assertEquals(1, fakeDiscord.updatedLogs().size());
        assertTrue(fakeDiscord.updatedLogs().getFirst().offerSaveExceptionButton());

        // 2) Pardon Enforced Timeout -> lifts timeout, excludes record from active escalation count
        ViolationRecord enforcedTimeout = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.ENFORCED, ActionType.TIMEOUT, 950_021L);
        assertEquals(1, violationRecordRepository.countActiveEnforced(GUILD_A, AUTHOR_1, OffsetDateTime.now(ZoneOffset.UTC)));

        ViolationRecord pardonedTimeout = reviewService.pardonViolation(GUILD_A, MODERATOR_A, enforcedTimeout.id());
        assertEquals(ViolationStatus.PARDONED, pardonedTimeout.status());
        assertEquals(1, fakeDiscord.liftedTimeouts().size());
        assertEquals(AUTHOR_1, fakeDiscord.liftedTimeouts().getFirst().userId());
        assertEquals(0, violationRecordRepository.countActiveEnforced(GUILD_A, AUTHOR_1, OffsetDateTime.now(ZoneOffset.UTC)));

        // 3) Pardon Enforced Timeout when timeout already expired / member left (liftTimeout returns false) -> still succeeds
        fakeDiscord.setLiftTimeoutResult(false);
        ViolationRecord expiredTimeout = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.ENFORCED, ActionType.TIMEOUT, 950_022L);
        ViolationRecord pardonedAnyway = reviewService.pardonViolation(GUILD_A, MODERATOR_A, expiredTimeout.id());
        assertEquals(ViolationStatus.PARDONED, pardonedAnyway.status());
        assertEquals(2, fakeDiscord.liftedTimeouts().size());
        assertEquals(3, fakeDiscord.updatedLogs().size());
        assertTrue(fakeDiscord.updatedLogs().get(2).offerSaveExceptionButton());
    }

    @Test
    @DisplayName("UC-005 A3, BR-002, BR-003, NFR-004: Reject ineligible statuses, purged records, and cross-Guild record access without altering persisted state")
    void rejectIneligibleStatusesPurgedAndCrossGuildRecords() {
        ViolationRecord enforced = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.ENFORCED, ActionType.WARN, 950_030L);
        ViolationRecord pardoned = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PARDONED, null, 950_031L);
        ViolationRecord shadow = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.SHADOW_LOGGED, null, 950_032L);
        ViolationRecord pendingInA = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_033L);

        // Disallowed Approve transitions
        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_A, enforced.id()));
        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_A, pardoned.id()));
        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_A, shadow.id()));
        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_A, 999_999L));

        // Disallowed Pardon transitions
        assertThrows(IllegalStateException.class, () -> reviewService.pardonViolation(GUILD_A, MODERATOR_A, pardoned.id()));
        assertThrows(IllegalStateException.class, () -> reviewService.pardonViolation(GUILD_A, MODERATOR_A, shadow.id()));
        assertThrows(IllegalStateException.class, () -> reviewService.pardonViolation(GUILD_A, MODERATOR_A, 999_999L));

        // BR-002 / NFR-004: Cross-Guild isolation — GUILD_B moderator cannot access GUILD_A record
        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_B, MODERATOR_B, pendingInA.id()));
        assertThrows(IllegalStateException.class, () -> reviewService.pardonViolation(GUILD_B, MODERATOR_B, pendingInA.id()));

        // Failure Postconditions: no state changed, no enforcement executed
        assertEquals(ViolationStatus.ENFORCED, violationRecordRepository.findByGuildAndId(GUILD_A, enforced.id()).orElseThrow().status());
        assertEquals(ViolationStatus.PARDONED, violationRecordRepository.findByGuildAndId(GUILD_A, pardoned.id()).orElseThrow().status());
        assertEquals(ViolationStatus.SHADOW_LOGGED, violationRecordRepository.findByGuildAndId(GUILD_A, shadow.id()).orElseThrow().status());
        assertEquals(ViolationStatus.PENDING_REVIEW, violationRecordRepository.findByGuildAndId(GUILD_A, pendingInA.id()).orElseThrow().status());
        assertTrue(fakeDiscord.deletedMessages().isEmpty());
        assertTrue(fakeDiscord.executedActions().isEmpty());
    }

    @Test
    @DisplayName("UC-005 A3 step 1, BR-003: Rejecting an already-reviewed Violation Record refreshes its Moderation Log status display when present")
    void ineligibleReviewRefreshesModerationLogDisplayWhenPresent() {
        long logMessageId = 950_039L;
        ViolationRecord alreadyPardoned = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PARDONED, null, logMessageId);

        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_A, alreadyPardoned.id()));
        assertEquals(
                1,
                fakeDiscord.updatedLogs().size(),
                "UC-005 A3 step 1 requires refreshing the Moderation Log status display when present for an already-reviewed record"
        );
        assertEquals(logMessageId, fakeDiscord.updatedLogs().getFirst().moderationLogMessageId());
    }

    @Test
    @DisplayName("UC-005 A4: Abort without altering Violation Record when Discord authorization lookup fails")
    void abortOnDiscordAuthorizationFailure() {
        ViolationRecord pending = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_040L);

        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord HTTP 429 rate limited"));
        assertThrows(IllegalStateException.class, () -> reviewService.approveFlag(GUILD_A, MODERATOR_A, pending.id()));

        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord Gateway timeout"));
        assertThrows(IllegalStateException.class, () -> reviewService.pardonViolation(GUILD_A, MODERATOR_A, pending.id()));

        ViolationRecord persisted = violationRecordRepository.findByGuildAndId(GUILD_A, pending.id()).orElseThrow();
        assertEquals(ViolationStatus.PENDING_REVIEW, persisted.status());
        assertNull(persisted.reviewedByUserId());
        assertNull(persisted.reviewedAt());
        assertTrue(fakeDiscord.deletedMessages().isEmpty());
    }

    @Test
    @DisplayName("UC-005 A5: Retain committed enforcement and review audit state without duplicating Enforcement Action when Moderation Log update fails")
    void retainCommittedStateWhenModerationLogUpdateFails() {
        fakeDiscord.setUpdateModerationLogResult(false);

        // 1) Approve succeeds in DB & enforces once despite Moderation Log update failure
        ViolationRecord pendingApprove = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_050L);
        ViolationRecord approved = reviewService.approveFlag(GUILD_A, MODERATOR_A, pendingApprove.id());

        assertEquals(ViolationStatus.ENFORCED, approved.status());
        assertEquals(MODERATOR_A, approved.reviewedByUserId());
        assertNotNull(approved.reviewedAt());
        assertEquals(1, fakeDiscord.deletedMessages().size());
        assertEquals(1, fakeDiscord.executedActions().size());
        assertEquals(ViolationStatus.ENFORCED, violationRecordRepository.findByGuildAndId(GUILD_A, pendingApprove.id()).orElseThrow().status());

        // 2) Pardon succeeds in DB despite Moderation Log update failure
        ViolationRecord pendingPardon = seedViolation(GUILD_A, AUTHOR_1, ViolationStatus.PENDING_REVIEW, null, 950_051L);
        ViolationRecord pardoned = reviewService.pardonViolation(GUILD_A, MODERATOR_A, pendingPardon.id());

        assertEquals(ViolationStatus.PARDONED, pardoned.status());
        assertEquals(MODERATOR_A, pardoned.reviewedByUserId());
        assertNotNull(pardoned.reviewedAt());
        assertEquals(ViolationStatus.PARDONED, violationRecordRepository.findByGuildAndId(GUILD_A, pendingPardon.id()).orElseThrow().status());
    }

    private ViolationRecord seedViolation(
            long guildId,
            long authorId,
            ViolationStatus status,
            ActionType appliedAction,
            Long moderationLogMessageId
    ) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return violationRecordRepository.insert(new ViolationRecord(
                null,
                guildId,
                null,
                CHAT_CHANNEL_A,
                MSG_SEQ.incrementAndGet(),
                authorId,
                "Borderline flagged message excerpt",
                DetectionSource.DECISION_ENGINE,
                "harassment",
                new BigDecimal("0.7200"),
                ConfidenceZone.UNCERTAIN,
                status,
                appliedAction,
                moderationLogMessageId,
                status == ViolationStatus.PARDONED ? MODERATOR_A : null,
                status == ViolationStatus.PARDONED ? now.minusMinutes(1) : null,
                now,
                now.plusDays(30)
        ));
    }
}
