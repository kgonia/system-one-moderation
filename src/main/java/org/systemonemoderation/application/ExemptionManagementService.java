package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;
import org.systemonemoderation.domain.model.Exemption;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.DiscordModerationPort.TargetLookupResult;
import org.systemonemoderation.domain.port.ExemptionRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;

/**
 * UC-001: Manage Exemptions (add, list, remove Role/Channel/Bot Exemptions scoped to a Guild).
 */
@ApplicationScoped
public class ExemptionManagementService {

    private static final Logger LOG = Logger.getLogger(ExemptionManagementService.class);
    public static final int MAX_EXEMPTIONS_PER_GUILD = 100;

    public record ExemptionView(
            ExemptionTargetType targetType,
            long targetId,
            String displayLabel
    ) {
    }

    private final GuildConfigurationService guildConfigurationService;
    private final ExemptionRepository exemptionRepository;
    private final DiscordModerationPort discordPort;

    @Inject
    public ExemptionManagementService(
            GuildConfigurationService guildConfigurationService,
            ExemptionRepository exemptionRepository,
            DiscordModerationPort discordPort
    ) {
        this.guildConfigurationService = guildConfigurationService;
        this.exemptionRepository = exemptionRepository;
        this.discordPort = discordPort;
    }

    public ExemptionView addExemption(
            long guildId,
            long actorUserId,
            ExemptionTargetType targetType,
            long targetId
    ) {
        return addExemption(guildId, actorUserId, targetType, targetId, msg -> {});
    }

    // UC-001 BR-001: Verify Manage Server or Administrator privileges before managing Exemptions.
    // UC-001 BR-002: Reject invalid target types, non-guild targets, or the moderation bot itself.
    // UC-001 BR-004: Reject duplicate Exemptions for (guild, target_type, target_id).
    // UC-001 BR-005: Enforce maximum 100 Exemptions per Guild.
    @Transactional
    public ExemptionView addExemption(
            long guildId,
            long actorUserId,
            ExemptionTargetType targetType,
            long targetId,
            Consumer<String> confirmationSender
    ) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);

        TargetLookupResult lookup = discordPort.lookupExemptionTarget(guildId, targetType, targetId);
        if (lookup.selfBot()) {
            throw new IllegalArgumentException("The moderation bot ignores its own messages automatically and cannot be added as a Bot Exemption");
        }
        if (!lookup.valid()) {
            throw new IllegalArgumentException("Specified target is invalid for target type " + targetType.dbValue() + " in this Guild");
        }
        if (exemptionRepository.findByGuildAndTarget(guildId, targetType, targetId).isPresent()) {
            throw new IllegalStateException("The specified target is already exempt in this Guild");
        }
        if (exemptionRepository.countByGuildId(guildId) >= MAX_EXEMPTIONS_PER_GUILD) {
            throw new IllegalStateException("Exemption limit reached (" + MAX_EXEMPTIONS_PER_GUILD + "). Remove an existing Exemption first");
        }

        // UC-001 BR-003: Persist Exemption strictly scoped to the Guild.
        exemptionRepository.insert(new Exemption(
                null,
                guildId,
                targetType,
                targetId,
                actorUserId,
                OffsetDateTime.now(ZoneOffset.UTC)
        ));

        ExemptionView view = new ExemptionView(targetType, targetId, lookup.displayLabel());
        String confirmation = "Added " + view.targetType().dbValue() + " Exemption: "
                + view.displayLabel() + " (" + view.targetId() + ").";
        // UC-001 A10: Deliver confirmation atomically; rollback stored Exemption if Discord rejects or rate-limits.
        deliverConfirmationOrRollback(guildId, confirmationSender, confirmation);
        return view;
    }

    // UC-001 BR-003: List only Exemptions belonging to the Guild.
    // UC-001 BR-006: Resolve display labels defensively for obfuscated/withheld private channels.
    public List<ExemptionView> listExemptions(long guildId, long actorUserId) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);
        return exemptionRepository.findByGuildId(guildId).stream()
                .map(ex -> {
                    TargetLookupResult lookup = discordPort.lookupExemptionTarget(guildId, ex.targetType(), ex.targetId());
                    return new ExemptionView(ex.targetType(), ex.targetId(), lookup.displayLabel());
                })
                .toList();
    }

    public ExemptionView removeExemption(
            long guildId,
            long actorUserId,
            ExemptionTargetType targetType,
            long targetId
    ) {
        return removeExemption(guildId, actorUserId, targetType, targetId, msg -> {});
    }

    @Transactional
    public ExemptionView removeExemption(
            long guildId,
            long actorUserId,
            ExemptionTargetType targetType,
            long targetId,
            Consumer<String> confirmationSender
    ) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);

        if (exemptionRepository.findByGuildAndTarget(guildId, targetType, targetId).isEmpty()) {
            throw new IllegalStateException("No matching Exemption exists for this Guild");
        }
        // Resolve display label before deletion so lookup failures leave DB untouched (UC-001 A3).
        TargetLookupResult lookup = discordPort.lookupExemptionTarget(guildId, targetType, targetId);
        exemptionRepository.deleteByGuildAndTarget(guildId, targetType, targetId);

        ExemptionView view = new ExemptionView(targetType, targetId, lookup.displayLabel());
        String confirmation = "Removed " + view.targetType().dbValue() + " Exemption: "
                + view.displayLabel() + " (" + view.targetId() + ").";
        // UC-001 A3 step 3: Deliver removal confirmation atomically; rollback deletion on Discord delivery failure.
        deliverConfirmationOrRollback(guildId, confirmationSender, confirmation);
        return view;
    }

    private void deliverConfirmationOrRollback(long guildId, Consumer<String> confirmationSender, String message) {
        if (confirmationSender == null) {
            return;
        }
        try {
            confirmationSender.accept(message);
        } catch (RuntimeException e) {
            LOG.warnf("Discord confirmation delivery failed in guild %d; rolling back Exemption change (%s)",
                    guildId, e.getClass().getSimpleName());
            throw new ConfirmationDeliveryException("Failed to deliver Discord confirmation", e);
        }
    }

    private void requireGuildAdmin(long guildId, long userId) {
        if (!discordPort.hasGuildAdminPrivilege(guildId, userId)) {
            throw new SecurityException("You need Manage Server or Administrator permission in this Guild");
        }
    }
}
