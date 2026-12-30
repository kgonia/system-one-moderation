package org.systemonemoderation;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.jboss.logmanager.ExtLogRecord;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.systemonemoderation.adapter.ai.media.OpenAiMediaClassifierAdapter;
import org.systemonemoderation.application.GuildConfigurationService;
import org.systemonemoderation.application.InstanceBootstrapService;
import org.systemonemoderation.application.InstanceConfig;
import org.systemonemoderation.application.InstanceConfig.BootstrapConfig;
import org.systemonemoderation.application.InstanceConfig.ContextBufferConfig;
import org.systemonemoderation.application.InstanceConfig.DecisionEngineConfig;
import org.systemonemoderation.application.InstanceConfig.DiscordConfig;
import org.systemonemoderation.application.InstanceConfig.MediaClassifierConfig;
import org.systemonemoderation.application.InstanceConfig.PurgeConfig;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.port.BlockedDomainRepository;
import org.systemonemoderation.domain.port.GuildRepository;
import org.systemonemoderation.testsupport.FakeDiscordModerationPort;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for UC-003: Configure Instance Settings (real PostgreSQL via Dev Services + Flyway + jOOQ + Service).
 */
@QuarkusTest
@Tag("UC-003")
@DisplayName("UC-003: Configure Instance Settings")
class UC003ConfigureInstanceSettingsTest {

    private static final long EXISTING_GUILD_ID = 130_000_000_000_000_001L;
    private static final long EXISTING_ADMIN_ID = 230_000_000_000_000_001L;

    private static final String DUMMY_DISCORD_TOKEN = "synthetic-discord-token-value-991";
    private static final String DUMMY_DECISION_KEY = "synthetic-decision-key-value-992";
    private static final String DUMMY_MEDIA_KEY = "synthetic-media-key-value-993";

    @Inject
    InstanceConfig injectedConfig;

    @Inject
    BlockedDomainRepository blockedDomainRepository;

    @Inject
    GuildConfigurationService guildConfigService;

    @Inject
    GuildRepository guildRepository;

    @Inject
    FakeDiscordModerationPort fakeDiscord;

    @Inject
    DSLContext dsl;

    private Logger bootstrapLogger;
    private CapturingLogHandler logHandler;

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
        fakeDiscord.grantAdmin(EXISTING_GUILD_ID, EXISTING_ADMIN_ID);

        bootstrapLogger = Logger.getLogger(InstanceBootstrapService.class.getName());
        logHandler = new CapturingLogHandler();
        bootstrapLogger.addHandler(logHandler);
    }

    @AfterEach
    void tearDown() {
        if (bootstrapLogger != null && logHandler != null) {
            bootstrapLogger.removeHandler(logHandler);
        }
    }

    @Test
    @DisplayName("UC-003 Main Success Scenario, BR-001, BR-003, BR-004, BR-005, FR-007, C-003, C-004, NFR-006: Valid settings activate Media Classifier, seed unique lowercase global domains without altering Guild settings, and redact secrets")
    void validConfigurationBootstrapsWithMediaClassifierAndSeedsGlobalDomains() {
        GuildConfig beforeGuild = seedExistingGuildWithBlockedDomain();

        InstanceConfig cfg = validConfigBuilder()
                .decisionBaseUrl("https://eu.jev.example.com/v1")
                .decisionModel("jev-1.16.0")
                .mediaApiKey(Optional.of(DUMMY_MEDIA_KEY))
                .globalBlockedDomains(Optional.of("  Phish-One.Example , PHISH-ONE.EXAMPLE, https://Scam-Two.Example/login, bad.example. "))
                .build();

        OpenAiMediaClassifierAdapter mediaAdapter = new OpenAiMediaClassifierAdapter(cfg);
        assertTrue(mediaAdapter.isEnabled(), "BR-003 / C-004: Media Classifier must activate when credentials are supplied");

        InstanceBootstrapService service = new InstanceBootstrapService(cfg, blockedDomainRepository, mediaAdapter);
        service.validateAndBootstrap();

        // Postcondition / BR-004: read back persisted global_blocked_domain rows from PostgreSQL
        List<Record> rows = fetchGlobalBlockedDomains();
        assertEquals(3, rows.size());
        assertEquals(
                List.of("bad.example", "phish-one.example", "scam-two.example"),
                rows.stream().map(r -> r.get("domain", String.class)).toList()
        );
        for (Record row : rows) {
            assertEquals(Boolean.TRUE, row.get("enabled", Boolean.class));
            OffsetDateTime createdAt = row.get("created_at", OffsetDateTime.class);
            OffsetDateTime updatedAt = row.get("updated_at", OffsetDateTime.class);
            assertNotNull(createdAt);
            assertNotNull(updatedAt);
            assertFalse(updatedAt.isBefore(createdAt));
        }

        // BR-004: Idempotent re-seeding preserves uniqueness
        service.validateAndBootstrap();
        assertEquals(3, fetchGlobalBlockedDomains().size());

        // BR-004: Existing Guild-specific configuration and blocked domains remain untouched
        GuildConfig afterGuild = guildRepository.findByGuildId(EXISTING_GUILD_ID).orElseThrow();
        assertEquals(beforeGuild.shadowModeEnabled(), afterGuild.shadowModeEnabled());
        assertEquals(beforeGuild.highConfidenceThreshold(), afterGuild.highConfidenceThreshold());
        assertEquals(beforeGuild.retentionDays(), afterGuild.retentionDays());
        assertEquals(1, blockedDomainRepository.findByGuildId(EXISTING_GUILD_ID).size());
        assertEquals("guild-only.example", blockedDomainRepository.findByGuildId(EXISTING_GUILD_ID).getFirst().domain());

        // BR-005 / NFR-006: Sanitized startup diagnostics recorded without secret values
        assertTrue(logHandler.hasInfoContaining("https://eu.jev.example.com/v1"));
        assertTrue(logHandler.hasInfoContaining("jev-1.16.0"));
        assertTrue(logHandler.hasInfoContaining("mediaClassifierEnabled=true"));
        assertNoSecretsInLogs();
    }

    @Test
    @DisplayName("UC-003 BR-001, FR-007, C-003, C-004: Default model identifiers match C-003/C-004 and custom Jev-compatible endpoints validate cleanly")
    void defaultModelsAndCustomJevEndpointValidate() {
        assertEquals("jev-1.16.0", injectedConfig.decisionEngine().model());
        assertEquals("omni-moderation-latest", injectedConfig.mediaClassifier().model());

        InstanceConfig customEndpointCfg = validConfigBuilder()
                .decisionBaseUrl("http://self-hosted-jev.internal:8080")
                .decisionModel("jev-custom-regional")
                .mediaApiKey(Optional.empty())
                .build();

        InstanceBootstrapService service = new InstanceBootstrapService(
                customEndpointCfg,
                blockedDomainRepository,
                new OpenAiMediaClassifierAdapter(customEndpointCfg)
        );
        service.validateAndBootstrap();
        assertTrue(logHandler.hasInfoContaining("http://self-hosted-jev.internal:8080"));
        assertTrue(logHandler.hasInfoContaining("jev-custom-regional"));
        assertNoSecretsInLogs();
    }

    @Test
    @DisplayName("UC-003 A1 step 2, BR-001, BR-005, NFR-006: Missing or malformed mandatory settings abort startup without leaking secrets or modifying storage")
    void missingOrMalformedMandatorySettingsAbortWithoutSecretsOrDbChanges() {
        GuildConfig beforeGuild = seedExistingGuildWithBlockedDomain();

        List<InstanceConfig> invalidConfigs = List.of(
                validConfigBuilder().discordBotToken(Optional.empty()).globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().discordBotToken(Optional.of("   ")).globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionBaseUrl("").globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionBaseUrl("/relative/path").globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionBaseUrl("ftp://jev.example.com").globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionBaseUrl("http://bad host:invalid").globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionModel("  ").globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionApiKey(Optional.empty()).globalBlockedDomains(Optional.of("abort-seed.example")).build(),
                validConfigBuilder().decisionApiKey(Optional.of("   ")).globalBlockedDomains(Optional.of("abort-seed.example")).build()
        );

        for (InstanceConfig invalidCfg : invalidConfigs) {
            logHandler.clear();
            InstanceBootstrapService service = new InstanceBootstrapService(
                    invalidCfg,
                    blockedDomainRepository,
                    new OpenAiMediaClassifierAdapter(invalidCfg)
            );

            RuntimeException ex = assertThrows(RuntimeException.class, service::validateAndBootstrap);
            assertNoSecretsInString(ex.getMessage());
            assertNoSecretsInLogs();
        }

        // Failure Postconditions: no global domain seeded, existing Guild configuration unchanged
        assertTrue(fetchGlobalBlockedDomains().isEmpty());
        GuildConfig afterGuild = guildRepository.findByGuildId(EXISTING_GUILD_ID).orElseThrow();
        assertEquals(beforeGuild.retentionDays(), afterGuild.retentionDays());
        assertEquals(beforeGuild.highConfidenceThreshold(), afterGuild.highConfidenceThreshold());
    }

    @Test
    @DisplayName("UC-003 A1 step 1, BR-001, BR-005: Missing or invalid mandatory settings log the offending configuration key names without secret values")
    void missingOrMalformedMandatorySettingsLogOffendingKeyNames() {
        assertAll(
                () -> assertLogsMissingOrInvalidKey(
                        validConfigBuilder().discordBotToken(Optional.empty()).build(),
                        "bot-token"
                ),
                () -> assertLogsMissingOrInvalidKey(
                        validConfigBuilder().decisionBaseUrl("ftp://jev.example.com").build(),
                        "base-url"
                ),
                () -> assertLogsMissingOrInvalidKey(
                        validConfigBuilder().decisionModel("").build(),
                        "model"
                ),
                () -> assertLogsMissingOrInvalidKey(
                        validConfigBuilder().decisionApiKey(Optional.empty()).build(),
                        "api-key"
                )
        );
    }

    @Test
    @DisplayName("UC-003 BR-002: Inclusive bootstrap default bounds (0..1, 1..365 days, 1..50 concurrency) are accepted")
    void validBootstrapDefaultBoundariesSucceed() {
        InstanceConfig minBounds = validConfigBuilder()
                .uncertainThreshold(new BigDecimal("0.0000"))
                .highThreshold(new BigDecimal("1.0000"))
                .retentionDays(1)
                .maxConcurrentAiRequests(1)
                .build();

        InstanceConfig maxBounds = validConfigBuilder()
                .uncertainThreshold(new BigDecimal("0.0000"))
                .highThreshold(new BigDecimal("0.0001"))
                .retentionDays(365)
                .maxConcurrentAiRequests(50)
                .build();

        new InstanceBootstrapService(minBounds, blockedDomainRepository, new OpenAiMediaClassifierAdapter(minBounds))
                .validateAndBootstrap();
        new InstanceBootstrapService(maxBounds, blockedDomainRepository, new OpenAiMediaClassifierAdapter(maxBounds))
                .validateAndBootstrap();

        assertNoSecretsInLogs();
    }

    @Test
    @DisplayName("UC-003 A2 step 2, BR-002, BR-005: Invalid bootstrap default bounds abort before modifying persistent storage or leaking secrets")
    void invalidBootstrapDefaultBoundsAbortWithoutModifyingPersistentStorage() {
        GuildConfig beforeGuild = seedExistingGuildWithBlockedDomain();

        List<InstanceConfig> invalidConfigs = List.of(
                validConfigBuilder().uncertainThreshold(new BigDecimal("0.5500")).highThreshold(new BigDecimal("0.5500"))
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().uncertainThreshold(new BigDecimal("0.8000")).highThreshold(new BigDecimal("0.5500"))
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().uncertainThreshold(new BigDecimal("-0.0001")).highThreshold(new BigDecimal("0.5500"))
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().uncertainThreshold(new BigDecimal("0.5500")).highThreshold(new BigDecimal("1.0001"))
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().retentionDays(0)
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().retentionDays(366)
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().maxConcurrentAiRequests(0)
                        .globalBlockedDomains(Optional.of("no-seed.example")).build(),
                validConfigBuilder().maxConcurrentAiRequests(51)
                        .globalBlockedDomains(Optional.of("no-seed.example")).build()
        );

        for (InstanceConfig invalidCfg : invalidConfigs) {
            logHandler.clear();
            InstanceBootstrapService service = new InstanceBootstrapService(
                    invalidCfg,
                    blockedDomainRepository,
                    new OpenAiMediaClassifierAdapter(invalidCfg)
            );

            RuntimeException ex = assertThrows(RuntimeException.class, service::validateAndBootstrap);
            assertNoSecretsInString(ex.getMessage());
            assertNoSecretsInLogs();
        }

        // Failure Postcondition / A2 step 2: no global domains seeded and existing Guild untouched
        assertTrue(fetchGlobalBlockedDomains().isEmpty());
        GuildConfig afterGuild = guildRepository.findByGuildId(EXISTING_GUILD_ID).orElseThrow();
        assertEquals(beforeGuild.retentionDays(), afterGuild.retentionDays());
        assertEquals(beforeGuild.maxConcurrentAiRequests(), afterGuild.maxConcurrentAiRequests());
    }

    @Test
    @DisplayName("UC-003 A2 step 1, BR-002, BR-005: Invalid bootstrap default bounds log which values violate allowed bounds")
    void invalidBootstrapDefaultBoundsLogViolatedBounds() {
        assertAll(
                () -> assertLogsBootstrapBoundViolation(
                        validConfigBuilder().uncertainThreshold(new BigDecimal("0.7000")).highThreshold(new BigDecimal("0.7000")).build(),
                        "threshold"
                ),
                () -> assertLogsBootstrapBoundViolation(
                        validConfigBuilder().retentionDays(366).build(),
                        "retention"
                ),
                () -> assertLogsBootstrapBoundViolation(
                        validConfigBuilder().maxConcurrentAiRequests(51).build(),
                        "concurrent"
                )
        );
    }

    @Test
    @DisplayName("UC-003 A3, BR-003, BR-004, BR-005: Omitting or leaving blank Media Classifier credentials starts in text-only mode, logs notice, and continues seeding")
    void omittingMediaClassifierCredentialsStartsInTextOnlyModeAndContinuesBootstrap() {
        for (Optional<String> missingKey : List.of(Optional.<String>empty(), Optional.of("   "))) {
            logHandler.clear();
            InstanceConfig textOnlyCfg = validConfigBuilder()
                    .mediaApiKey(missingKey)
                    .globalBlockedDomains(Optional.of("Text-Only-Phish.Example"))
                    .build();

            OpenAiMediaClassifierAdapter mediaAdapter = new OpenAiMediaClassifierAdapter(textOnlyCfg);
            assertFalse(mediaAdapter.isEnabled(), "BR-003: Media Classifier must stay disabled when credentials are omitted");

            InstanceBootstrapService service = new InstanceBootstrapService(
                    textOnlyCfg, blockedDomainRepository, mediaAdapter
            );
            service.validateAndBootstrap();

            // A3 step 1: Informational notice confirming text-only / disabled Media Classifier
            assertTrue(
                    logHandler.hasInfoContaining("mediaClassifierEnabled=false")
                            || logHandler.hasInfoContaining("text-only"),
                    "A3 step 1: Expected INFO log confirming text-only mode / disabled Media Classifier"
            );
            assertNoSecretsInLogs();
        }

        // A3 step 2: Use case continued at step 4 and seeded global blocked domain
        List<Record> rows = fetchGlobalBlockedDomains();
        assertEquals(1, rows.size());
        assertEquals("text-only-phish.example", rows.getFirst().get("domain", String.class));
    }

    private void assertLogsMissingOrInvalidKey(InstanceConfig invalidCfg, String expectedKeyToken) {
        logHandler.clear();
        InstanceBootstrapService service = new InstanceBootstrapService(
                invalidCfg,
                blockedDomainRepository,
                new OpenAiMediaClassifierAdapter(invalidCfg)
        );

        assertThrows(RuntimeException.class, service::validateAndBootstrap);
        assertTrue(
                logHandler.hasAnyMessageContaining(expectedKeyToken),
                "A1 step 1: Expected startup log entry naming invalid/missing key '" + expectedKeyToken
                        + "', captured logs: " + logHandler.messages()
        );
        assertNoSecretsInLogs();
    }

    private void assertLogsBootstrapBoundViolation(InstanceConfig invalidCfg, String expectedBoundToken) {
        logHandler.clear();
        InstanceBootstrapService service = new InstanceBootstrapService(
                invalidCfg,
                blockedDomainRepository,
                new OpenAiMediaClassifierAdapter(invalidCfg)
        );

        assertThrows(RuntimeException.class, service::validateAndBootstrap);
        assertTrue(
                logHandler.hasAnyMessageContaining(expectedBoundToken),
                "A2 step 1: Expected startup log entry naming violated bootstrap bound '" + expectedBoundToken
                        + "', captured logs: " + logHandler.messages()
        );
        assertNoSecretsInLogs();
    }

    private GuildConfig seedExistingGuildWithBlockedDomain() {
        guildConfigService.getOrInitialize(EXISTING_GUILD_ID);
        guildConfigService.updateSettings(
                EXISTING_GUILD_ID, EXISTING_ADMIN_ID, 999_001L, true,
                new BigDecimal("0.8800"), new BigDecimal("0.4400"),
                12, 8, 20, 7, 45
        );
        guildConfigService.addBlockedDomain(EXISTING_GUILD_ID, EXISTING_ADMIN_ID, "guild-only.example", "existing guild rule");
        return guildRepository.findByGuildId(EXISTING_GUILD_ID).orElseThrow();
    }

    private List<Record> fetchGlobalBlockedDomains() {
        return dsl.selectFrom(DSL.table(DSL.name("global_blocked_domain")))
                .orderBy(DSL.field(DSL.name("domain"), String.class).asc())
                .fetch();
    }

    private void assertNoSecretsInLogs() {
        for (String message : logHandler.messages()) {
            assertNoSecretsInString(message);
        }
    }

    private void assertNoSecretsInString(String text) {
        if (text == null) {
            return;
        }
        assertFalse(text.contains(DUMMY_DISCORD_TOKEN), "BR-005: Discord bot token leaked");
        assertFalse(text.contains(DUMMY_DECISION_KEY), "BR-005: Decision Engine API key leaked");
        assertFalse(text.contains(DUMMY_MEDIA_KEY), "BR-005: Media Classifier API key leaked");
    }

    private static TestConfigBuilder validConfigBuilder() {
        return new TestConfigBuilder();
    }

    private static final class CapturingLogHandler extends Handler {
        private final List<CapturedRecord> records = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            if (record == null) {
                return;
            }
            String formatted = (record instanceof ExtLogRecord ext)
                    ? ext.getFormattedMessage()
                    : String.valueOf(record.getMessage());
            records.add(new CapturedRecord(record.getLevel(), formatted == null ? "" : formatted));
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        void clear() {
            records.clear();
        }

        List<String> messages() {
            return records.stream().map(CapturedRecord::message).toList();
        }

        boolean hasInfoContaining(String token) {
            String lower = token.toLowerCase(Locale.ROOT);
            return records.stream()
                    .anyMatch(r -> r.level().intValue() >= Level.INFO.intValue()
                            && r.message().toLowerCase(Locale.ROOT).contains(lower));
        }

        boolean hasAnyMessageContaining(String token) {
            String lower = token.toLowerCase(Locale.ROOT);
            return records.stream()
                    .anyMatch(r -> r.message().toLowerCase(Locale.ROOT).contains(lower));
        }

        private record CapturedRecord(Level level, String message) {
        }
    }

    private static final class TestConfigBuilder {
        private boolean discordEnabled = true;
        private Optional<String> discordBotToken = Optional.of(DUMMY_DISCORD_TOKEN);
        private String decisionBaseUrl = "https://api.typesafe.ai";
        private String decisionModel = "jev-1.16.0";
        private Optional<String> decisionApiKey = Optional.of(DUMMY_DECISION_KEY);
        private String mediaBaseUrl = "https://api.openai.com";
        private String mediaModel = "omni-moderation-latest";
        private Optional<String> mediaApiKey = Optional.of(DUMMY_MEDIA_KEY);
        private boolean shadowModeEnabled = true;
        private boolean useGlobalBlocklist = true;
        private BigDecimal highThreshold = new BigDecimal("0.9200");
        private BigDecimal uncertainThreshold = new BigDecimal("0.5500");
        private int maxConcurrentAiRequests = 5;
        private int floodMaxMessages = 5;
        private int floodWindowSeconds = 10;
        private int maxMentionsPerMessage = 5;
        private int retentionDays = 30;
        private Optional<String> globalBlockedDomains = Optional.empty();

        TestConfigBuilder discordBotToken(Optional<String> token) {
            this.discordBotToken = token;
            return this;
        }

        TestConfigBuilder decisionBaseUrl(String baseUrl) {
            this.decisionBaseUrl = baseUrl;
            return this;
        }

        TestConfigBuilder decisionModel(String model) {
            this.decisionModel = model;
            return this;
        }

        TestConfigBuilder decisionApiKey(Optional<String> apiKey) {
            this.decisionApiKey = apiKey;
            return this;
        }

        TestConfigBuilder mediaApiKey(Optional<String> apiKey) {
            this.mediaApiKey = apiKey;
            return this;
        }

        TestConfigBuilder highThreshold(BigDecimal highThreshold) {
            this.highThreshold = highThreshold;
            return this;
        }

        TestConfigBuilder uncertainThreshold(BigDecimal uncertainThreshold) {
            this.uncertainThreshold = uncertainThreshold;
            return this;
        }

        TestConfigBuilder maxConcurrentAiRequests(int maxConcurrentAiRequests) {
            this.maxConcurrentAiRequests = maxConcurrentAiRequests;
            return this;
        }

        TestConfigBuilder retentionDays(int retentionDays) {
            this.retentionDays = retentionDays;
            return this;
        }

        TestConfigBuilder globalBlockedDomains(Optional<String> globalBlockedDomains) {
            this.globalBlockedDomains = globalBlockedDomains;
            return this;
        }

        InstanceConfig build() {
            DiscordConfig discord = new DiscordConfig() {
                @Override
                public boolean enabled() {
                    return discordEnabled;
                }

                @Override
                public Optional<String> botToken() {
                    return discordBotToken;
                }
            };
            DecisionEngineConfig decision = new DecisionEngineConfig() {
                @Override
                public String baseUrl() {
                    return decisionBaseUrl;
                }

                @Override
                public String model() {
                    return decisionModel;
                }

                @Override
                public Optional<String> apiKey() {
                    return decisionApiKey;
                }

                @Override
                public long connectTimeoutMs() {
                    return 500L;
                }

                @Override
                public long readTimeoutMs() {
                    return 1500L;
                }

                @Override
                public int globalMaxRps() {
                    return 75;
                }
            };
            MediaClassifierConfig media = new MediaClassifierConfig() {
                @Override
                public String baseUrl() {
                    return mediaBaseUrl;
                }

                @Override
                public String model() {
                    return mediaModel;
                }

                @Override
                public Optional<String> apiKey() {
                    return mediaApiKey;
                }

                @Override
                public long connectTimeoutMs() {
                    return 500L;
                }

                @Override
                public long readTimeoutMs() {
                    return 1500L;
                }
            };
            ContextBufferConfig buffer = new ContextBufferConfig() {
                @Override
                public long maxWeightBytes() {
                    return 33_554_432L;
                }

                @Override
                public int maxMessagesPerChannel() {
                    return 5;
                }

                @Override
                public int maxExcerptChars() {
                    return 500;
                }

                @Override
                public int ttlMinutes() {
                    return 15;
                }
            };
            BootstrapConfig bootstrap = new BootstrapConfig() {
                @Override
                public boolean shadowModeEnabled() {
                    return shadowModeEnabled;
                }

                @Override
                public boolean useGlobalBlocklist() {
                    return useGlobalBlocklist;
                }

                @Override
                public BigDecimal highConfidenceThreshold() {
                    return highThreshold;
                }

                @Override
                public BigDecimal uncertainConfidenceThreshold() {
                    return uncertainThreshold;
                }

                @Override
                public int maxConcurrentAiRequests() {
                    return maxConcurrentAiRequests;
                }

                @Override
                public int floodMaxMessages() {
                    return floodMaxMessages;
                }

                @Override
                public int floodWindowSeconds() {
                    return floodWindowSeconds;
                }

                @Override
                public int maxMentionsPerMessage() {
                    return maxMentionsPerMessage;
                }

                @Override
                public int retentionDays() {
                    return retentionDays;
                }

                @Override
                public Optional<String> globalBlockedDomains() {
                    return globalBlockedDomains;
                }
            };
            PurgeConfig purge = new PurgeConfig() {
                @Override
                public String cron() {
                    return "0 0 * * * ?";
                }

                @Override
                public int batchSize() {
                    return 500;
                }
            };
            return new InstanceConfig() {
                @Override
                public DiscordConfig discord() {
                    return discord;
                }

                @Override
                public DecisionEngineConfig decisionEngine() {
                    return decision;
                }

                @Override
                public MediaClassifierConfig mediaClassifier() {
                    return media;
                }

                @Override
                public ContextBufferConfig contextBuffer() {
                    return buffer;
                }

                @Override
                public BootstrapConfig bootstrap() {
                    return bootstrap;
                }

                @Override
                public PurgeConfig purge() {
                    return purge;
                }
            };
        }
    }
}
