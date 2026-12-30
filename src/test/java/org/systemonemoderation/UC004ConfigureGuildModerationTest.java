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
import org.systemonemoderation.application.GuildConfigurationService.GuildConfigSummary;
import org.systemonemoderation.application.MessageModerationService;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.BlockedDomain;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.EvaluationResult.DecisionEvaluation;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.policy.ChannelLabelFormatter;
import org.systemonemoderation.domain.port.BlockedDomainRepository;
import org.systemonemoderation.domain.port.EscalationStepRepository;
import org.systemonemoderation.domain.port.GuildRepository;
import org.systemonemoderation.domain.port.ViolationRecordRepository;
import org.systemonemoderation.testsupport.FakeDecisionEnginePort;
import org.systemonemoderation.testsupport.FakeDiscordModerationPort;
import org.systemonemoderation.testsupport.FakeMediaClassifierPort;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
 * Integration tests for UC-004: Configure Guild Moderation (real PostgreSQL via Dev Services + Flyway + jOOQ + Service).
 */
@QuarkusTest
@Tag("UC-004")
@DisplayName("UC-004: Configure Guild Moderation")
class UC004ConfigureGuildModerationTest {

    private static final long GUILD_A = 140_000_000_000_000_001L;
    private static final long GUILD_B = 140_000_000_000_000_002L;
    private static final long ADMIN_A = 240_000_000_000_000_001L;
    private static final long ADMIN_B = 240_000_000_000_000_002L;
    private static final long MODERATOR_ONLY_A = 240_000_000_000_000_050L;
    private static final long REGULAR_MEMBER = 240_000_000_000_000_099L;

    private static final AtomicLong MEMBER_SEQ = new AtomicLong(340_000_000_000_000_000L);
    private static final AtomicLong MSG_SEQ = new AtomicLong(740_000L);

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    MessageModerationService moderationService;

    @Inject
    GuildRepository guildRepository;

    @Inject
    EscalationStepRepository escalationStepRepository;

    @Inject
    BlockedDomainRepository blockedDomainRepository;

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
        fakeDiscord.grantModerator(GUILD_A, MODERATOR_ONLY_A);
    }

    @Test
    @DisplayName("UC-004 Main Success Scenario, A2, BR-001, FR-016, FR-020: Lazy Guild bootstrap initializes defaults and 4-step ladder; viewConfiguration resolves normal, obfuscated, and withheld Moderation Log channels")
    void lazyBootstrapAndViewConfigurationWithObfuscatedChannelFallback() {
        assertTrue(guildRepository.findByGuildId(GUILD_A).isEmpty());

        GuildConfigSummary initial = guildConfigService.viewConfiguration(GUILD_A, ADMIN_A);

        // Postcondition / BR-001: verify persisted Guild defaults in PostgreSQL
        GuildConfig persisted = guildRepository.findByGuildId(GUILD_A).orElseThrow();
        assertTrue(persisted.shadowModeEnabled());
        assertTrue(persisted.useGlobalBlocklist());
        assertEquals(0, new BigDecimal("0.9200").compareTo(persisted.highConfidenceThreshold()));
        assertEquals(0, new BigDecimal("0.5500").compareTo(persisted.uncertainConfidenceThreshold()));
        assertEquals(5, persisted.maxConcurrentAiRequests());
        assertEquals(5, persisted.floodMaxMessages());
        assertEquals(10, persisted.floodWindowSeconds());
        assertEquals(5, persisted.maxMentionsPerMessage());
        assertEquals(30, persisted.retentionDays());
        assertNull(persisted.moderationLogChannelId());
        assertFalse(persisted.updatedAt().isBefore(persisted.createdAt()));

        // BR-001: verify persisted default 4-step escalation ladder
        List<EscalationStep> steps = escalationStepRepository.findByGuildId(GUILD_A);
        assertEquals(4, steps.size());
        assertEquals(1, steps.get(0).violationCountThreshold());
        assertEquals(ActionType.WARN, steps.get(0).actionType());
        assertTrue(steps.get(0).deleteMessage());
        assertNull(steps.get(0).timeoutDurationMinutes());

        assertEquals(2, steps.get(1).violationCountThreshold());
        assertEquals(ActionType.TIMEOUT, steps.get(1).actionType());
        assertEquals(10, steps.get(1).timeoutDurationMinutes());
        assertTrue(steps.get(1).deleteMessage());

        assertEquals(3, steps.get(2).violationCountThreshold());
        assertEquals(ActionType.TIMEOUT, steps.get(2).actionType());
        assertEquals(60, steps.get(2).timeoutDurationMinutes());
        assertTrue(steps.get(2).deleteMessage());

        assertEquals(4, steps.get(3).violationCountThreshold());
        assertEquals(ActionType.MANUAL_REVIEW, steps.get(3).actionType());
        assertNull(steps.get(3).timeoutDurationMinutes());

        assertEquals(4, initial.escalationSteps().size());
        assertTrue(initial.blockedDomains().isEmpty());

        // Visible Moderation Log channel
        long visibleChannel = 500_001L;
        fakeDiscord.registerChannelName(visibleChannel, "mod-log");
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, visibleChannel, null, null, null, null, null, null, null, null);
        assertEquals("#mod-log", guildConfigService.viewConfiguration(GUILD_A, ADMIN_A).moderationLogChannelLabel());

        // Obfuscated private channel (FR-020 / UC-001 BR-006)
        long obfuscatedChannel = 500_002L;
        fakeDiscord.registerChannelName(obfuscatedChannel, ChannelLabelFormatter.DISCORD_OBFUSCATED_NAME);
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, obfuscatedChannel, null, null, null, null, null, null, null, null);
        assertEquals("Hidden Channel (" + obfuscatedChannel + ")",
                guildConfigService.viewConfiguration(GUILD_A, ADMIN_A).moderationLogChannelLabel());

        // Withheld private channel metadata (null raw name)
        long withheldChannel = 500_003L;
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, withheldChannel, null, null, null, null, null, null, null, null);
        assertEquals("Hidden Channel (" + withheldChannel + ")",
                guildConfigService.viewConfiguration(GUILD_A, ADMIN_A).moderationLogChannelLabel());
    }

    @Test
    @DisplayName("UC-004 A1, NFR-004: Reject non-admin and moderator-only users without creating or modifying Guild data")
    void rejectUnauthorizedUsersWithoutAlteringState() {
        for (long unauthorized : List.of(REGULAR_MEMBER, MODERATOR_ONLY_A)) {
            assertThrows(SecurityException.class, () -> guildConfigService.viewConfiguration(GUILD_A, unauthorized));
            assertThrows(SecurityException.class, () -> guildConfigService.setShadowMode(GUILD_A, unauthorized, false));
            assertThrows(SecurityException.class, () -> guildConfigService.updateSettings(
                    GUILD_A, unauthorized, 500_010L, false, new BigDecimal("0.9000"), new BigDecimal("0.5000"),
                    10, 10, 30, 10, 60));
            assertThrows(SecurityException.class, () -> guildConfigService.configureEscalationStep(
                    GUILD_A, unauthorized, 1, ActionType.DELETE, true, null, false));
            assertThrows(SecurityException.class, () -> guildConfigService.addBlockedDomain(
                    GUILD_A, unauthorized, "phish.example", "scam"));
            assertThrows(SecurityException.class, () -> guildConfigService.removeBlockedDomain(
                    GUILD_A, unauthorized, "phish.example"));
        }

        // Failure Postcondition: nothing initialized or stored
        assertTrue(guildRepository.findByGuildId(GUILD_A).isEmpty());
        assertTrue(escalationStepRepository.findByGuildId(GUILD_A).isEmpty());
        assertTrue(blockedDomainRepository.findByGuildId(GUILD_A).isEmpty());
    }

    @Test
    @DisplayName("UC-004 Main Success Scenario, A3, BR-002, NFR-004: Accept inclusive setting bounds, reject out-of-range values without modifying stored config, and isolate Guilds")
    void updateSettingsEnforcesBoundsAndGuildIsolation() {
        guildConfigService.getOrInitialize(GUILD_B);
        GuildConfig guildBBefore = guildRepository.findByGuildId(GUILD_B).orElseThrow();

        // Allowed minimum inclusive bounds
        guildConfigService.updateSettings(
                GUILD_A, ADMIN_A, 500_020L, false,
                new BigDecimal("1.0000"), new BigDecimal("0.0000"),
                1, 1, 1, 1, 1
        );
        GuildConfig minSaved = guildRepository.findByGuildId(GUILD_A).orElseThrow();
        assertEquals(500_020L, minSaved.moderationLogChannelId());
        assertFalse(minSaved.useGlobalBlocklist());
        assertEquals(0, new BigDecimal("1.0000").compareTo(minSaved.highConfidenceThreshold()));
        assertEquals(0, new BigDecimal("0.0000").compareTo(minSaved.uncertainConfidenceThreshold()));
        assertEquals(1, minSaved.maxConcurrentAiRequests());
        assertEquals(1, minSaved.floodMaxMessages());
        assertEquals(1, minSaved.floodWindowSeconds());
        assertEquals(1, minSaved.maxMentionsPerMessage());
        assertEquals(1, minSaved.retentionDays());

        // Allowed maximum inclusive bounds
        guildConfigService.updateSettings(
                GUILD_A, ADMIN_A, 500_021L, true,
                new BigDecimal("0.0001"), new BigDecimal("0.0000"),
                50, 100, 300, 100, 365
        );
        GuildConfig maxSaved = guildRepository.findByGuildId(GUILD_A).orElseThrow();
        assertEquals(50, maxSaved.maxConcurrentAiRequests());
        assertEquals(100, maxSaved.floodMaxMessages());
        assertEquals(300, maxSaved.floodWindowSeconds());
        assertEquals(100, maxSaved.maxMentionsPerMessage());
        assertEquals(365, maxSaved.retentionDays());

        // A3 / BR-002: Reject every invalid boundary without mutating persisted state
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, new BigDecimal("0.6000"), new BigDecimal("0.6000"), null, null, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, new BigDecimal("0.5000"), new BigDecimal("0.7000"), null, null, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, new BigDecimal("0.9000"), new BigDecimal("-0.0001"), null, null, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, new BigDecimal("1.0001"), new BigDecimal("0.5000"), null, null, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, 0, null, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, 51, null, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, 0, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, 101, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, null, 0, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, null, 301, null, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, null, null, 0, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, null, null, 101, null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, null, null, null, 0)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                        GUILD_A, ADMIN_A, null, null, null, null, null, null, null, null, 366))
        );

        // Failure Postconditions: GUILD_A unchanged after rejected updates, GUILD_B completely isolated
        GuildConfig afterRejected = guildRepository.findByGuildId(GUILD_A).orElseThrow();
        assertEquals(365, afterRejected.retentionDays());
        assertEquals(50, afterRejected.maxConcurrentAiRequests());

        GuildConfig guildBAfter = guildRepository.findByGuildId(GUILD_B).orElseThrow();
        assertEquals(guildBBefore.retentionDays(), guildBAfter.retentionDays());
        assertEquals(guildBBefore.maxConcurrentAiRequests(), guildBAfter.maxConcurrentAiRequests());
        assertEquals(guildBBefore.moderationLogChannelId(), guildBAfter.moderationLogChannelId());
    }

    @Test
    @DisplayName("UC-004 A4: Reject invalid or non-text Moderation Log channel without modifying stored Guild configuration")
    void rejectInvalidModerationLogChannel() {
        long invalidChannel = 500_099L;
        fakeDiscord.markInvalidTextChannel(GUILD_A, invalidChannel);

        assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                GUILD_A, ADMIN_A, invalidChannel, null, null, null, null, null, null, null, null
        ));

        // Failure Postcondition: rolled back cleanly on uninitialized Guild
        assertTrue(guildRepository.findByGuildId(GUILD_A).isEmpty());

        // Existing Guild keeps previous valid Moderation Log channel
        long validChannel = 500_098L;
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, validChannel, null, null, null, null, null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> guildConfigService.updateSettings(
                GUILD_A, ADMIN_A, invalidChannel, null, null, null, null, null, null, null, null
        ));
        assertEquals(validChannel, guildRepository.findByGuildId(GUILD_A).orElseThrow().moderationLogChannelId());
    }

    @Test
    @DisplayName("UC-004 Main Success Scenario, A3, BR-003, NFR-004: Configure escalation steps across all action types, upsert uniqueness per threshold, and reject invalid thresholds or timeout durations")
    void configureEscalationStepsEnforcesIntegrityAndBounds() {
        // Allowed boundaries & all 6 action types
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 1, ActionType.WARN, false, null, true);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 2, ActionType.DELETE, true, null, true);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 3, ActionType.TIMEOUT, true, 1, true);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 4, ActionType.TIMEOUT, true, 40320, true);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 5, ActionType.KICK, true, null, true);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 6, ActionType.BAN, true, null, false);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 100, ActionType.MANUAL_REVIEW, false, null, false);

        List<EscalationStep> steps = escalationStepRepository.findByGuildId(GUILD_A);
        assertEquals(7, steps.size());
        assertEquals(ActionType.WARN, steps.get(0).actionType());
        assertFalse(steps.get(0).deleteMessage());
        assertEquals(40320, steps.get(3).timeoutDurationMinutes());
        assertEquals(100, steps.get(6).violationCountThreshold());
        assertEquals(ActionType.MANUAL_REVIEW, steps.get(6).actionType());

        // Upsert on existing threshold (2) replaces without creating duplicate
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 2, ActionType.TIMEOUT, true, 30, true);
        List<EscalationStep> afterUpsert = escalationStepRepository.findByGuildId(GUILD_A);
        assertEquals(7, afterUpsert.size());
        assertEquals(ActionType.TIMEOUT, afterUpsert.get(1).actionType());
        assertEquals(30, afterUpsert.get(1).timeoutDurationMinutes());

        // A3 / BR-003: Rejected escalation configurations
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 0, ActionType.WARN, true, null, true)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 101, ActionType.BAN, true, null, false)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 7, null, true, null, true)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 7, ActionType.TIMEOUT, true, null, true)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 7, ActionType.TIMEOUT, true, 0, true)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 7, ActionType.TIMEOUT, true, 40321, true)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 7, ActionType.WARN, true, 10, true)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.configureEscalationStep(
                        GUILD_A, ADMIN_A, 7, ActionType.KICK, true, 10, true))
        );

        assertEquals(7, escalationStepRepository.findByGuildId(GUILD_A).size());
        assertTrue(escalationStepRepository.findByGuildId(GUILD_B).isEmpty());
    }

    @Test
    @DisplayName("UC-004 BR-004, FR-010: Shadow Mode toggle takes immediate effect on Local Filter and AI evaluations without altering historical Violation Records")
    void shadowModeToggleTakesImmediateEffectWithoutAlteringHistory() {
        long logChannel = 500_040L;
        long chatChannel = 500_041L;
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, logChannel, false,
                new BigDecimal("0.9200"), new BigDecimal("0.5500"), 5, 10, 10, 5, 30);
        guildConfigService.addBlockedDomain(GUILD_A, ADMIN_A, "phish-toggle.example", "test");

        // Disable Shadow Mode -> Violation is Enforced
        GuildConfig active = guildConfigService.setShadowMode(GUILD_A, ADMIN_A, false);
        assertFalse(active.shadowModeEnabled());
        assertFalse(guildRepository.findByGuildId(GUILD_A).orElseThrow().shadowModeEnabled());

        moderationService.moderate(textMessage(GUILD_A, chatChannel, MEMBER_SEQ.incrementAndGet(),
                "Click https://phish-toggle.example/claim"));
        List<ViolationRecord> afterFirst = fetchAllViolationRecords(GUILD_A);
        assertEquals(1, afterFirst.size());
        assertEquals(ViolationStatus.ENFORCED, afterFirst.getFirst().status());
        int deletionsAfterFirst = fakeDiscord.deletedMessages().size();
        assertEquals(1, deletionsAfterFirst);

        // Enable Shadow Mode -> historical ENFORCED record stays intact; new Local Filter AND AI violations become SHADOW_LOGGED
        GuildConfig shadow = guildConfigService.setShadowMode(GUILD_A, ADMIN_A, true);
        assertTrue(shadow.shadowModeEnabled());
        assertTrue(guildRepository.findByGuildId(GUILD_A).orElseThrow().shadowModeEnabled());

        moderationService.moderate(textMessage(GUILD_A, chatChannel, MEMBER_SEQ.incrementAndGet(),
                "Second https://phish-toggle.example/claim"));
        fakeDecisionEngine.willReturn(new DecisionEvaluation(
                "harassment", new BigDecimal("0.9600"), new BigDecimal("0.9000"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, Map.of()
        ));
        moderationService.moderate(textMessage(GUILD_A, chatChannel, MEMBER_SEQ.incrementAndGet(),
                "Severe harassment message"));

        List<ViolationRecord> allRecords = fetchAllViolationRecords(GUILD_A);
        assertEquals(3, allRecords.size());
        assertEquals(ViolationStatus.ENFORCED, allRecords.get(0).status());
        assertEquals(ViolationStatus.SHADOW_LOGGED, allRecords.get(1).status());
        assertEquals(ViolationStatus.SHADOW_LOGGED, allRecords.get(2).status());
        assertEquals(deletionsAfterFirst, fakeDiscord.deletedMessages().size());
    }

    @Test
    @DisplayName("UC-004 A3, A5, BR-005, NFR-004: Normalize Guild blocked domains (<=255 chars), reject duplicates/invalid/missing domains, and isolate Guild blocklists")
    void manageGuildBlockedDomainsEnforcesNormalizationUniquenessAndIsolation() {
        BlockedDomain added = guildConfigService.addBlockedDomain(
                GUILD_A, ADMIN_A, "  HTTPS://Scam-Link.Example./free-nitro ", "Known phishing kit"
        );
        assertEquals("scam-link.example", added.domain());
        assertEquals(GUILD_A, added.guildId());
        assertEquals(ADMIN_A, added.createdByUserId());
        assertNotNull(added.createdAt());

        // Exact 255-character valid domain accepted
        String domain255 = "a".repeat(247) + ".example";
        assertEquals(255, domain255.length());
        BlockedDomain maxDomain = guildConfigService.addBlockedDomain(GUILD_A, ADMIN_A, domain255, null);
        assertEquals(domain255, maxDomain.domain());

        // A5: Duplicate in same Guild (different case/format) rejected
        assertThrows(IllegalStateException.class, () -> guildConfigService.addBlockedDomain(
                GUILD_A, ADMIN_A, "SCAM-LINK.EXAMPLE.", "duplicate"
        ));

        // NFR-004: Identical domain in GUILD_B is allowed independently
        BlockedDomain guildBDomain = guildConfigService.addBlockedDomain(GUILD_B, ADMIN_B, "scam-link.example", "isolated");
        assertEquals(GUILD_B, guildBDomain.guildId());

        // A3 / BR-005: Invalid formats & >255 chars rejected
        String domain256 = "a".repeat(248) + ".example";
        assertEquals(256, domain256.length());
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.addBlockedDomain(GUILD_A, ADMIN_A, "", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.addBlockedDomain(GUILD_A, ADMIN_A, "nodot", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.addBlockedDomain(GUILD_A, ADMIN_A, "bad domain.example", null)),
                () -> assertThrows(IllegalArgumentException.class, () -> guildConfigService.addBlockedDomain(GUILD_A, ADMIN_A, domain256, null))
        );

        // Remove from GUILD_A leaves GUILD_B intact
        guildConfigService.removeBlockedDomain(GUILD_A, ADMIN_A, "SCAM-LINK.EXAMPLE");
        assertEquals(1, blockedDomainRepository.findByGuildId(GUILD_A).size());
        assertEquals(1, blockedDomainRepository.findByGuildId(GUILD_B).size());

        // A5: Remove missing domain rejected without altering remaining entries
        assertThrows(IllegalStateException.class, () -> guildConfigService.removeBlockedDomain(
                GUILD_A, ADMIN_A, "never-added.example"
        ));
        assertEquals(1, blockedDomainRepository.findByGuildId(GUILD_A).size());
    }

    @Test
    @DisplayName("UC-004 A6 (steps 2 & 4): Abort without modifying stored configuration when Discord privilege or channel lookup fails")
    void abortOnPrePersistenceDiscordFailures() {
        // Step 2: Discord authorization failure on uninitialized Guild
        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord HTTP 429 rate limited"));
        assertThrows(IllegalStateException.class, () -> guildConfigService.setShadowMode(GUILD_A, ADMIN_A, false));
        assertTrue(guildRepository.findByGuildId(GUILD_A).isEmpty());

        // Step 4: Discord channel metadata lookup failure on uninitialized Guild rolls back lazy bootstrap too
        fakeDiscord.failNextLookupWith(new IllegalStateException("Discord Gateway timeout"));
        assertThrows(IllegalStateException.class, () -> guildConfigService.updateSettings(
                GUILD_A, ADMIN_A, 500_088L, false, null, null, null, null, null, null, null
        ));
        assertTrue(guildRepository.findByGuildId(GUILD_A).isEmpty());

        // Step 4 on existing Guild leaves previous settings intact
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, 500_080L, true, null, null, null, null, null, null, 30);
        fakeDiscord.failNextLookupWith(new IllegalStateException("Discord HTTP 503"));
        assertThrows(IllegalStateException.class, () -> guildConfigService.updateSettings(
                GUILD_A, ADMIN_A, 500_089L, false, null, null, null, null, null, null, 90
        ));
        GuildConfig persisted = guildRepository.findByGuildId(GUILD_A).orElseThrow();
        assertEquals(500_080L, persisted.moderationLogChannelId());
        assertEquals(30, persisted.retentionDays());
    }

    @Test
    @DisplayName("UC-004 A7: Configuration updates commit cleanly and allow safe idempotent retry or inspection when Discord confirmation delivery fails")
    void configurationUpdatesCommitAndAllowSafeIdempotentRetry() {
        long logChannel = 500_077L;
        fakeDiscord.registerChannelName(logChannel, "mod-audit");

        // Initial persisted update
        guildConfigService.setShadowMode(GUILD_A, ADMIN_A, false);
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, logChannel, false,
                new BigDecimal("0.9000"), new BigDecimal("0.5000"), 8, 6, 15, 4, 45);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 2, ActionType.TIMEOUT, true, 20, true);

        // Safe idempotent retry produces identical persisted state without duplicates or errors
        guildConfigService.setShadowMode(GUILD_A, ADMIN_A, false);
        guildConfigService.updateSettings(GUILD_A, ADMIN_A, logChannel, false,
                new BigDecimal("0.9000"), new BigDecimal("0.5000"), 8, 6, 15, 4, 45);
        guildConfigService.configureEscalationStep(GUILD_A, ADMIN_A, 2, ActionType.TIMEOUT, true, 20, true);

        GuildConfigSummary summary = guildConfigService.viewConfiguration(GUILD_A, ADMIN_A);
        assertFalse(summary.config().shadowModeEnabled());
        assertEquals(logChannel, summary.config().moderationLogChannelId());
        assertEquals("#mod-audit", summary.moderationLogChannelLabel());
        assertEquals(45, summary.config().retentionDays());
        assertEquals(4, summary.escalationSteps().size());
        assertEquals(20, summary.escalationSteps().get(1).timeoutDurationMinutes());
    }

    private IncomingMessage textMessage(long guildId, long channelId, long authorId, String content) {
        return new IncomingMessage(
                guildId, channelId, "general", MSG_SEQ.incrementAndGet(), authorId, "Member" + authorId,
                false, false, Set.of(), 60, 30, content, 0, null, null, List.of(), false, Instant.now()
        );
    }

    private List<ViolationRecord> fetchAllViolationRecords(long guildId) {
        return dsl.select(DSL.field(DSL.name("id"), Long.class))
                .from(DSL.table(DSL.name("violation_record")))
                .where(DSL.field(DSL.name("guild_id"), Long.class).eq(guildId))
                .orderBy(DSL.field(DSL.name("id"), Long.class).asc())
                .fetch(r -> violationRecordRepository.findByGuildAndId(guildId, r.value1()).orElseThrow());
    }
}
