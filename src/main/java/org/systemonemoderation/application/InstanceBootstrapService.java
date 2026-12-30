package org.systemonemoderation.application;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.policy.LocalFilterEvaluator;
import org.systemonemoderation.domain.port.BlockedDomainRepository;
import org.systemonemoderation.domain.port.MediaClassifierPort;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * UC-003: Validates instance configuration, activates optional Media Classifier, and seeds global blocked domains.
 */
@ApplicationScoped
public class InstanceBootstrapService {

    private static final Logger LOG = Logger.getLogger(InstanceBootstrapService.class);

    private final InstanceConfig config;
    private final BlockedDomainRepository blockedDomainRepository;
    private final MediaClassifierPort mediaClassifier;

    @Inject
    public InstanceBootstrapService(
            InstanceConfig config,
            BlockedDomainRepository blockedDomainRepository,
            MediaClassifierPort mediaClassifier
    ) {
        this.config = config;
        this.blockedDomainRepository = blockedDomainRepository;
        this.mediaClassifier = mediaClassifier;
    }

    void onStart(@Observes StartupEvent event) {
        validateAndBootstrap();
    }

    public void validateAndBootstrap() {
        validateMandatorySettings();
        validateBootstrapDefaults();
        seedGlobalBlockedDomains();

        // UC-003 BR-003: Activate optional Media Classifier only when credentials are supplied.
        // UC-003 BR-005: Log sanitized startup diagnostics without exposing any credentials.
        if (mediaClassifier.isEnabled()) {
            LOG.infof(
                    "System One Moderation configured: decisionEngineBaseUrl=%s, model=%s, mediaClassifierEnabled=%s",
                    config.decisionEngine().baseUrl(),
                    config.decisionEngine().model(),
                    true
            );
        } else {
            LOG.infof(
                    "System One Moderation configured in text-only mode (Media Classifier disabled): decisionEngineBaseUrl=%s, model=%s, mediaClassifierEnabled=%s",
                    config.decisionEngine().baseUrl(),
                    config.decisionEngine().model(),
                    false
            );
        }
    }

    // UC-003 BR-001: Require Discord credentials (when enabled), valid Decision Engine URL, model, and key.
    // UC-003 BR-005: Log missing or invalid configuration key names without exposing secret values.
    void validateMandatorySettings() {
        List<String> invalidKeys = new ArrayList<>();
        if (config.discord().enabled() && isBlank(config.discord().botToken().orElse(null))) {
            invalidKeys.add("som.discord.bot-token");
        }
        String baseUrl = config.decisionEngine().baseUrl();
        if (isBlank(baseUrl)) {
            invalidKeys.add("som.decision-engine.base-url");
        } else {
            try {
                URI uri = URI.create(baseUrl.trim());
                if (uri.getScheme() == null || uri.getHost() == null
                        || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))) {
                    invalidKeys.add("som.decision-engine.base-url");
                }
            } catch (IllegalArgumentException e) {
                invalidKeys.add("som.decision-engine.base-url");
            }
        }
        if (isBlank(config.decisionEngine().model())) {
            invalidKeys.add("som.decision-engine.model");
        }
        if (config.discord().enabled() && isBlank(config.decisionEngine().apiKey().orElse(null))) {
            invalidKeys.add("som.decision-engine.api-key");
        }
        if (!invalidKeys.isEmpty()) {
            String message = "Missing or invalid mandatory configuration key(s): " + String.join(", ", invalidKeys);
            LOG.error(message);
            throw new IllegalStateException(message);
        }
    }

    // UC-003 BR-002: Validate optional Guild bootstrap default bounds at startup.
    void validateBootstrapDefaults() {
        InstanceConfig.BootstrapConfig b = config.bootstrap();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        GuildConfig sample = new GuildConfig(
                0L,
                null,
                b.shadowModeEnabled(),
                b.useGlobalBlocklist(),
                b.highConfidenceThreshold(),
                b.uncertainConfidenceThreshold(),
                b.maxConcurrentAiRequests(),
                b.floodMaxMessages(),
                b.floodWindowSeconds(),
                b.maxMentionsPerMessage(),
                b.retentionDays(),
                now,
                now
        );
        try {
            sample.validate();
        } catch (IllegalArgumentException e) {
            LOG.errorf("Invalid Guild bootstrap default configuration: %s", e.getMessage());
            throw e;
        }
    }

    // UC-003 BR-004: Normalize and seed Operator-managed global blocked domains.
    void seedGlobalBlockedDomains() {
        String rawList = config.bootstrap().globalBlockedDomains().orElse("");
        if (rawList.isBlank()) {
            return;
        }
        int seeded = 0;
        for (String entry : rawList.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            String normalized = LocalFilterEvaluator.normalizeDomain(entry);
            blockedDomainRepository.upsertGlobalDomain(normalized, "Operator bootstrap seed", true);
            seeded++;
        }
        if (seeded > 0) {
            LOG.infof("Seeded %d Operator-managed global blocked domain(s)", seeded);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
