package org.systemonemoderation.adapter.discord;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.interactions.commands.DefaultMemberPermissions;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandGroupData;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.requests.GatewayIntent;
import org.jboss.logging.Logger;
import org.systemonemoderation.application.InstanceBootstrapService;
import org.systemonemoderation.application.InstanceConfig;

import java.util.Optional;

// ADR-002: Manages JDA Gateway connection, auto-reconnect (NFR-010), and /mod slash commands.
@ApplicationScoped
public class JdaLifecycleManager {

    private static final Logger LOG = Logger.getLogger(JdaLifecycleManager.class);

    private final InstanceConfig config;
    private final InstanceBootstrapService bootstrapService;
    private final DiscordEventListener eventListener;
    private volatile JDA jda;

    @Inject
    public JdaLifecycleManager(
            InstanceConfig config,
            InstanceBootstrapService bootstrapService,
            DiscordEventListener eventListener
    ) {
        this.config = config;
        this.bootstrapService = bootstrapService;
        this.eventListener = eventListener;
    }

    void onStart(@Observes StartupEvent event) {
        if (!config.discord().enabled()) {
            LOG.info("Discord Gateway startup is disabled (som.discord.enabled=false)");
            return;
        }
        bootstrapService.validateAndBootstrap();
        String botToken = config.discord().botToken().orElse("");

        // C-008: Message Content Intent required for moderation; NFR-010: auto-reconnect enabled.
        this.jda = JDABuilder.createDefault(botToken)
                .enableIntents(
                        GatewayIntent.GUILD_MESSAGES,
                        GatewayIntent.MESSAGE_CONTENT,
                        GatewayIntent.GUILD_MEMBERS
                )
                .setAutoReconnect(true)
                .addEventListeners(eventListener)
                .build();

        registerSlashCommands(this.jda);
        LOG.info("JDA Discord Gateway initialized");
    }

    void onShutdown(@Observes ShutdownEvent event) {
        JDA current = this.jda;
        if (current != null) {
            current.shutdown();
            LOG.info("JDA Discord Gateway shut down");
        }
    }

    public Optional<JDA> jda() {
        return Optional.ofNullable(jda);
    }

    public boolean isConnected() {
        JDA current = this.jda;
        return current != null && current.getStatus() == JDA.Status.CONNECTED;
    }

    private void registerSlashCommands(JDA instance) {
        SubcommandGroupData configGroup = new SubcommandGroupData("config", "Configure Guild moderation settings")
                .addSubcommands(
                        new SubcommandData("view", "Show current Guild moderation settings"),
                        new SubcommandData("shadow-mode", "Toggle Shadow Mode for this Guild")
                                .addOption(OptionType.BOOLEAN, "enabled", "Enable or disable Shadow Mode", true),
                        new SubcommandData("set", "Update Guild moderation settings")
                                .addOption(OptionType.CHANNEL, "log-channel", "Moderation Log text channel", false)
                                .addOption(OptionType.BOOLEAN, "use-global-blocklist", "Apply Operator global blocklist", false)
                                .addOption(OptionType.NUMBER, "high-threshold", "High Confidence Zone threshold (0..1)", false)
                                .addOption(OptionType.NUMBER, "uncertain-threshold", "Uncertain Confidence Zone threshold (0..1)", false)
                                .addOption(OptionType.INTEGER, "max-concurrency", "Per-Guild concurrent AI limit (1..50)", false)
                                .addOption(OptionType.INTEGER, "retention-days", "Violation Record retention days (1..365)", false),
                        new SubcommandData("escalation", "Configure an escalation ladder step")
                                .addOption(OptionType.INTEGER, "threshold", "Active violation count threshold (1..100)", true)
                                .addOptions(new OptionData(OptionType.STRING, "action", "Enforcement action", true)
                                        .addChoice("Warn", "Warn")
                                        .addChoice("Delete", "Delete")
                                        .addChoice("Timeout", "Timeout")
                                        .addChoice("Kick", "Kick")
                                        .addChoice("Ban", "Ban")
                                        .addChoice("ManualReview", "ManualReview"))
                                .addOption(OptionType.BOOLEAN, "delete-message", "Delete offending message", true)
                                .addOption(OptionType.BOOLEAN, "notify-member", "Send templated DM notice", true)
                                .addOption(OptionType.INTEGER, "timeout-minutes", "Timeout minutes (Timeout only, 1..40320)", false)
                );

        SubcommandGroupData exemptionGroup = new SubcommandGroupData("exemption", "Manage Role, Channel, and Bot Exemptions")
                .addSubcommands(
                        new SubcommandData("add", "Add an Exemption")
                                .addOptions(new OptionData(OptionType.STRING, "type", "Target type", true)
                                        .addChoice("Role", "Role")
                                        .addChoice("Channel", "Channel")
                                        .addChoice("Bot", "Bot"))
                                .addOption(OptionType.STRING, "target-id", "Discord role, channel, or bot user ID", true),
                        new SubcommandData("list", "List stored Exemptions"),
                        new SubcommandData("remove", "Remove an Exemption")
                                .addOptions(new OptionData(OptionType.STRING, "type", "Target type", true)
                                        .addChoice("Role", "Role")
                                        .addChoice("Channel", "Channel")
                                        .addChoice("Bot", "Bot"))
                                .addOption(OptionType.STRING, "target-id", "Discord role, channel, or bot user ID", true)
                );

        SubcommandGroupData ruleGroup = new SubcommandGroupData("rule", "Manage natural-language Moderation Rules")
                .addSubcommands(
                        new SubcommandData("add", "Add a Moderation Rule")
                                .addOption(OptionType.STRING, "code", "Unique short rule code", true)
                                .addOption(OptionType.STRING, "description", "Natural-language rule description", true)
                                .addOption(OptionType.STRING, "template", "Optional deterministic DM template", false),
                        new SubcommandData("list", "List Moderation Rules"),
                        new SubcommandData("update", "Update or toggle a Moderation Rule")
                                .addOption(OptionType.STRING, "code", "Existing rule code", true)
                                .addOption(OptionType.STRING, "description", "Updated rule description", false)
                                .addOption(OptionType.STRING, "template", "Updated DM template", false)
                                .addOption(OptionType.BOOLEAN, "enabled", "Enable or disable the rule", false),
                        new SubcommandData("remove", "Remove a Moderation Rule")
                                .addOption(OptionType.STRING, "code", "Existing rule code", true)
                );

        SubcommandGroupData exceptionGroup = new SubcommandGroupData("exception", "Manage anonymized Guild Exceptions")
                .addSubcommands(
                        new SubcommandData("add", "Add an anonymized Guild Exception")
                                .addOption(OptionType.STRING, "example", "Anonymized acceptable phrasing (max 300 chars)", true)
                                .addOption(OptionType.STRING, "rationale", "Optional explanation", false)
                                .addOption(OptionType.INTEGER, "violation-id", "Optional Pardoned Violation Record ID", false),
                        new SubcommandData("list", "List Guild Exceptions"),
                        new SubcommandData("remove", "Remove a Guild Exception")
                                .addOption(OptionType.INTEGER, "id", "Guild Exception ID", true)
                );

        SubcommandGroupData domainGroup = new SubcommandGroupData("domain", "Manage Guild blocked phishing domains")
                .addSubcommands(
                        new SubcommandData("add", "Block a domain in this Guild")
                                .addOption(OptionType.STRING, "domain", "Domain name (e.g. bad-nitro.example)", true)
                                .addOption(OptionType.STRING, "reason", "Optional reason", false),
                        new SubcommandData("remove", "Unblock a domain in this Guild")
                                .addOption(OptionType.STRING, "domain", "Domain name", true)
                );

        instance.updateCommands().addCommands(
                Commands.slash("mod", "System One Moderation commands")
                        .setDefaultPermissions(DefaultMemberPermissions.enabledFor(Permission.MODERATE_MEMBERS))
                        .addSubcommandGroups(configGroup, exemptionGroup, ruleGroup, exceptionGroup, domainGroup)
        ).queue(
                ok -> LOG.info("Registered /mod slash commands with Discord"),
                err -> LOG.warnf("Failed to register /mod slash commands: %s", err.getMessage())
        );
    }
}
