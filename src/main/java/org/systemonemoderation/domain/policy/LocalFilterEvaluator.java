package org.systemonemoderation.domain.policy;

import org.systemonemoderation.domain.model.Exemption;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.IncomingMessage;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LocalFilterEvaluator {

    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)\\b((?:https?://)?(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/[^\\s]*)?)"
    );

    private LocalFilterEvaluator() {
    }

    public record LocalViolation(String category, String reason) {
    }

    // UC-002 BR-001: Ignore moderation bot's own messages and Guild Role, Channel, or Bot Exemptions.
    public static boolean isExempt(IncomingMessage message, List<Exemption> exemptions) {
        if (message.authorIsSelfBot()) {
            return true;
        }
        if (exemptions == null || exemptions.isEmpty()) {
            return false;
        }
        for (Exemption exemption : exemptions) {
            if (exemption.targetType() == ExemptionTargetType.CHANNEL
                    && exemption.targetId() == message.channelId()) {
                return true;
            }
            if (exemption.targetType() == ExemptionTargetType.BOT
                    && message.authorIsBot()
                    && exemption.targetId() == message.authorUserId()) {
                return true;
            }
            if (exemption.targetType() == ExemptionTargetType.ROLE
                    && message.authorRoleIds() != null
                    && message.authorRoleIds().contains(exemption.targetId())) {
                return true;
            }
        }
        return false;
    }

    // UC-002 BR-003: Check deterministic flood, excessive mentions, and Guild/global blocked domains.
    public static Optional<LocalViolation> evaluate(
            IncomingMessage message,
            GuildConfig config,
            int recentAuthorMessageCount,
            Set<String> blockedDomains
    ) {
        if (recentAuthorMessageCount > config.floodMaxMessages()) {
            return Optional.of(new LocalViolation(
                    "flood_spam",
                    "Exceeded " + config.floodMaxMessages() + " messages in " + config.floodWindowSeconds() + "s"
            ));
        }
        if (message.mentionCount() > config.maxMentionsPerMessage()) {
            return Optional.of(new LocalViolation(
                    "excessive_mentions",
                    "Exceeded " + config.maxMentionsPerMessage() + " mentions in a single message"
            ));
        }
        List<String> extractedDomains = extractDomains(message.content());
        for (String host : extractedDomains) {
            if (matchesBlockedDomain(host, blockedDomains)) {
                return Optional.of(new LocalViolation(
                        "blocked_domain",
                        "Matched blocked domain: " + host
                ));
            }
        }
        return Optional.empty();
    }

    public static List<String> extractDomains(String content) {
        List<String> hosts = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return hosts;
        }
        Matcher matcher = URL_PATTERN.matcher(content);
        while (matcher.find()) {
            String raw = matcher.group(1);
            String candidate = raw.toLowerCase(Locale.ROOT).startsWith("http") ? raw : "https://" + raw;
            try {
                URI uri = URI.create(candidate);
                String host = uri.getHost();
                if (host != null && !host.isBlank()) {
                    hosts.add(normalizeDomain(host));
                }
            } catch (IllegalArgumentException ignored) {
                // Malformed URL-like token is ignored by deterministic parser.
            }
        }
        return hosts;
    }

    public static int countLinks(String content) {
        return extractDomains(content).size();
    }

    // UC-003 BR-004: Normalize domains to lowercase hostnames without trailing dots.
    // UC-004 BR-005: Normalize Guild blocked domains to lowercase hostnames of at most 255 characters.
    public static String normalizeDomain(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Domain is required");
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            URI uri = URI.create(trimmed);
            trimmed = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        }
        while (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isBlank() || trimmed.length() > 255 || !trimmed.contains(".") || trimmed.contains(" ")) {
            throw new IllegalArgumentException("Invalid domain name: " + raw);
        }
        return trimmed;
    }

    private static boolean matchesBlockedDomain(String host, Set<String> blockedDomains) {
        if (blockedDomains == null || blockedDomains.isEmpty()) {
            return false;
        }
        if (blockedDomains.contains(host)) {
            return true;
        }
        for (String blocked : blockedDomains) {
            if (host.endsWith("." + blocked)) {
                return true;
            }
        }
        return false;
    }
}
