package org.systemonemoderation;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.systemonemoderation.application.EnforcementService;
import org.systemonemoderation.application.GuildConfigurationService;
import org.systemonemoderation.application.ModerationRuleService;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.ModerationRule;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-006: Apply Enforcement Action (real PostgreSQL via Dev Services + Flyway + jOOQ + Service).
 */
@QuarkusTest
@Tag("UC-006")
@DisplayName("UC-006: Apply Enforcement Action")
class UC006ApplyEnforcementActionTest {

    private static final long GUILD_A = 160_000_000_000_000_001L;
    private static final long GUILD_B = 160_000_000_000_000_002L;
    private static final long ADMIN_A = 260_000_000_000_000_001L;
    private static final long ADMIN_B = 260_000_000_000_000_002L;
    private static final long MEMBER_1 = 360_000_000_000_000_001L;
    private static final long MEMBER_2 = 360_000_000_000_000_002L;
    private static final long MOD_LOG_CHANNEL_A = 460_000_000_000_000_001L;
    private static final long CHAT_CHANNEL_A = 460_000_000_000_000_010L;

    private static final AtomicLong MSG_SEQ = new AtomicLong(760_000L);

    @Inject
    EnforcementService enforcementService;

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    ModerationRuleService ruleService;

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
        fakeDiscord.grantAdmin(GUILD_B, ADMIN_B);

        guildConfigService.getOrInitialize(GUILD_A);
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, MOD_LOG_CHANNEL_A, true, null, null, null, null, null, null, 30);
        guildConfigService.getOrInitialize(GUILD_B);
    }

    @Test
    @DisplayName("UC-006 Main Success Scenario, BR-001, BR-002, NFR-004: Count only non-expired Enforced records in the same Guild for the same member and escalate along default ladder")
    void activeWindowCountExcludesExpiredNonEnforcedAndOtherGuildRecords() {
        GuildConfig cfgA = guildConfigService.getOrInitialize(GUILD_A);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Records that MUST BE EXCLUDED from MEMBER_1's active count in GUILD_A:
        seedViolation(GUILD_A, MEMBER_1, ViolationStatus.ENFORCED, ActionType.WARN, null, "spam_scam", now.minusMinutes(1)); // expired
        seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PARDONED, null, null, "spam_scam", now.plusDays(10));
        seedViolation(GUILD_A, MEMBER_1, ViolationStatus.SHADOW_LOGGED, null, null, "spam_scam", now.plusDays(10));
        seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "spam_scam", now.plusDays(10));
        seedViolation(GUILD_A, MEMBER_2, ViolationStatus.ENFORCED, ActionType.WARN, null, "spam_scam", now.plusDays(10)); // different member
        seedViolation(GUILD_B, MEMBER_1, ViolationStatus.ENFORCED, ActionType.WARN, null, "spam_scam", now.plusDays(10)); // different guild
        seedViolation(GUILD_B, MEMBER_1, ViolationStatus.ENFORCED, ActionType.TIMEOUT, null, "spam_scam", now.plusDays(10)); // different guild

        // Exactly 1 active Enforced record for MEMBER_1 in GUILD_A
        seedViolation(GUILD_A, MEMBER_1, ViolationStatus.ENFORCED, ActionType.WARN, null, "spam_scam", now.plusDays(10));

        // Enforcing current pending violation makes active count = 2 -> default step 2 (10-minute Timeout + Delete + DM)
        ViolationRecord current = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "harassment", now.plusDays(30));
        ViolationRecord enforced = enforcementService.applyEnforcement(cfgA, current, false);

        assertEquals(ViolationStatus.ENFORCED, enforced.status());
        assertEquals(ActionType.TIMEOUT, enforced.appliedAction());
        assertNotNull(enforced.moderationLogMessageId());

        // Postcondition read back from PostgreSQL
        ViolationRecord persisted = violationRecordRepository.findByGuildAndId(GUILD_A, current.id()).orElseThrow();
        assertEquals(ViolationStatus.ENFORCED, persisted.status());
        assertEquals(ActionType.TIMEOUT, persisted.appliedAction());

        assertEquals(1, fakeDiscord.deletedMessages().size());
        assertEquals(1, fakeDiscord.executedActions().size());
        assertEquals(ActionType.TIMEOUT, fakeDiscord.executedActions().getFirst().step().actionType());
        assertEquals(10, fakeDiscord.executedActions().getFirst().step().timeoutDurationMinutes());
        assertEquals(1, fakeDiscord.directMessages().size());
        assertTrue(fakeDiscord.directMessages().getFirst().message().contains("Timeout for 10 minute(s)"));
        assertEquals(1, fakeDiscord.postedLogs().size());
        assertFalse(fakeDiscord.postedLogs().getFirst().includeApproveButton());
        assertTrue(fakeDiscord.postedLogs().getFirst().includePardonButton());
    }

    @Test
    @DisplayName("UC-006 BR-002, BR-003, BR-004, FR-012, FR-013: Select highest threshold <= active count, fallback to Warn+Delete when threshold 1 absent, and render deterministic rule/built-in templates")
    void escalationSelectionFallbackAndDeterministicTemplates() {
        // Clear default steps and configure sparse custom steps: threshold 2 -> Kick (no delete, no DM), threshold 4 -> Ban
        dsl.deleteFrom(DSL.table(DSL.name("escalation_step")))
                .where(DSL.field(DSL.name("guild_id"), Long.class).eq(GUILD_A))
                .execute();
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 2, ActionType.KICK, false, null, false);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 4, ActionType.BAN, true, null, true);

        ModerationRule customRule = ruleService.addRule(
                GUILD_A, ADMIN_A, "no_ads", "No unsolicited advertising", "Custom static rule notice: no ads allowed."
        );
        GuildConfig cfgA = guildConfigService.getOrInitialize(GUILD_A);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Count = 1 (no threshold 1 configured) -> BR-002 fallback: Warn + Delete + deterministic custom rule template
        ViolationRecord v1 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, customRule.id(), "no_ads", now.plusDays(30));
        ViolationRecord e1 = enforcementService.applyEnforcement(cfgA, v1, false);
        assertEquals(ActionType.WARN, e1.appliedAction());
        assertEquals(1, fakeDiscord.deletedMessages().size());
        assertEquals(1, fakeDiscord.directMessages().size());
        assertEquals("Custom static rule notice: no ads allowed.", fakeDiscord.directMessages().getFirst().message());

        // Count = 2 -> threshold 2 (Kick, deleteMessage=false, notifyMember=false)
        ViolationRecord v2 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "spam_scam", now.plusDays(30));
        ViolationRecord e2 = enforcementService.applyEnforcement(cfgA, v2, false);
        assertEquals(ActionType.KICK, e2.appliedAction());
        assertEquals(1, fakeDiscord.deletedMessages().size()); // unchanged: deleteMessage=false
        assertEquals(1, fakeDiscord.directMessages().size());  // unchanged: notifyMember=false

        // Count = 3 -> highest threshold <= 3 is still threshold 2 (Kick)
        ViolationRecord v3 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "spam_scam", now.plusDays(30));
        ViolationRecord e3 = enforcementService.applyEnforcement(cfgA, v3, false);
        assertEquals(ActionType.KICK, e3.appliedAction());

        // Count = 4 -> threshold 4 (Ban, deleteMessage=true, notifyMember=true, built-in deterministic template)
        ViolationRecord v4 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "nsfw", now.plusDays(30));
        ViolationRecord e4 = enforcementService.applyEnforcement(cfgA, v4, false);
        assertEquals(ActionType.BAN, e4.appliedAction());
        assertEquals(2, fakeDiscord.deletedMessages().size());
        assertEquals(2, fakeDiscord.directMessages().size());
        assertTrue(fakeDiscord.directMessages().get(1).message().contains("media safety policy"));
        assertTrue(fakeDiscord.directMessages().get(1).message().contains("Banned from the server"));
    }

    @Test
    @DisplayName("UC-006 A1: Escalation step ManualReview deletes message when configured, posts Moderation Log escalation notice, and skips member penalty/DM")
    void manualReviewEscalationDeletesMessageAndPostsNoticeWithoutMemberAction() {
        GuildConfig cfgA = guildConfigService.getOrInitialize(GUILD_A);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Seed 3 active Enforced records so the 4th hits default step 4 (ManualReview + deleteMessage=true)
        for (int i = 0; i < 3; i++) {
            seedViolation(GUILD_A, MEMBER_1, ViolationStatus.ENFORCED, ActionType.WARN, null, "harassment", now.plusDays(30));
        }

        ViolationRecord v4 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "harassment", now.plusDays(30));
        ViolationRecord enforced = enforcementService.applyEnforcement(cfgA, v4, false);

        assertEquals(ViolationStatus.ENFORCED, enforced.status());
        assertEquals(ActionType.MANUAL_REVIEW, enforced.appliedAction());
        assertEquals(1, fakeDiscord.deletedMessages().size());
        assertTrue(fakeDiscord.executedActions().isEmpty());
        assertTrue(fakeDiscord.directMessages().isEmpty());
        assertEquals(1, fakeDiscord.postedLogs().size());
        assertNotNull(fakeDiscord.postedLogs().getFirst().note());
        assertTrue(fakeDiscord.postedLogs().getFirst().note().toLowerCase().contains("manual"));
    }

    @Test
    @DisplayName("UC-006 A2: Direct messages disabled does not fail enforcement and records undelivered notification note in Moderation Log")
    void directMessagesDisabledStillEnforcesAndRecordsDeliveryNote() {
        GuildConfig cfgA = guildConfigService.getOrInitialize(GUILD_A);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        fakeDiscord.setSendDirectMessageResult(false);

        ViolationRecord v1 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "spam_scam", now.plusDays(30));
        ViolationRecord enforced = enforcementService.applyEnforcement(cfgA, v1, false);

        // Failure Postcondition: failed DM never leaves Enforcement Action unrecorded
        assertEquals(ViolationStatus.ENFORCED, enforced.status());
        assertEquals(ActionType.WARN, enforced.appliedAction());
        assertEquals(ViolationStatus.ENFORCED, violationRecordRepository.findByGuildAndId(GUILD_A, v1.id()).orElseThrow().status());
        assertEquals(1, fakeDiscord.deletedMessages().size());
        assertEquals(1, fakeDiscord.directMessages().size());
        assertEquals(1, fakeDiscord.postedLogs().size());
        assertNotNull(fakeDiscord.postedLogs().getFirst().note());
        assertTrue(fakeDiscord.postedLogs().getFirst().note().toLowerCase().contains("direct messages disabled"));
    }

    @Test
    @DisplayName("UC-006 A3 (member action failure): Missing Discord permissions or absent member escalates appliedAction to ManualReview and alerts Moderation Log")
    void memberActionFailureEscalatesToManualReviewAndPostsAlert() {
        GuildConfig cfgA = guildConfigService.getOrInitialize(GUILD_A);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // 1 prior active violation -> 2nd attempts Timeout, which fails due to missing role hierarchy permissions
        seedViolation(GUILD_A, MEMBER_1, ViolationStatus.ENFORCED, ActionType.WARN, null, "harassment", now.plusDays(30));
        fakeDiscord.setExecuteMemberActionResult(false);

        ViolationRecord v2 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "harassment", now.plusDays(30));
        ViolationRecord enforced = enforcementService.applyEnforcement(cfgA, v2, false);

        assertEquals(ViolationStatus.ENFORCED, enforced.status());
        assertEquals(ActionType.MANUAL_REVIEW, enforced.appliedAction());
        assertEquals(ActionType.MANUAL_REVIEW, violationRecordRepository.findByGuildAndId(GUILD_A, v2.id()).orElseThrow().appliedAction());
        assertEquals(1, fakeDiscord.postedLogs().size());
        assertNotNull(fakeDiscord.postedLogs().getFirst().note());
        assertTrue(fakeDiscord.postedLogs().getFirst().note().contains("ManualReview"));
    }

    @Test
    @DisplayName("UC-006 A3 (message deletion failure): Discord rejecting message deletion records appliedAction as ManualReview and posts Moderation Log alert")
    void messageDeletionFailureEscalatesToManualReview() {
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 1, ActionType.DELETE, true, null, false);
        GuildConfig cfgA = guildConfigService.getOrInitialize(GUILD_A);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        fakeDiscord.setDeleteMessageResult(false);

        ViolationRecord v1 = seedViolation(GUILD_A, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "spam_scam", now.plusDays(30));
        ViolationRecord enforced = enforcementService.applyEnforcement(cfgA, v1, false);

        assertEquals(ViolationStatus.ENFORCED, enforced.status());
        assertEquals(
                ActionType.MANUAL_REVIEW,
                enforced.appliedAction(),
                "UC-006 A3 requires recording appliedAction=ManualReview when Discord rejects message deletion"
        );
        assertEquals(1, fakeDiscord.postedLogs().size());
        assertNotNull(fakeDiscord.postedLogs().getFirst().note());
    }

    @Test
    @DisplayName("UC-006 UC-002 BR-013: Unconfigured Moderation Log channel still executes and persists Enforcement Action without log post")
    void unconfiguredModerationLogStillPersistsEnforcement() {
        GuildConfig cfgB = guildConfigService.getOrInitialize(GUILD_B);
        assertNull(cfgB.moderationLogChannelId());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        ViolationRecord v1 = seedViolation(GUILD_B, MEMBER_1, ViolationStatus.PENDING_REVIEW, null, null, "spam_scam", now.plusDays(30));
        ViolationRecord enforced = enforcementService.applyEnforcement(cfgB, v1, false);

        assertEquals(ViolationStatus.ENFORCED, enforced.status());
        assertEquals(ActionType.WARN, enforced.appliedAction());
        assertNull(enforced.moderationLogMessageId());
        assertTrue(fakeDiscord.postedLogs().isEmpty());
        assertEquals(1, fakeDiscord.deletedMessages().size());
    }

    private ViolationRecord seedViolation(
            long guildId,
            long authorId,
            ViolationStatus status,
            ActionType appliedAction,
            Long moderationRuleId,
            String category,
            OffsetDateTime expiresAt
    ) {
        OffsetDateTime createdAt = expiresAt.minusDays(30);
        return violationRecordRepository.insert(new ViolationRecord(
                null,
                guildId,
                moderationRuleId,
                CHAT_CHANNEL_A,
                MSG_SEQ.incrementAndGet(),
                authorId,
                "Flagged message excerpt",
                DetectionSource.DECISION_ENGINE,
                category,
                new BigDecimal("0.9500"),
                ConfidenceZone.HIGH,
                status,
                appliedAction,
                null,
                null,
                null,
                createdAt,
                expiresAt
        ));
    }
}
