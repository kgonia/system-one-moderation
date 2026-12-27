package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;
import org.systemonemoderation.domain.port.DiscordModerationPort;
import org.systemonemoderation.domain.port.GuildExceptionRepository;
import org.systemonemoderation.domain.port.ViolationRecordRepository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * UC-007: Manage Guild Exceptions (save anonymized pardon exceptions, list, remove).
 */
@ApplicationScoped
public class GuildExceptionService {

    public static final int MAX_EXCEPTIONS_PER_GUILD = 20;
    public static final int MAX_TOTAL_CHARS_PER_GUILD = 2000;
    public static final int MAX_EXAMPLE_LENGTH = 300;
    public static final int MAX_RATIONALE_LENGTH = 255;

    public record ExceptionSummary(
            List<GuildException> exceptions,
            int totalChars
    ) {
    }

    private final GuildConfigurationService guildConfigurationService;
    private final GuildExceptionRepository exceptionRepository;
    private final ViolationRecordRepository violationRecordRepository;
    private final DiscordModerationPort discordPort;

    @Inject
    public GuildExceptionService(
            GuildConfigurationService guildConfigurationService,
            GuildExceptionRepository exceptionRepository,
            ViolationRecordRepository violationRecordRepository,
            DiscordModerationPort discordPort
    ) {
        this.guildConfigurationService = guildConfigurationService;
        this.exceptionRepository = exceptionRepository;
        this.violationRecordRepository = violationRecordRepository;
        this.discordPort = discordPort;
    }

    // UC-007 BR-001: Persist anonymized Guild Exception without storing author_user_id.
    // UC-007 BR-002: Enforce 300-char example and 255-char rationale limits.
    // UC-007 BR-003: Enforce per-Guild caps of 20 exceptions and 2,000 combined characters.
    // UC-007 BR-004: Validate source Violation Record belongs to same Guild, is Pardoned, and unlinked.
    @Transactional
    public GuildException saveException(
            long guildId,
            long moderatorUserId,
            String exampleText,
            String rationale,
            Long sourceViolationRecordId
    ) {
        requireGuildModerator(guildId, moderatorUserId);
        guildConfigurationService.getOrInitialize(guildId);

        if (exampleText == null || exampleText.isBlank() || exampleText.trim().length() > MAX_EXAMPLE_LENGTH) {
            throw new IllegalArgumentException("Guild Exception example must be between 1 and " + MAX_EXAMPLE_LENGTH + " characters");
        }
        String cleanExample = exampleText.trim();
        String cleanRationale = (rationale == null || rationale.isBlank()) ? null : rationale.trim();
        if (cleanRationale != null && cleanRationale.length() > MAX_RATIONALE_LENGTH) {
            throw new IllegalArgumentException("Rationale must be at most " + MAX_RATIONALE_LENGTH + " characters");
        }

        if (sourceViolationRecordId != null) {
            ViolationRecord source = violationRecordRepository.findByGuildAndId(guildId, sourceViolationRecordId)
                    .orElseThrow(() -> new IllegalArgumentException("Source Violation Record not found in this Guild"));
            if (source.status() != ViolationStatus.PARDONED) {
                throw new IllegalArgumentException("Only a Pardoned Violation Record can originate a Guild Exception");
            }
            if (exceptionRepository.existsBySourceViolationRecordId(sourceViolationRecordId)) {
                throw new IllegalStateException("This Violation Record already originated a Guild Exception");
            }
        }

        List<GuildException> existing = exceptionRepository.findByGuildId(guildId);
        if (existing.size() >= MAX_EXCEPTIONS_PER_GUILD) {
            throw new IllegalStateException("Guild Exception limit reached (" + MAX_EXCEPTIONS_PER_GUILD + "). Remove an older exception first");
        }
        int currentChars = existing.stream().mapToInt(e -> e.exampleText().length()).sum();
        if (currentChars + cleanExample.length() > MAX_TOTAL_CHARS_PER_GUILD) {
            throw new IllegalStateException("Guild Exception character cap exceeded ("
                    + (currentChars + cleanExample.length()) + "/" + MAX_TOTAL_CHARS_PER_GUILD + " chars)");
        }

        return exceptionRepository.insert(new GuildException(
                null,
                guildId,
                sourceViolationRecordId,
                cleanExample,
                cleanRationale,
                moderatorUserId,
                OffsetDateTime.now(ZoneOffset.UTC)
        ));
    }

    public ExceptionSummary listExceptions(long guildId, long moderatorUserId) {
        requireGuildModerator(guildId, moderatorUserId);
        guildConfigurationService.getOrInitialize(guildId);
        List<GuildException> list = exceptionRepository.findByGuildId(guildId);
        int totalChars = list.stream().mapToInt(e -> e.exampleText().length()).sum();
        return new ExceptionSummary(list, totalChars);
    }

    @Transactional
    public void removeException(long guildId, long moderatorUserId, long exceptionId) {
        requireGuildModerator(guildId, moderatorUserId);
        guildConfigurationService.getOrInitialize(guildId);
        if (!exceptionRepository.deleteByGuildAndId(guildId, exceptionId)) {
            throw new IllegalStateException("Guild Exception not found: " + exceptionId);
        }
    }

    private void requireGuildModerator(long guildId, long userId) {
        if (!discordPort.hasGuildModeratorPrivilege(guildId, userId)) {
            throw new SecurityException("You need Moderate Members, Manage Server, or Administrator permission in this Guild");
        }
    }
}
