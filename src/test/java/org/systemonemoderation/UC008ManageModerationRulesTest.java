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
import org.systemonemoderation.application.MessageModerationService;
import org.systemonemoderation.application.ModerationRuleService;
import org.systemonemoderation.application.ModerationRuleService.RuleSummary;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.ModerationRuleRepository;
import org.systemonemoderation.domain.port.ViolationRecordRepository;
import org.systemonemoderation.testsupport.FakeDecisionEnginePort;
import org.systemonemoderation.testsupport.FakeDiscordModerationPort;
import org.systemonemoderation.testsupport.FakeMediaClassifierPort;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-008: Manage Moderation Rules (real PostgreSQL via Dev Services + Flyway + jOOQ + Services).
 */
@QuarkusTest
@Tag("UC-008")
@DisplayName("UC-008: Manage Moderation Rules")
class UC008ManageModerationRulesTest {

    private static final long GUILD_A = 180_000_000_000_000_001L;
    private static final long GUILD_B = 180_000_000_000_000_002L;
    private static final long ADMIN_A = 280_000_000_000_000_001L;
    private static final long ADMIN_B = 280_000_000_000_000_002L;
    private static final long MOD_ONLY_A = 280_000_000_000_000_050L;
    private static final long REGULAR_MEMBER = 280_000_000_000_000_099L;

    private static final AtomicLong MSG_SEQ = new AtomicLong(780_000L);
    private static final AtomicLong MEMBER_SEQ = new AtomicLong(380_000_000_000_000_000L);

    @Inject
    ModerationRuleService ruleService;

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    MessageModerationService moderationService;

    @Inject
    ModerationRuleRepository ruleRepository;

    @Inject
    ViolationRecordRepository violationRecordRepository;

    @Inject
    FakeDiscordModerationPort fakeDiscord;

    @Inject
    FakeDecisionEnginePort fakeDecisionEngine;

    @Inject
    FakeMediaClassifierPort fakeMediaClassifier;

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
        fakeDecisionEngine.reset();
        fakeMediaClassifier.reset();

        fakeDiscord.grantAdmin(GUILD_A, ADMIN_A);
        fakeDiscord.grantAdmin(GUILD_B, ADMIN_B);
        fakeDiscord.grantModerator(GUILD_A, MOD_ONLY_A);

        guildConfigService.getOrInitialize(GUILD_A);
        guildConfigService.getOrInitialize(GUILD_B);
    }

    @Test
    @DisplayName("UC-008 Main Success Scenario, A2, BR-001, FR-015, NFR-004: Add normalized enabled rules, list budget usage, and supply only enabled Guild rules to Decision Engine")
    void addListAndSupplyEnabledRulesIsolatedPerGuild() {
        // A2: Empty list initially
        RuleSummary empty = ruleService.listRules(GUILD_A, ADMIN_A);
        assertTrue(empty.rules().isEmpty());
        assertEquals(0, empty.enabledCount());
        assertEquals(0, empty.enabledCharCount());

        ModerationRule ruleA = ruleService.addRule(
                GUILD_A, ADMIN_A, "  No-Crypto_2026  ", "  No unsolicited crypto promotions  ", "Crypto ads are forbidden."
        );
        // Same code allowed in GUILD_B independently (NFR-004 / BR-001)
        ModerationRule ruleB = ruleService.addRule(
                GUILD_B, ADMIN_B, "no-crypto_2026", "Guild B crypto rule", null
        );

        // Postcondition read back from PostgreSQL
        ModerationRule persistedA = ruleRepository.findByGuildAndCode(GUILD_A, "no-crypto_2026").orElseThrow();
        assertEquals(ruleA.id(), persistedA.id());
        assertEquals("no-crypto_2026", persistedA.code());
        assertEquals("No unsolicited crypto promotions", persistedA.description());
        assertEquals("Crypto ads are forbidden.", persistedA.notificationTemplate());
        assertTrue(persistedA.enabled());
        assertNotNull(persistedA.createdAt());
        assertFalse(persistedA.updatedAt().isBefore(persistedA.createdAt()));
        assertNull(ruleB.notificationTemplate());

        // A2: List shows exact enabled counts and char usage isolated to GUILD_A
        RuleSummary listedA = ruleService.listRules(GUILD_A, ADMIN_A);
        assertEquals(1, listedA.rules().size());
        assertEquals(1, listedA.enabledCount());
        assertEquals("No unsolicited crypto promotions".length(), listedA.enabledCharCount());

        // Postcondition: Decision Engine receives only the respective Guild's enabled rules
        fakeDecisionEngine.willReturn(FakeDecisionEnginePort.cleanEvaluation());
        moderationService.moderate(textMessage(GUILD_A, 580_001L, MEMBER_SEQ.incrementAndGet(), "Test message A"));
        moderationService.moderate(textMessage(GUILD_B, 580_002L, MEMBER_SEQ.incrementAndGet(), "Test message B"));

        assertEquals(2, fakeDecisionEngine.calls().size());
        assertEquals(List.of(ruleA.id()), fakeDecisionEngine.calls().get(0).enabledRules().stream().map(ModerationRule::id).toList());
        assertEquals(List.of(ruleB.id()), fakeDecisionEngine.calls().get(1).enabledRules().stream().map(ModerationRule::id).toList());
    }

    @Test
    @DisplayName("UC-008 A1, UC-001 BR-001: Reject non-admin and moderator-only users without modifying stored rules")
    void rejectUnauthorizedUsers() {
        ruleService.addRule(GUILD_A, ADMIN_A, "existing_rule", "Existing rule description", null);

        for (long unauthorized : List.of(REGULAR_MEMBER, MOD_ONLY_A, ADMIN_B)) {
            assertThrows(SecurityException.class,
                    () -> ruleService.addRule(GUILD_A, unauthorized, "new_rule", "desc", null));
            assertThrows(SecurityException.class,
                    () -> ruleService.listRules(GUILD_A, unauthorized));
            assertThrows(SecurityException.class,
                    () -> ruleService.updateRule(GUILD_A, unauthorized, "existing_rule", "changed", null, false));
            assertThrows(SecurityException.class,
                    () -> ruleService.removeRule(GUILD_A, unauthorized, "existing_rule"));
        }

        assertEquals(1, ruleRepository.findByGuildId(GUILD_A).size());
        assertTrue(ruleRepository.findByGuildAndCode(GUILD_A, "existing_rule").orElseThrow().enabled());
    }

    @Test
    @DisplayName("UC-008 A3, A7, BR-002, BR-003: Update and toggle Moderation Rules while enforcing active budget on enable and excluding disabled rules from caps and AI")
    void updateToggleAndActiveBudgetBehavior() {
        ModerationRule r1 = ruleService.addRule(GUILD_A, ADMIN_A, "rule_1", "a".repeat(500), "Initial template");
        ModerationRule updated = ruleService.updateRule(GUILD_A, ADMIN_A, "RULE_1", "b".repeat(500), "   ", false);

        assertEquals("b".repeat(500), updated.description());
        assertNull(updated.notificationTemplate());
        assertFalse(updated.enabled());
        assertFalse(updated.updatedAt().isBefore(r1.createdAt()));

        // Disabled rule does not count toward active count/chars and is excluded from Decision Engine
        RuleSummary summaryDisabled = ruleService.listRules(GUILD_A, ADMIN_A);
        assertEquals(1, summaryDisabled.rules().size());
        assertEquals(0, summaryDisabled.enabledCount());
        assertEquals(0, summaryDisabled.enabledCharCount());

        fakeDecisionEngine.willReturn(FakeDecisionEnginePort.cleanEvaluation());
        moderationService.moderate(textMessage(GUILD_A, 580_010L, MEMBER_SEQ.incrementAndGet(), "Hello"));
        assertTrue(fakeDecisionEngine.calls().getFirst().enabledRules().isEmpty());

        // Fill active char budget to 2,500 (5 × 500 chars) while rule_1 remains disabled -> allowed!
        for (int i = 2; i <= 6; i++) {
            ruleService.addRule(GUILD_A, ADMIN_A, "rule_" + i, "c".repeat(500), null);
        }
        assertEquals(5, ruleService.listRules(GUILD_A, ADMIN_A).enabledCount());
        assertEquals(2500, ruleService.listRules(GUILD_A, ADMIN_A).enabledCharCount());

        // A7: Re-enabling disabled rule_1 would exceed 2,500 chars -> rejected
        assertThrows(IllegalStateException.class,
                () -> ruleService.updateRule(GUILD_A, ADMIN_A, "rule_1", null, null, true));
        assertFalse(ruleRepository.findByGuildAndCode(GUILD_A, "rule_1").orElseThrow().enabled());

        // Updating an enabled rule in place within its own 500-char budget succeeds (does not double-count itself)
        ModerationRule inPlace = ruleService.updateRule(GUILD_A, ADMIN_A, "rule_2", "d".repeat(500), "New notice", null);
        assertEquals("d".repeat(500), inPlace.description());
        assertEquals("New notice", inPlace.notificationTemplate());
    }

    @Test
    @DisplayName("UC-008 A4, A5, BR-004, NFR-004: Remove rule preserves historical Violation Records with detached link, isolates Guilds, and rejects missing codes")
    void removeRulePreservesHistoricalViolationRecordsAndRejectsMissing() {
        ModerationRule ruleA = ruleService.addRule(GUILD_A, ADMIN_A, "no_spam", "No spam links", null);
        ruleService.addRule(GUILD_B, ADMIN_B, "no_spam", "Guild B spam rule", null);

        // Seed historical Violation Record referencing ruleA
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        ViolationRecord history = violationRecordRepository.insert(new ViolationRecord(
                null, GUILD_A, ruleA.id(), 580_020L, MSG_SEQ.incrementAndGet(), MEMBER_SEQ.incrementAndGet(),
                "Historical spam excerpt", DetectionSource.DECISION_ENGINE, "no_spam",
                new BigDecimal("0.9600"), ConfidenceZone.HIGH, ViolationStatus.ENFORCED, ActionType.WARN,
                null, null, null, now, now.plusDays(30)
        ));
        assertEquals(ruleA.id(), history.moderationRuleId());

        // A5: Updating or removing missing code rejected
        assertThrows(IllegalStateException.class,
                () -> ruleService.updateRule(GUILD_A, ADMIN_A, "unknown_code", "desc", null, null));
        assertThrows(IllegalStateException.class,
                () -> ruleService.removeRule(GUILD_A, ADMIN_A, "unknown_code"));

        // A4 / BR-004: Removing ruleA deletes the rule, detaches historical Violation Record, leaves GUILD_B untouched
        ruleService.removeRule(GUILD_A, ADMIN_A, "NO_SPAM");
        assertTrue(ruleRepository.findByGuildAndCode(GUILD_A, "no_spam").isEmpty());
        assertTrue(ruleRepository.findByGuildAndCode(GUILD_B, "no_spam").isPresent());

        ViolationRecord preservedHistory = violationRecordRepository.findByGuildAndId(GUILD_A, history.id()).orElseThrow();
        assertNull(preservedHistory.moderationRuleId());
        assertEquals(ViolationStatus.ENFORCED, preservedHistory.status());

        // Excluded from future Decision Engine evaluation in GUILD_A
        fakeDecisionEngine.willReturn(FakeDecisionEnginePort.cleanEvaluation());
        moderationService.moderate(textMessage(GUILD_A, 580_021L, MEMBER_SEQ.incrementAndGet(), "After rule removal"));
        assertTrue(fakeDecisionEngine.calls().getFirst().enabledRules().isEmpty());
    }

    @Test
    @DisplayName("UC-008 A6, BR-001, BR-002: Enforce rule code format/uniqueness and 500-character description/template bounds")
    void rejectDuplicateCodeInvalidFormatsAndOverlongFields() {
        // Allowed maximum boundaries: 50-char code, 500-char description, 500-char template
        String code50 = "a".repeat(50);
        String text500 = "x".repeat(500);
        ModerationRule maxRule = ruleService.addRule(GUILD_A, ADMIN_A, code50, text500, text500);
        assertEquals(50, maxRule.code().length());
        assertEquals(500, maxRule.description().length());
        assertEquals(500, maxRule.notificationTemplate().length());

        // Duplicate code (case-insensitive)
        assertThrows(IllegalStateException.class,
                () -> ruleService.addRule(GUILD_A, ADMIN_A, code50.toUpperCase(), "Another desc", null));

        // Invalid code formats & overlong text fields
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, null, "desc", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "   ", "desc", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "a".repeat(51), "desc", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "bad code", "desc", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "bad!code", "desc", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "valid_1", null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "valid_2", "   ", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "valid_3", "x".repeat(501), null)),
                () -> assertThrows(IllegalArgumentException.class, () -> ruleService.addRule(GUILD_A, ADMIN_A, "valid_4", "valid", "t".repeat(501)))
        );

        assertEquals(1, ruleRepository.findByGuildId(GUILD_A).size());
    }

    @Test
    @DisplayName("UC-008 A7, BR-003, NFR-004: Enforce max 10 enabled rules and max 2,500 combined active characters per Guild")
    void enforceActiveRuleCountAndCharacterCaps() {
        // 1) Count cap = 10 enabled rules in GUILD_A
        for (int i = 1; i <= ModerationRuleService.MAX_ENABLED_RULES; i++) {
            ruleService.addRule(GUILD_A, ADMIN_A, "rule_" + i, "Short rule " + i, null);
        }
        assertEquals(10, ruleService.listRules(GUILD_A, ADMIN_A).enabledCount());

        // 11th enabled rule rejected
        assertThrows(IllegalStateException.class,
                () -> ruleService.addRule(GUILD_A, ADMIN_A, "rule_11", "Overflow rule", null));
        assertEquals(10, ruleRepository.findByGuildId(GUILD_A).size());

        // 2) Character cap = 2,500 in GUILD_B (isolated from GUILD_A)
        for (int i = 1; i <= 5; i++) {
            ruleService.addRule(GUILD_B, ADMIN_B, "long_" + i, "m".repeat(500), null);
        }
        assertEquals(2500, ruleService.listRules(GUILD_B, ADMIN_B).enabledCharCount());

        // Adding even a 1-char 6th rule (2,501 > 2,500) rejected
        assertThrows(IllegalStateException.class,
                () -> ruleService.addRule(GUILD_B, ADMIN_B, "long_6", "z", null));
        assertEquals(5, ruleRepository.findByGuildId(GUILD_B).size());
    }

    @Test
    @DisplayName("UC-008 A8, A9, A3, A4: Abort on Discord authorization failure; committed add, idempotent update, and remove stay inspectable via list")
    void abortOnDiscordAuthFailureAndRetainCommittedState() {
        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord HTTP 429 rate limited"));
        assertThrows(IllegalStateException.class,
                () -> ruleService.addRule(GUILD_A, ADMIN_A, "blocked_by_auth", "desc", null));
        assertTrue(ruleRepository.findByGuildId(GUILD_A).isEmpty());

        // A9 / A3: Committed add and safe idempotent update retry
        ruleService.addRule(GUILD_A, ADMIN_A, "polite_chat", "Stay polite", null);
        ruleService.updateRule(GUILD_A, ADMIN_A, "polite_chat", "Always stay polite", "Please be respectful.", true);
        ruleService.updateRule(GUILD_A, ADMIN_A, "polite_chat", "Always stay polite", "Please be respectful.", true);

        RuleSummary summary = ruleService.listRules(GUILD_A, ADMIN_A);
        assertEquals(1, summary.rules().size());
        assertEquals("Always stay polite", summary.rules().getFirst().description());

        // A8 on remove leaves rule intact
        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord HTTP 503"));
        assertThrows(IllegalStateException.class,
                () -> ruleService.removeRule(GUILD_A, ADMIN_A, "polite_chat"));
        assertEquals(1, ruleRepository.findByGuildId(GUILD_A).size());

        // A4: Committed remove verifiable via list
        ruleService.removeRule(GUILD_A, ADMIN_A, "polite_chat");
        assertTrue(ruleService.listRules(GUILD_A, ADMIN_A).rules().isEmpty());
    }

    private IncomingMessage textMessage(long guildId, long channelId, long authorId, String content) {
        return new IncomingMessage(
                guildId, channelId, "general", MSG_SEQ.incrementAndGet(), authorId, "Member" + authorId,
                false, false, Set.of(), 60, 30, content, 0, null, null, List.of(), false, Instant.now()
        );
    }
}
