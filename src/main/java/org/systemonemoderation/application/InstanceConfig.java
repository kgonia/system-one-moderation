package org.systemonemoderation.application;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.math.BigDecimal;
import java.util.Optional;

@ConfigMapping(prefix = "som")
public interface InstanceConfig {

    DiscordConfig discord();
    DecisionEngineConfig decisionEngine();
    MediaClassifierConfig mediaClassifier();
    ContextBufferConfig contextBuffer();
    BootstrapConfig bootstrap();
    PurgeConfig purge();

    interface DiscordConfig {
        @WithDefault("true")
        boolean enabled();

        Optional<String> botToken();
    }

    interface DecisionEngineConfig {
        @WithDefault("https://api.typesafe.ai")
        String baseUrl();

        @WithDefault("jev-1.16.0")
        String model();

        Optional<String> apiKey();

        @WithDefault("500")
        long connectTimeoutMs();

        @WithDefault("1500")
        long readTimeoutMs();

        @WithDefault("75")
        int globalMaxRps();
    }

    interface MediaClassifierConfig {
        @WithDefault("https://api.openai.com")
        String baseUrl();

        @WithDefault("omni-moderation-latest")
        String model();

        Optional<String> apiKey();

        @WithDefault("500")
        long connectTimeoutMs();

        @WithDefault("1500")
        long readTimeoutMs();
    }

    interface BootstrapConfig {
        @WithDefault("true")
        boolean shadowModeEnabled();

        @WithDefault("true")
        boolean useGlobalBlocklist();

        @WithDefault("0.9200")
        BigDecimal highConfidenceThreshold();

        @WithDefault("0.5500")
        BigDecimal uncertainConfidenceThreshold();

        @WithDefault("5")
        int maxConcurrentAiRequests();

        @WithDefault("5")
        int floodMaxMessages();

        @WithDefault("10")
        int floodWindowSeconds();

        @WithDefault("5")
        int maxMentionsPerMessage();

        @WithDefault("30")
        int retentionDays();

        Optional<String> globalBlockedDomains();
    }

    interface ContextBufferConfig {
        @WithDefault("33554432")
        long maxWeightBytes();

        @WithDefault("5")
        int maxMessagesPerChannel();

        @WithDefault("500")
        int maxExcerptChars();

        @WithDefault("15")
        int ttlMinutes();
    }

    interface PurgeConfig {
        @WithDefault("0 0 * * * ?")
        String cron();

        @WithDefault("500")
        int batchSize();
    }
}
