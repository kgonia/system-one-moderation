package org.systemonemoderation.adapter.discord;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.events.message.MessageUpdateEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.components.text.TextInput;
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle;
import net.dv8tion.jda.api.interactions.modals.Modal;
import org.jboss.logging.Logger;
import org.systemonemoderation.application.ExemptionManagementService;
import org.systemonemoderation.application.ExemptionManagementService.ExemptionView;
import org.systemonemoderation.application.GuildConfigurationService;
import org.systemonemoderation.application.GuildConfigurationService.GuildConfigSummary;
import org.systemonemoderation.application.GuildExceptionService;
import org.systemonemoderation.application.GuildExceptionService.ExceptionSummary;
import org.systemonemoderation.application.MessageModerationService;
import org.systemonemoderation.application.ModerationReviewService;
import org.systemonemoderation.application.ModerationRuleService;
import org.systemonemoderation.application.ModerationRuleService.RuleSummary;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.model.GuildConfig;
import org.systemonemoderation.domain.model.GuildException;
import org.systemonemoderation.domain.model.IncomingMessage;
import org.systemonemoderation.domain.model.IncomingMessage.MediaAttachment;
import org.systemonemoderation.domain.model.ModerationRule;
import org.systemonemoderation.domain.model.ViolationRecord;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Inbound Discord Gateway event adapter routing messages, edits, slash commands, buttons, and modals.
 */
@ApplicationScoped
public class DiscordEventListener extends ListenerAdapter {

    private static final Logger LOG = Logger.getLogger(DiscordEventListener.class);
    private static final String MODAL_SAVE_EXC_PREFIX = "som:exc_modal:";

    private final MessageModerationService moderationService;
    private final GuildConfigurationService configurationService;
    private final ExemptionManagementService exemptionService;
    private final ModerationRuleService ruleService;
    private final GuildExceptionService exceptionService;
    private final ModerationReviewService reviewService;

    @Inject
    public DiscordEventListener(
            MessageModerationService moderationService,
            GuildConfigurationService configurationService,
            ExemptionManagementService exemptionService,
            ModerationRuleService ruleService,
            GuildExceptionService exceptionService,
            ModerationReviewService reviewService
    ) {
        this.moderationService = moderationService;
        this.configurationService = configurationService;
        this.exemptionService = exemptionService;
        this.ruleService = ruleService;
        this.exceptionService = exceptionService;
        this.reviewService = reviewService;
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent event) {
        if (!event.isFromGuild()) {
            return;
        }
        IncomingMessage incoming = toIncomingMessage(event.getMessage(), false);
        CompletableFuture.runAsync(() -> moderationService.moderate(incoming))
                .exceptionally(err -> {
                    LOG.warnf("Unhandled moderation error in guild %d: %s", incoming.guildId(), err.getMessage());
                    return null;
                });
    }

    // UC-002 (FR-004): Re-evaluate edited messages through the moderation pipeline.
    @Override
    public void onMessageUpdate(MessageUpdateEvent event) {
        if (!event.isFromGuild()) {
            return;
        }
        IncomingMessage incoming = toIncomingMessage(event.getMessage(), true);
        CompletableFuture.runAsync(() -> moderationService.moderate(incoming))
                .exceptionally(err -> {
                    LOG.warnf("Unhandled edit-moderation error in guild %d: %s", incoming.guildId(), err.getMessage());
                    return null;
                });
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        if (!event.isFromGuild() || event.getGuild() == null || !"mod".equals(event.getName())) {
            return;
        }
        event.deferReply(true).queue();
        long guildId = event.getGuild().getIdLong();
        long userId = event.getUser().getIdLong();
        String group = event.getSubcommandGroup();
        String sub = event.getSubcommandName();

        CompletableFuture.runAsync(() -> {
            try {
                String reply = dispatchSlashCommand(event, guildId, userId, group, sub);
                if (reply != null) {
                    event.getHook().sendMessage(reply).setEphemeral(true).queue(
                            null,
                            err -> LOG.warnf("Confirmation delivery failed for /mod %s %s in guild %d: %s",
                                    group, sub, guildId, err.getMessage())
                    );
                }
            } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
                event.getHook().sendMessage(e.getMessage()).setEphemeral(true).queue();
            } catch (Exception e) {
                LOG.warnf("Slash command /mod %s %s failed in guild %d: %s", group, sub, guildId, e.getMessage());
                event.getHook().sendMessage("Temporary error processing command. Please try again.").setEphemeral(true).queue();
            }
        });
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        if (!event.isFromGuild() || event.getGuild() == null) {
            return;
        }
        String id = event.getComponentId();
        long guildId = event.getGuild().getIdLong();
        long moderatorId = event.getUser().getIdLong();

        if (id.startsWith(JdaDiscordModerationAdapter.BTN_SAVE_EXCEPTION_PREFIX)) {
            long violationId = Long.parseLong(id.substring(JdaDiscordModerationAdapter.BTN_SAVE_EXCEPTION_PREFIX.length()));
            TextInput example = TextInput.create("example", "Anonymized acceptable phrasing (no usernames)", TextInputStyle.PARAGRAPH)
                    .setRequired(true)
                    .setMaxLength(GuildExceptionService.MAX_EXAMPLE_LENGTH)
                    .build();
            TextInput rationale = TextInput.create("rationale", "Optional rationale", TextInputStyle.SHORT)
                    .setRequired(false)
                    .setMaxLength(GuildExceptionService.MAX_RATIONALE_LENGTH)
                    .build();
            Modal modal = Modal.create(MODAL_SAVE_EXC_PREFIX + violationId, "Save Anonymized Guild Exception")
                    .addActionRow(example)
                    .addActionRow(rationale)
                    .build();
            event.replyModal(modal).queue();
            return;
        }

        if (id.startsWith(JdaDiscordModerationAdapter.BTN_APPROVE_PREFIX)
                || id.startsWith(JdaDiscordModerationAdapter.BTN_PARDON_PREFIX)) {
            event.deferReply(true).queue();
            boolean isApprove = id.startsWith(JdaDiscordModerationAdapter.BTN_APPROVE_PREFIX);
            long violationId = Long.parseLong(id.substring(
                    isApprove
                            ? JdaDiscordModerationAdapter.BTN_APPROVE_PREFIX.length()
                            : JdaDiscordModerationAdapter.BTN_PARDON_PREFIX.length()
            ));
            CompletableFuture.runAsync(() -> {
                try {
                    ViolationRecord result = isApprove
                            ? reviewService.approveFlag(guildId, moderatorId, violationId)
                            : reviewService.pardonViolation(guildId, moderatorId, violationId);
                    event.getHook().sendMessage("Violation Record #" + result.id() + " is now " + result.status().dbValue() + ".")
                            .setEphemeral(true).queue();
                } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
                    event.getHook().sendMessage(e.getMessage()).setEphemeral(true).queue();
                } catch (Exception e) {
                    LOG.warnf("Button interaction failed in guild %d: %s", guildId, e.getMessage());
                    event.getHook().sendMessage("Temporary error processing review action.").setEphemeral(true).queue();
                }
            });
        }
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent event) {
        if (!event.isFromGuild() || event.getGuild() == null) {
            return;
        }
        String modalId = event.getModalId();
        if (!modalId.startsWith(MODAL_SAVE_EXC_PREFIX)) {
            return;
        }
        event.deferReply(true).queue();
        long guildId = event.getGuild().getIdLong();
        long moderatorId = event.getUser().getIdLong();
        long violationId = Long.parseLong(modalId.substring(MODAL_SAVE_EXC_PREFIX.length()));
        String example = event.getValue("example") == null ? "" : event.getValue("example").getAsString();
        String rationale = event.getValue("rationale") == null ? null : event.getValue("rationale").getAsString();

        CompletableFuture.runAsync(() -> {
            try {
                GuildException saved = exceptionService.saveException(guildId, moderatorId, example, rationale, violationId);
                event.getHook().sendMessage("Saved anonymized Guild Exception #" + saved.id() + ".")
                        .setEphemeral(true).queue();
            } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
                event.getHook().sendMessage(e.getMessage()).setEphemeral(true).queue();
            }
        });
    }

    private String dispatchSlashCommand(
            SlashCommandInteractionEvent event,
            long guildId,
            long userId,
            String group,
            String sub
    ) {
        if (group == null || sub == null) {
            return "Unsupported command.";
        }
        return switch (group) {
            case "config" -> handleConfigCommand(event, guildId, userId, sub);
            case "exemption" -> handleExemptionCommand(event, guildId, userId, sub);
            case "rule" -> handleRuleCommand(event, guildId, userId, sub);
            case "exception" -> handleExceptionCommand(event, guildId, userId, sub);
            case "domain" -> handleDomainCommand(event, guildId, userId, sub);
            default -> "Unknown subcommand group: " + group;
        };
    }

    private String handleConfigCommand(SlashCommandInteractionEvent event, long guildId, long userId, String sub) {
        return switch (sub) {
            case "view" -> {
                GuildConfigSummary s = configurationService.viewConfiguration(guildId, userId);
                GuildConfig c = s.config();
                yield String.format(
                        "Guild Configuration:%n- Shadow Mode: %s%n- Moderation Log: %s%n- Global Blocklist: %s%n"
                                + "- Thresholds: High=%s, Uncertain=%s%n- Max AI Concurrency: %d%n"
                                + "- Flood: %d msgs / %ds, Max Mentions: %d%n- Retention: %d days%n"
                                + "- Escalation Steps: %d, Guild Blocked Domains: %d",
                        c.shadowModeEnabled(),
                        s.moderationLogChannelLabel(),
                        c.useGlobalBlocklist(),
                        c.highConfidenceThreshold(),
                        c.uncertainConfidenceThreshold(),
                        c.maxConcurrentAiRequests(),
                        c.floodMaxMessages(),
                        c.floodWindowSeconds(),
                        c.maxMentionsPerMessage(),
                        c.retentionDays(),
                        s.escalationSteps().size(),
                        s.blockedDomains().size()
                );
            }
            case "shadow-mode" -> {
                boolean enabled = event.getOption("enabled", true, OptionMapping::getAsBoolean);
                GuildConfig updated = configurationService.setShadowMode(guildId, userId, enabled);
                yield "Shadow Mode is now " + (updated.shadowModeEnabled() ? "ENABLED" : "DISABLED") + ".";
            }
            case "set" -> {
                Long logChannelId = event.getOption("log-channel") != null
                        ? event.getOption("log-channel").getAsChannel().getIdLong()
                        : null;
                Boolean useGlobal = event.getOption("use-global-blocklist") != null
                        ? event.getOption("use-global-blocklist").getAsBoolean()
                        : null;
                BigDecimal high = event.getOption("high-threshold") != null
                        ? BigDecimal.valueOf(event.getOption("high-threshold").getAsDouble())
                        : null;
                BigDecimal uncertain = event.getOption("uncertain-threshold") != null
                        ? BigDecimal.valueOf(event.getOption("uncertain-threshold").getAsDouble())
                        : null;
                Integer concurrency = event.getOption("max-concurrency") != null
                        ? event.getOption("max-concurrency").getAsInt()
                        : null;
                Integer retention = event.getOption("retention-days") != null
                        ? event.getOption("retention-days").getAsInt()
                        : null;
                GuildConfig updated = configurationService.updateSettings(
                        guildId, userId, logChannelId, useGlobal, high, uncertain, concurrency, null, null, null, retention
                );
                yield "Updated Guild configuration (High=" + updated.highConfidenceThreshold()
                        + ", Uncertain=" + updated.uncertainConfidenceThreshold()
                        + ", Retention=" + updated.retentionDays() + "d).";
            }
            case "escalation" -> {
                int threshold = event.getOption("threshold").getAsInt();
                ActionType action = ActionType.fromDbValue(event.getOption("action").getAsString());
                boolean deleteMessage = event.getOption("delete-message").getAsBoolean();
                boolean notifyMember = event.getOption("notify-member").getAsBoolean();
                Integer timeout = event.getOption("timeout-minutes") != null
                        ? event.getOption("timeout-minutes").getAsInt()
                        : null;
                configurationService.configureEscalationStep(
                        guildId, userId, threshold, action, deleteMessage, timeout, notifyMember
                );
                yield "Configured escalation step at threshold " + threshold + " -> " + action.dbValue() + ".";
            }
            default -> "Unknown config subcommand.";
        };
    }

    private String handleExemptionCommand(SlashCommandInteractionEvent event, long guildId, long userId, String sub) {
        return switch (sub) {
            case "add" -> {
                ExemptionTargetType type = ExemptionTargetType.fromDbValue(event.getOption("type").getAsString());
                long targetId = parseSnowflake(event.getOption("target-id").getAsString());
                ExemptionView view = exemptionService.addExemption(guildId, userId, type, targetId);
                yield "Added " + view.targetType().dbValue() + " Exemption: "
                        + view.displayLabel() + " (" + view.targetId() + ").";
            }
            case "list" -> {
                List<ExemptionView> list = exemptionService.listExemptions(guildId, userId);
                if (list.isEmpty()) {
                    yield "No Exemptions are configured for this Guild.";
                }
                yield "Exemptions (" + list.size() + "/" + ExemptionManagementService.MAX_EXEMPTIONS_PER_GUILD + "):\n"
                        + list.stream()
                        .map(e -> "- [" + e.targetType().dbValue() + "] " + e.displayLabel() + " (" + e.targetId() + ")")
                        .collect(Collectors.joining("\n"));
            }
            case "remove" -> {
                ExemptionTargetType type = ExemptionTargetType.fromDbValue(event.getOption("type").getAsString());
                long targetId = parseSnowflake(event.getOption("target-id").getAsString());
                ExemptionView view = exemptionService.removeExemption(guildId, userId, type, targetId);
                yield "Removed " + view.targetType().dbValue() + " Exemption: "
                        + view.displayLabel() + " (" + view.targetId() + ").";
            }
            default -> "Unknown exemption subcommand.";
        };
    }

    private String handleRuleCommand(SlashCommandInteractionEvent event, long guildId, long userId, String sub) {
        return switch (sub) {
            case "add" -> {
                String code = event.getOption("code").getAsString();
                String description = event.getOption("description").getAsString();
                String template = event.getOption("template") != null ? event.getOption("template").getAsString() : null;
                ModerationRule saved = ruleService.addRule(guildId, userId, code, description, template);
                yield "Added Moderation Rule `" + saved.code() + "` (enabled).";
            }
            case "list" -> {
                RuleSummary s = ruleService.listRules(guildId, userId);
                if (s.rules().isEmpty()) {
                    yield "No Moderation Rules are configured for this Guild.";
                }
                yield "Moderation Rules (active: " + s.enabledCount() + "/" + ModerationRuleService.MAX_ENABLED_RULES
                        + ", " + s.enabledCharCount() + "/" + ModerationRuleService.MAX_ENABLED_CHARS + " chars):\n"
                        + s.rules().stream()
                        .map(r -> "- `" + r.code() + "` [" + (r.enabled() ? "enabled" : "disabled") + "]: " + r.description())
                        .collect(Collectors.joining("\n"));
            }
            case "update" -> {
                String code = event.getOption("code").getAsString();
                String description = event.getOption("description") != null ? event.getOption("description").getAsString() : null;
                String template = event.getOption("template") != null ? event.getOption("template").getAsString() : null;
                Boolean enabled = event.getOption("enabled") != null ? event.getOption("enabled").getAsBoolean() : null;
                ModerationRule updated = ruleService.updateRule(guildId, userId, code, description, template, enabled);
                yield "Updated Moderation Rule `" + updated.code() + "` (enabled=" + updated.enabled() + ").";
            }
            case "remove" -> {
                String code = event.getOption("code").getAsString();
                ruleService.removeRule(guildId, userId, code);
                yield "Removed Moderation Rule `" + code.trim().toLowerCase() + "`.";
            }
            default -> "Unknown rule subcommand.";
        };
    }

    private String handleExceptionCommand(SlashCommandInteractionEvent event, long guildId, long userId, String sub) {
        return switch (sub) {
            case "add" -> {
                String example = event.getOption("example").getAsString();
                String rationale = event.getOption("rationale") != null ? event.getOption("rationale").getAsString() : null;
                Long violationId = event.getOption("violation-id") != null ? event.getOption("violation-id").getAsLong() : null;
                GuildException saved = exceptionService.saveException(guildId, userId, example, rationale, violationId);
                yield "Saved Guild Exception #" + saved.id() + ".";
            }
            case "list" -> {
                ExceptionSummary s = exceptionService.listExceptions(guildId, userId);
                if (s.exceptions().isEmpty()) {
                    yield "No Guild Exceptions are stored for this Guild.";
                }
                yield "Guild Exceptions (" + s.exceptions().size() + "/" + GuildExceptionService.MAX_EXCEPTIONS_PER_GUILD
                        + ", " + s.totalChars() + "/" + GuildExceptionService.MAX_TOTAL_CHARS_PER_GUILD + " chars):\n"
                        + s.exceptions().stream()
                        .map(e -> "- #" + e.id() + ": " + e.exampleText())
                        .collect(Collectors.joining("\n"));
            }
            case "remove" -> {
                long id = event.getOption("id").getAsLong();
                exceptionService.removeException(guildId, userId, id);
                yield "Removed Guild Exception #" + id + ".";
            }
            default -> "Unknown exception subcommand.";
        };
    }

    private String handleDomainCommand(SlashCommandInteractionEvent event, long guildId, long userId, String sub) {
        return switch (sub) {
            case "add" -> {
                String domain = event.getOption("domain").getAsString();
                String reason = event.getOption("reason") != null ? event.getOption("reason").getAsString() : null;
                var saved = configurationService.addBlockedDomain(guildId, userId, domain, reason);
                yield "Blocked domain in this Guild: `" + saved.domain() + "`.";
            }
            case "remove" -> {
                String domain = event.getOption("domain").getAsString();
                configurationService.removeBlockedDomain(guildId, userId, domain);
                yield "Removed domain from Guild blocklist: `" + domain.trim().toLowerCase() + "`.";
            }
            default -> "Unknown domain subcommand.";
        };
    }

    private static IncomingMessage toIncomingMessage(Message msg, boolean edited) {
        OffsetDateTime now = OffsetDateTime.now();
        Member member = msg.getMember();
        Set<Long> roleIds = member == null
                ? Set.of()
                : member.getRoles().stream().map(Role::getIdLong).collect(Collectors.toSet());
        long accountDays = Math.max(0L, ChronoUnit.DAYS.between(msg.getAuthor().getTimeCreated(), now));
        long guildDays = (member != null && member.hasTimeJoined())
                ? Math.max(0L, ChronoUnit.DAYS.between(member.getTimeJoined(), now))
                : 0L;

        Message referenced = msg.getReferencedMessage();
        Long replyToId = referenced != null ? referenced.getIdLong() : null;
        String replyToExcerpt = referenced != null ? referenced.getContentDisplay() : null;

        List<MediaAttachment> attachments = msg.getAttachments().stream()
                .filter(att -> att.isImage() || isGif(att.getContentType(), att.getFileExtension()))
                .map(att -> new MediaAttachment(
                        att.getProxyUrl() != null ? att.getProxyUrl() : att.getUrl(),
                        att.getContentType(),
                        isGif(att.getContentType(), att.getFileExtension())
                ))
                .toList();

        int mentions = msg.getMentions().getUsers().size()
                + msg.getMentions().getRoles().size()
                + (msg.getMentions().mentionsEveryone() ? 1 : 0);

        return new IncomingMessage(
                msg.getGuild().getIdLong(),
                msg.getChannel().getIdLong(),
                msg.getChannel().getName(),
                msg.getIdLong(),
                msg.getAuthor().getIdLong(),
                msg.getAuthor().getName(),
                msg.getAuthor().isBot(),
                msg.getAuthor().getIdLong() == msg.getJDA().getSelfUser().getIdLong(),
                roleIds,
                accountDays,
                guildDays,
                msg.getContentRaw(),
                mentions,
                replyToId,
                replyToExcerpt,
                attachments,
                edited,
                Instant.now()
        );
    }

    private static boolean isGif(String contentType, String extension) {
        return (contentType != null && contentType.equalsIgnoreCase("image/gif"))
                || (extension != null && extension.equalsIgnoreCase("gif"));
    }

    private static long parseSnowflake(String raw) {
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isBlank()) {
            throw new IllegalArgumentException("Invalid Discord snowflake ID: " + raw);
        }
        return Long.parseLong(digits);
    }
}
