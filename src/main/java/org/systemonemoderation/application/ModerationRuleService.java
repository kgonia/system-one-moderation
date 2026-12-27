package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.ModerationRuleRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * UC-008: Manage Moderation Rules (add, list, update/toggle, remove natural-language Guild rules).
 */
@ApplicationScoped
public class ModerationRuleService {

    public static final int MAX_ENABLED_RULES = 10;
    public static final int MAX_ENABLED_CHARS = 2500;
    public static final int MAX_FIELD_LENGTH = 500;
    private static final Pattern RULE_CODE_PATTERN = Pattern.compile("^[a-z0-9_-]{1,50}$");

    public record RuleSummary(
            List<ModerationRule> rules,
            int enabledCount,
            int enabledCharCount
    ) {
    }

    private final GuildConfigurationService guildConfigurationService;
    private final ModerationRuleRepository ruleRepository;
    private final DiscordModerationPort discordPort;

    @Inject
    public ModerationRuleService(
            GuildConfigurationService guildConfigurationService,
            ModerationRuleRepository ruleRepository,
            DiscordModerationPort discordPort
    ) {
        this.guildConfigurationService = guildConfigurationService;
        this.ruleRepository = ruleRepository;
        this.discordPort = discordPort;
    }

    @Transactional
    public ModerationRule addRule(
            long guildId,
            long actorUserId,
            String rawCode,
            String description,
            String notificationTemplate
    ) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);

        String code = normalizeCode(rawCode);
        validateTexts(description, notificationTemplate);

        if (ruleRepository.findByGuildAndCode(guildId, code).isPresent()) {
            throw new IllegalStateException("Moderation Rule code already exists in this Guild: " + code);
        }
        enforceActiveBudget(guildId, null, description.trim());

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return ruleRepository.insert(new ModerationRule(
                null,
                guildId,
                code,
                description.trim(),
                normalizeOptional(notificationTemplate),
                true,
                now,
                now
        ));
    }

    public RuleSummary listRules(long guildId, long actorUserId) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);
        List<ModerationRule> all = ruleRepository.findByGuildId(guildId);
        int enabledCount = 0;
        int enabledChars = 0;
        for (ModerationRule rule : all) {
            if (rule.enabled()) {
                enabledCount++;
                enabledChars += rule.description().length();
            }
        }
        return new RuleSummary(all, enabledCount, enabledChars);
    }

    @Transactional
    public ModerationRule updateRule(
            long guildId,
            long actorUserId,
            String rawCode,
            String newDescription,
            String newTemplate,
            Boolean newEnabled
    ) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);

        String code = normalizeCode(rawCode);
        ModerationRule existing = ruleRepository.findByGuildAndCode(guildId, code)
                .orElseThrow(() -> new IllegalStateException("Moderation Rule not found: " + code));

        String finalDescription = newDescription != null ? newDescription.trim() : existing.description();
        String finalTemplate = newTemplate != null ? normalizeOptional(newTemplate) : existing.notificationTemplate();
        boolean finalEnabled = newEnabled != null ? newEnabled : existing.enabled();

        validateTexts(finalDescription, finalTemplate);
        if (finalEnabled) {
            enforceActiveBudget(guildId, existing.id(), finalDescription);
        }

        return ruleRepository.update(new ModerationRule(
                existing.id(),
                guildId,
                code,
                finalDescription,
                finalTemplate,
                finalEnabled,
                existing.createdAt(),
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    // UC-008 BR-004: Remove rule safely while preserving historical Violation Records via SET NULL.
    @Transactional
    public void removeRule(long guildId, long actorUserId, String rawCode) {
        requireGuildAdmin(guildId, actorUserId);
        guildConfigurationService.getOrInitialize(guildId);
        String code = normalizeCode(rawCode);
        if (!ruleRepository.deleteByGuildAndCode(guildId, code)) {
            throw new IllegalStateException("Moderation Rule not found: " + code);
        }
    }

    // UC-008 BR-001: Normalize rule code to lowercase [a-z0-9_-]{1,50}.
    private String normalizeCode(String rawCode) {
        if (rawCode == null) {
            throw new IllegalArgumentException("Rule code is required");
        }
        String normalized = rawCode.trim().toLowerCase(Locale.ROOT);
        if (!RULE_CODE_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Rule code must be 1-50 lowercase alphanumeric, hyphen, or underscore characters");
        }
        return normalized;
    }

    // UC-008 BR-002: Enforce description (1..500) and optional notification template (<=500) lengths.
    private void validateTexts(String description, String notificationTemplate) {
        if (description == null || description.isBlank() || description.trim().length() > MAX_FIELD_LENGTH) {
            throw new IllegalArgumentException("Rule description must be between 1 and " + MAX_FIELD_LENGTH + " characters");
        }
        if (notificationTemplate != null && notificationTemplate.trim().length() > MAX_FIELD_LENGTH) {
            throw new IllegalArgumentException("Notification template must be at most " + MAX_FIELD_LENGTH + " characters");
        }
    }

    // UC-008 BR-003: Enforce per-Guild caps of max 10 enabled rules and 2,500 combined characters.
    private void enforceActiveBudget(long guildId, Long excludingRuleId, String candidateDescription) {
        List<ModerationRule> enabledRules = ruleRepository.findEnabledByGuildId(guildId);
        int count = 0;
        int chars = 0;
        for (ModerationRule rule : enabledRules) {
            if (excludingRuleId != null && excludingRuleId.equals(rule.id())) {
                continue;
            }
            count++;
            chars += rule.description().length();
        }
        if (count + 1 > MAX_ENABLED_RULES) {
            throw new IllegalStateException("Active Moderation Rule limit reached (" + MAX_ENABLED_RULES + " enabled rules)");
        }
        if (chars + candidateDescription.length() > MAX_ENABLED_CHARS) {
            throw new IllegalStateException("Active Moderation Rule character cap exceeded ("
                    + (chars + candidateDescription.length()) + "/" + MAX_ENABLED_CHARS + " chars)");
        }
    }

    private static String normalizeOptional(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    private void requireGuildAdmin(long guildId, long userId) {
        if (!discordPort.hasGuildAdminPrivilege(guildId, userId)) {
            throw new SecurityException("You need Manage Server or Administrator permission in this Guild");
        }
    }
}
