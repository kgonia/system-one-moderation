package org.systemonemoderation;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.systemonemoderation.application.ConfirmationDeliveryException;
import org.systemonemoderation.application.ExemptionManagementService;
import org.systemonemoderation.application.ExemptionManagementService.ExemptionView;
import org.systemonemoderation.domain.model.Exemption;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.policy.ChannelLabelFormatter;
import org.systemonemoderation.domain.port.DiscordModerationPort.TargetLookupResult;
import org.systemonemoderation.domain.port.ExemptionRepository;
import org.systemonemoderation.testsupport.FakeDiscordModerationPort;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-001: Manage Exemptions (real PostgreSQL via Dev Services + Flyway + jOOQ + Service).
 */
@QuarkusTest
@Tag("UC-001")
@DisplayName("UC-001: Manage Exemptions")
class UC001ManageExemptionsTest {

    private static final long GUILD_A = 100_000_000_000_000_001L;
    private static final long GUILD_B = 100_000_000_000_000_002L;
    private static final long ADMIN_A = 200_000_000_000_000_001L;
    private static final long ADMIN_B = 200_000_000_000_000_002L;
    private static final long REGULAR_MEMBER = 200_000_000_000_000_099L;

    @Inject
    ExemptionManagementService exemptionService;

    @Inject
    ExemptionRepository exemptionRepository;

    @Inject
    FakeDiscordModerationPort fakeDiscord;

    @Inject
    DSLContext dsl;

    @BeforeEach
    void setUp() {
        dsl.deleteFrom(DSL.table(DSL.name("exemption"))).execute();
        dsl.deleteFrom(DSL.table(DSL.name("guild"))).execute();
        fakeDiscord.reset();
        fakeDiscord.grantAdmin(GUILD_A, ADMIN_A);
        fakeDiscord.grantAdmin(GUILD_B, ADMIN_B);
    }

    @Test
    @DisplayName("UC-001 Main Success Scenario, BR-001, BR-002, BR-003: Add Role, Channel, and Bot Exemptions and verify persisted state")
    void addExemptionsForAllAllowedTypes() {
        long roleId = 3001L;
        long channelId = 4001L;
        long externalBotId = 5001L;

        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                new TargetLookupResult(true, false, "@Moderators"));
        fakeDiscord.registerChannelName(channelId, "staff-chat");
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.BOT, externalBotId,
                new TargetLookupResult(true, false, "BridgeBot"));

        ExemptionView roleView = exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId);
        ExemptionView channelView = exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.CHANNEL, channelId);
        ExemptionView botView = exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.BOT, externalBotId);

        assertEquals("@Moderators", roleView.displayLabel());
        assertEquals("#staff-chat", channelView.displayLabel());
        assertEquals("BridgeBot", botView.displayLabel());

        // Postcondition: read back persisted rows from PostgreSQL
        List<Exemption> persisted = exemptionRepository.findByGuildId(GUILD_A);
        assertEquals(3, persisted.size());

        Optional<Exemption> persistedRole = exemptionRepository.findByGuildAndTarget(GUILD_A, ExemptionTargetType.ROLE, roleId);
        assertTrue(persistedRole.isPresent());
        assertEquals(GUILD_A, persistedRole.get().guildId());
        assertEquals(ADMIN_A, persistedRole.get().createdByUserId());
        assertNotNull(persistedRole.get().createdAt());
    }

    @Test
    @DisplayName("UC-001 A1, BR-001: Reject user lacking Guild Administrator privileges without modifying data")
    void rejectUnauthorizedUser() {
        long roleId = 3002L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                new TargetLookupResult(true, false, "@Trusted"));

        assertThrows(SecurityException.class,
                () -> exemptionService.addExemption(GUILD_A, REGULAR_MEMBER, ExemptionTargetType.ROLE, roleId));
        assertThrows(SecurityException.class,
                () -> exemptionService.listExemptions(GUILD_A, REGULAR_MEMBER));
        assertThrows(SecurityException.class,
                () -> exemptionService.removeExemption(GUILD_A, REGULAR_MEMBER, ExemptionTargetType.ROLE, roleId));

        // Failure Postcondition: no Exemption created
        assertEquals(0L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A2, BR-003, BR-006, NFR-004: List Exemptions isolated per Guild with masked fallback for obfuscated and withheld private channels")
    void listExemptionsIsolatedAndHandlesObfuscatedChannels() {
        long obfuscatedChannelId = 4010L;
        long withheldChannelId = 4011L;
        long guildBRoleId = 3999L;

        fakeDiscord.registerChannelName(obfuscatedChannelId, ChannelLabelFormatter.DISCORD_OBFUSCATED_NAME);
        // withheldChannelId has no metadata registered (simulates missing VIEW_CHANNEL)
        fakeDiscord.registerTarget(GUILD_B, ExemptionTargetType.ROLE, guildBRoleId,
                new TargetLookupResult(true, false, "@GuildBRole"));

        // Empty list initially
        assertTrue(exemptionService.listExemptions(GUILD_A, ADMIN_A).isEmpty());

        ExemptionView addedObfuscated = exemptionService.addExemption(
                GUILD_A, ADMIN_A, ExemptionTargetType.CHANNEL, obfuscatedChannelId);
        ExemptionView addedWithheld = exemptionService.addExemption(
                GUILD_A, ADMIN_A, ExemptionTargetType.CHANNEL, withheldChannelId);
        exemptionService.addExemption(GUILD_B, ADMIN_B, ExemptionTargetType.ROLE, guildBRoleId);

        assertEquals("Hidden Channel (" + obfuscatedChannelId + ")", addedObfuscated.displayLabel());
        assertEquals("Hidden Channel (" + withheldChannelId + ")", addedWithheld.displayLabel());

        List<ExemptionView> guildAList = exemptionService.listExemptions(GUILD_A, ADMIN_A);
        assertEquals(2, guildAList.size());
        assertEquals("Hidden Channel (" + obfuscatedChannelId + ")", guildAList.get(0).displayLabel());
        assertEquals("Hidden Channel (" + withheldChannelId + ")", guildAList.get(1).displayLabel());

        // NFR-004 / BR-003: Guild B sees only its own Exemption
        List<ExemptionView> guildBList = exemptionService.listExemptions(GUILD_B, ADMIN_B);
        assertEquals(1, guildBList.size());
        assertEquals(guildBRoleId, guildBList.get(0).targetId());
    }

    @Test
    @DisplayName("UC-001 A3, BR-003, BR-006: Remove existing Exemption by (targetType, targetId) without affecting other Guild")
    void removeExemptionScopedToGuild() {
        long sharedChannelId = 4020L;
        fakeDiscord.registerChannelName(sharedChannelId, ChannelLabelFormatter.DISCORD_OBFUSCATED_NAME);

        exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.CHANNEL, sharedChannelId);
        exemptionService.addExemption(GUILD_B, ADMIN_B, ExemptionTargetType.CHANNEL, sharedChannelId);

        ExemptionView removed = exemptionService.removeExemption(GUILD_A, ADMIN_A, ExemptionTargetType.CHANNEL, sharedChannelId);
        assertEquals("Hidden Channel (" + sharedChannelId + ")", removed.displayLabel());

        assertTrue(exemptionRepository.findByGuildAndTarget(GUILD_A, ExemptionTargetType.CHANNEL, sharedChannelId).isEmpty());
        assertTrue(exemptionRepository.findByGuildAndTarget(GUILD_B, ExemptionTargetType.CHANNEL, sharedChannelId).isPresent());
    }

    @Test
    @DisplayName("UC-001 A4: Reject removal of non-existent Exemption without modifying other rows")
    void removeNonExistentExemptionRejected() {
        long existingRole = 3010L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, existingRole,
                new TargetLookupResult(true, false, "@VIP"));
        exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, existingRole);

        assertThrows(IllegalStateException.class,
                () -> exemptionService.removeExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, 99999L));

        assertEquals(1L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A5, BR-002: Reject invalid target, non-bot user for Bot type, and moderation bot itself")
    void rejectInvalidTargetsAndSelfBot() {
        long invalidRoleId = 3050L;
        long humanUserId = 5050L;
        long selfBotId = 5051L;

        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, invalidRoleId,
                new TargetLookupResult(false, false, "Unknown Role"));
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.BOT, humanUserId,
                new TargetLookupResult(false, false, "HumanUser"));
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.BOT, selfBotId,
                new TargetLookupResult(false, true, "SystemOneModeration"));

        assertThrows(IllegalArgumentException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, invalidRoleId));
        assertThrows(IllegalArgumentException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.BOT, humanUserId));
        assertThrows(IllegalArgumentException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.BOT, selfBotId));

        // Failure Postcondition: zero rows created
        assertEquals(0L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A6, BR-004: Reject duplicate Exemption for same Guild, targetType, and targetId")
    void rejectDuplicateExemption() {
        long roleId = 3060L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                new TargetLookupResult(true, false, "@Staff"));

        exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId);

        assertThrows(IllegalStateException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId));
        assertEquals(1L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A7, BR-005: Allow exactly 100 Exemptions per Guild and reject the 101st")
    void enforceMaximum100ExemptionsBoundary() {
        for (int i = 1; i <= ExemptionManagementService.MAX_EXEMPTIONS_PER_GUILD; i++) {
            long roleId = 6000L + i;
            fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                    new TargetLookupResult(true, false, "@Role" + i));
            exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId);
        }
        assertEquals(100L, exemptionRepository.countByGuildId(GUILD_A));

        long overflowRoleId = 7001L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, overflowRoleId,
                new TargetLookupResult(true, false, "@Role101"));

        assertThrows(IllegalStateException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, overflowRoleId));
        assertEquals(100L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A8: Abort without modifying data when Discord authorization lookup fails")
    void abortOnDiscordAuthorizationFailure() {
        long roleId = 3080L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                new TargetLookupResult(true, false, "@Role"));
        fakeDiscord.failNextAuthWith(new IllegalStateException("Discord HTTP 429 rate limited"));

        assertThrows(IllegalStateException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId));
        assertEquals(0L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A9: Abort without modifying data when Discord target lookup fails")
    void abortOnDiscordTargetLookupFailure() {
        long roleId = 3090L;
        fakeDiscord.failNextLookupWith(new IllegalStateException("Discord Gateway timeout"));

        assertThrows(IllegalStateException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId));
        assertEquals(0L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A10: Revert newly stored Exemption when Discord confirmation delivery fails")
    void rollbackAddOnConfirmationDeliveryFailure() {
        long roleId = 3100L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                new TargetLookupResult(true, false, "@AtomicRole"));

        assertThrows(ConfirmationDeliveryException.class,
                () -> exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId, msg -> {
                    throw new IllegalStateException("Discord HTTP 429 rate limited on confirmation");
                }));

        // Failure Postcondition: rolled back — zero persisted Exemptions
        assertEquals(0L, exemptionRepository.countByGuildId(GUILD_A));
    }

    @Test
    @DisplayName("UC-001 A3 step 3: Revert Exemption deletion when Discord confirmation delivery fails")
    void rollbackRemoveOnConfirmationDeliveryFailure() {
        long roleId = 3101L;
        fakeDiscord.registerTarget(GUILD_A, ExemptionTargetType.ROLE, roleId,
                new TargetLookupResult(true, false, "@KeepOnFailure"));
        exemptionService.addExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId);

        assertThrows(ConfirmationDeliveryException.class,
                () -> exemptionService.removeExemption(GUILD_A, ADMIN_A, ExemptionTargetType.ROLE, roleId, msg -> {
                    throw new IllegalStateException("Discord HTTP 503 on removal confirmation");
                }));

        // Failure Postcondition: deletion rolled back — Exemption remains persisted
        assertTrue(exemptionRepository.findByGuildAndTarget(GUILD_A, ExemptionTargetType.ROLE, roleId).isPresent());
        assertEquals(1L, exemptionRepository.countByGuildId(GUILD_A));
    }
}
