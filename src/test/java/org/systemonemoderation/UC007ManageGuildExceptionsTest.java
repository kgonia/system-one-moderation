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
import org.systemonemoderation.application.GuildExceptionService;
import org.systemonemoderation.application.GuildExceptionService.ExceptionSummary;
import org.systemonemoderation.application.MessageModerationService;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ConfidenceZone;
import org.systemonemoderation.domain.model.DetectionSource;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.GuildExceptionRepository;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-007: Manage Guild Exceptions (real PostgreSQL via Dev Services + Flyway + jOOQ + Services).
 */
@QuarkusTest
@Tag("UC-007")
@DisplayName("UC-007: Manage Guild Exceptions")
class UC007ManageGuildExceptionsTest {

    private static final long GUILD_A = 170_000_000_000_000_001L;
    private static final long GUILD_B = 170_000_000_000_000_002L;
    private static final long ADMIN_A = 270_000_000_000_000_001L;
    private static final long MOD_A = 270_000_000_000_000_010L;
    private static final long MOD_B = 270_000_000_000_000_020L;
    private static final long REGULAR_MEMBER = 270_000_000_000_000_099L;
    private static final long AUTHOR_1 = 370_000_000_000_000_001L;

    private static final AtomicLong MSG_SEQ = new AtomicLong(770_000L);
    private static final AtomicLong MEMBER_SEQ = new AtomicLong(370_000_000_000_000_100L);

    @Inject
    GuildExceptionService exceptionService;

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    MessageModerationService moderationService;

    @Inject
    GuildExceptionRepository exceptionRepository;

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
        fakeDiscord.grantModerator(GUILD_A, MOD_A);
        fakeDiscord.grantModerator(GUILD_B, MOD_B);

        guildConfigService.getOrInitialize(GUILD_A);
        guildConfigService.getOrInitialize(GUILD_B);
    }

    @Test
    @DisplayName("UC-007 Main Success Scenario, A2, BR-001, FR-014, NFR-004: Save anonymized exceptions, supply to Decision Engine isolated per Guild, and survive Violation Record purge")
    void saveListSurvivePurgeAndSupplyToDecisionEngine() {
        // A2: Empty list initially
        ExceptionSummary empty = exceptionService.listExceptions(GUILD_A, MOD_A);
        assertTrue(empty.exceptions().isEmpty());
        assertEquals(0, empty.totalChars());

        // Seed an already-expired Pardoned Violation Record to verify BR-001 survival after purge
        ViolationRecord pardonedSource = seedViolation(
                GUILD_A, ViolationStatus.PARDONED, null, OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(5)
        );

        GuildException fromPardon = exceptionService.saveException(
                GUILD_A, MOD_A, "  I will destroy that raid boss tonight!  ", "Gaming slang", pardonedSource.id()
        );
        GuildException standalone = exceptionService.saveException(
                GUILD_A, ADMIN_A, "Kill the build process and restart", "   ", null
        );

        // Postcondition read back from PostgreSQL
        GuildException persisted = exceptionRepository.findByGuildAndId(GUILD_A, fromPardon.id()).orElseThrow();
        assertEquals(GUILD_A, persisted.guildId());
        assertEquals(pardonedSource.id(), persisted.sourceViolationRecordId());
        assertEquals("I will destroy that raid boss tonight!", persisted.exampleText());
        assertEquals("Gaming slang", persisted.rationale());
        assertEquals(MOD_A, persisted.createdByUserId());
        assertNotNull(persisted.createdAt());
        assertNull(standalone.rationale());

        // A2: List returns Guild A's exceptions with exact character usage
        ExceptionSummary listedA = exceptionService.listExceptions(GUILD_A, MOD_A);
        assertEquals(2, listedA.exceptions().size());
        assertEquals(
                fromPardon.exampleText().length() + standalone.exampleText().length(),
                listedA.totalChars()
        );
        // NFR-004: Guild B sees zero of Guild A's exceptions
        assertTrue(exceptionService.listExceptions(GUILD_B, MOD_B).exceptions().isEmpty());

        // Postcondition: Included in subsequent Decision Engine calls for GUILD_A, excluded from GUILD_B
        fakeDecisionEngine.willReturn(FakeDecisionEnginePort.cleanEvaluation());
        moderationService.moderate(textMessage(GUILD_A, 570_001L, MEMBER_SEQ.incrementAndGet(), "Let us destroy the boss"));
        moderationService.moderate(textMessage(GUILD_B, 570_002L, MEMBER_SEQ.incrementAndGet(), "Hello Guild B"));

        assertEquals(2, fakeDecisionEngine.calls().size());
        assertEquals(2, fakeDecisionEngine.calls().get(0).guildExceptions().size());
        assertTrue(fakeDecisionEngine.calls().get(1).guildExceptions().isEmpty());

        // BR-001: Exception survives purge of its originating Violation Record with source link cleared
        int purged = violationRecordRepository.detachAndDeleteExpiredBatch(OffsetDateTime.now(ZoneOffset.UTC), 100);
        assertEquals(1, purged);
        assertTrue(violationRecordRepository.findByGuildAndId(GUILD_A, pardonedSource.id()).isEmpty());

        GuildException survived = exceptionRepository.findByGuildAndId(GUILD_A, fromPardon.id()).orElseThrow();
        assertNull(survived.sourceViolationRecordId());
        assertEquals("I will destroy that raid boss tonight!", survived.exampleText());
    }

    @Test
    @DisplayName("UC-007 A1, UC-005 BR-001: Reject users without Guild Moderator privileges in the Guild without modifying stored exceptions")
    void rejectUnauthorizedUsers() {
        GuildException existing = exceptionService.saveException(GUILD_A, MOD_A, "Safe phrasing", null, null);

        for (long unauthorized : List.of(REGULAR_MEMBER, MOD_B)) {
            assertThrows(SecurityException.class,
                    () -> exceptionService.saveException(GUILD_A, unauthorized, "Another phrase", null, null));
            assertThrows(SecurityException.class,
                    () -> exceptionService.listExceptions(GUILD_A, unauthorized));
            assertThrows(SecurityException.class,
                    () -> exceptionService.removeException(GUILD_A, unauthorized, existing.id()));
        }

        assertEquals(1, exceptionRepository.findByGuildId(GUILD_A).size());
    }

    @Test
    @DisplayName("UC-007 A3, A4, NFR-004: Remove existing Guild Exception, exclude from future AI calls, isolate Guilds, and reject missing IDs")
    void removeExceptionAndRejectMissingOrCrossGuild() {
        GuildException excA = exceptionService.saveException(GUILD_A, MOD_A, "Guild A joke", null, null);
        GuildException excB = exceptionService.saveException(GUILD_B, MOD_B, "Guild B joke", null, null);

        // A4 / NFR-004: Cannot remove non-existent ID or another Guild's exception ID
        assertThrows(IllegalStateException.class, () -> exceptionService.removeException(GUILD_A, MOD_A, 999_999L));
        assertThrows(IllegalStateException.class, () -> exceptionService.removeException(GUILD_A, MOD_A, excB.id()));
        assertEquals(1, exceptionRepository.findByGuildId(GUILD_A).size());
        assertEquals(1, exceptionRepository.findByGuildId(GUILD_B).size());

        // A3: Remove from GUILD_A
        exceptionService.removeException(GUILD_A, MOD_A, excA.id());
        assertTrue(exceptionRepository.findByGuildId(GUILD_A).isEmpty());
        assertEquals(1, exceptionRepository.findByGuildId(GUILD_B).size());

        // Postcondition: Excluded from future Decision Engine evaluation in GUILD_A
        fakeDecisionEngine.willReturn(FakeDecisionEnginePort.cleanEvaluation());
        moderationService.moderate(textMessage(GUILD_A, 570_010L, MEMBER_SEQ.incrementAndGet(), "Checking after removal"));
        assertTrue(fakeDecisionEngine.calls().getFirst().guildExceptions().isEmpty());
    }

    @Test
    @DisplayName("UC-007 A5, BR-002, BR-004, NFR-004: Enforce 300/255 length bounds and Pardoned same-Guild unlinked source Violation Record rules")
    void validateExampleRationaleAndSourceViolationRecord() {
        // BR-002: Allowed maximum lengths (300 chars example, 255 chars rationale)
        String exact300 = "x".repeat(300);
        String exact255 = "r".repeat(255);
        GuildException maxValid = exceptionService.saveException(GUILD_A, MOD_A, exact300, exact255, null);
        assertEquals(300, maxValid.exampleText().length());
        assertEquals(255, maxValid.rationale().length());

        // BR-002 rejected lengths
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, null, null, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "   ", null, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "x".repeat(301), null, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "valid", "r".repeat(256), null))
        );

        // BR-004: Source Violation Record validation
        OffsetDateTime future = OffsetDateTime.now(ZoneOffset.UTC).plusDays(30);
        ViolationRecord pendingA = seedViolation(GUILD_A, ViolationStatus.PENDING_REVIEW, null, future);
        ViolationRecord enforcedA = seedViolation(GUILD_A, ViolationStatus.ENFORCED, ActionType.WARN, future);
        ViolationRecord shadowA = seedViolation(GUILD_A, ViolationStatus.SHADOW_LOGGED, null, future);
        ViolationRecord pardonedA = seedViolation(GUILD_A, ViolationStatus.PARDONED, null, future);
        ViolationRecord pardonedB = seedViolation(GUILD_B, ViolationStatus.PARDONED, null, future);

        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "phrase", null, 999_888L)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "phrase", null, pendingA.id())),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "phrase", null, enforcedA.id())),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "phrase", null, shadowA.id())),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> exceptionService.saveException(GUILD_A, MOD_A, "phrase", null, pardonedB.id()))
        );

        // First link to pardonedA succeeds; second link to same pardonedA is rejected
        exceptionService.saveException(GUILD_A, MOD_A, "First exception from pardon", null, pardonedA.id());
        assertThrows(IllegalStateException.class,
                () -> exceptionService.saveException(GUILD_A, MOD_A, "Duplicate from same pardon", null, pardonedA.id()));

        assertEquals(2, exceptionRepository.findByGuildId(GUILD_A).size());
    }

    @Test
    @DisplayName("UC-007 A6, BR-003, NFR-004: Enforce 20-exception count cap and 2,000-character total cap independently per Guild")
    void enforceCountAndCharacterCapsPerGuild() {
        // 1) Count cap = 20 in GUILD_A
        for (int i = 1; i <= GuildExceptionService.MAX_EXCEPTIONS_PER_GUILD; i++) {
            exceptionService.saveException(GUILD_A, MOD_A, "Phrase #" + i, null, null);
        }
        assertEquals(20, exceptionRepository.findByGuildId(GUILD_A).size());

        // 21st rejected
        assertThrows(IllegalStateException.class,
                () -> exceptionService.saveException(GUILD_A, MOD_A, "Phrase #21", null, null));
        assertEquals(20, exceptionRepository.findByGuildId(GUILD_A).size());

        // 2) Total character cap = 2,000 in GUILD_B (isolated from GUILD_A's full count)
        for (int i = 0; i < 6; i++) {
            exceptionService.saveException(GUILD_B, MOD_B, "a".repeat(300), null, null);
        }
        exceptionService.saveException(GUILD_B, MOD_B, "b".repeat(200), null, null);
        ExceptionSummary fullB = exceptionService.listExceptions(GUILD_B, MOD_B);
        assertEquals(7, fullB.exceptions().size());
        assertEquals(2000, fullB.totalChars());

        // Even 1 more character (2,001 > 2,000) is rejected
        assertThrows(IllegalStateException.class,
                () -> exceptionService.saveException(GUILD_B, MOD_B, "z", null, null));
        assertEquals(7, exceptionRepository.findByGuildId(GUILD_B).size());
        assertEquals(2000, exceptionService.listExceptions(GUILD_B, MOD_B).totalChars());
    }

    @Test
    @DisplayName("UC-007 A7, A8: Abort without modifying storage on Discord authorization failure; committed save/remove stay verifiable via list")
    void abortOnDiscordAuthFailureAndRetainCommittedState() {
        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord HTTP 429 rate limited"));
        assertThrows(IllegalStateException.class,
                () -> exceptionService.saveException(GUILD_A, MOD_A, "Should not persist", null, null));
        assertTrue(exceptionRepository.findByGuildId(GUILD_A).isEmpty());

        GuildException saved = exceptionService.saveException(GUILD_A, MOD_A, "Persisted phrase", null, null);
        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord Gateway timeout"));
        assertThrows(IllegalStateException.class,
                () -> exceptionService.removeException(GUILD_A, MOD_A, saved.id()));
        assertEquals(1, exceptionRepository.findByGuildId(GUILD_A).size());

        // A8 / A3: Committed save and remove remain inspectable via listExceptions
        assertEquals(1, exceptionService.listExceptions(GUILD_A, MOD_A).exceptions().size());
        exceptionService.removeException(GUILD_A, MOD_A, saved.id());
        assertTrue(exceptionService.listExceptions(GUILD_A, MOD_A).exceptions().isEmpty());
    }

    private ViolationRecord seedViolation(
            long guildId,
            ViolationStatus status,
            ActionType appliedAction,
            OffsetDateTime expiresAt
    ) {
        OffsetDateTime createdAt = expiresAt.minusDays(30);
        return violationRecordRepository.insert(new ViolationRecord(
                null,
                guildId,
                null,
                570_099L,
                MSG_SEQ.incrementAndGet(),
                AUTHOR_1,
                "Flagged excerpt",
                DetectionSource.DECISION_ENGINE,
                "harassment",
                new BigDecimal("0.7500"),
                ConfidenceZone.UNCERTAIN,
                status,
                appliedAction,
                null,
                status == ViolationStatus.PARDONED ? MOD_A : null,
                status == ViolationStatus.PARDONED ? createdAt.plusMinutes(2) : null,
                createdAt,
                expiresAt
        ));
    }

    private IncomingMessage textMessage(long guildId, long channelId, long authorId, String content) {
        return new IncomingMessage(
                guildId, channelId, "general", MSG_SEQ.incrementAndGet(), authorId, "Member" + authorId,
                false, false, Set.of(), 60, 30, content, 0, null, null, List.of(), false, Instant.now()
        );
    }
}
