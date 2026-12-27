package org.systemonemoderation.adapter.discord;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import org.jboss.logging.Logger;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.model.ExemptionTargetType;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.policy.ChannelLabelFormatter;
import org.systemonemoderation.domain.port.DiscordModerationPort;

import java.awt.Color;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

// ADR-002: JDA outbound adapter implementing DiscordModerationPort.
@ApplicationScoped
public class JdaDiscordModerationAdapter implements DiscordModerationPort {

    private static final Logger LOG = Logger.getLogger(JdaDiscordModerationAdapter.class);

    public static final String BTN_APPROVE_PREFIX = "som:approve:";
    public static final String BTN_PARDON_PREFIX = "som:pardon:";
    public static final String BTN_SAVE_EXCEPTION_PREFIX = "som:save_exc:";

    private final JdaLifecycleManager lifecycle;

    @Inject
    public JdaDiscordModerationAdapter(JdaLifecycleManager lifecycle) {
        this.lifecycle = lifecycle;
    }

    // UC-001 BR-001: Verify Discord Manage Server or Administrator permission.
    @Override
    public boolean hasGuildAdminPrivilege(long guildId, long userId) {
        Member member = fetchMember(guildId, userId);
        return member != null && (member.hasPermission(Permission.MANAGE_SERVER)
                || member.hasPermission(Permission.ADMINISTRATOR));
    }

    // UC-005 BR-001: Verify Discord Moderate Members, Manage Server, or Administrator permission.
    @Override
    public boolean hasGuildModeratorPrivilege(long guildId, long userId) {
        Member member = fetchMember(guildId, userId);
        return member != null && (member.hasPermission(Permission.MODERATE_MEMBERS)
                || member.hasPermission(Permission.MANAGE_SERVER)
                || member.hasPermission(Permission.ADMINISTRATOR));
    }

    // UC-001 BR-002 / BR-006: Validate Exemption target and render obfuscated/withheld channels safely.
    @Override
    public TargetLookupResult lookupExemptionTarget(long guildId, ExemptionTargetType targetType, long targetId) {
        JDA jda = lifecycle.jda().orElse(null);
        if (jda == null) {
            throw new IllegalStateException("Discord Gateway is not connected");
        }
        Guild guild = jda.getGuildById(guildId);
        if (guild == null) {
            throw new IllegalStateException("Guild not accessible through Discord");
        }
        return switch (targetType) {
            case ROLE -> {
                Role role = guild.getRoleById(targetId);
                if (role == null) {
                    yield new TargetLookupResult(false, false, "Unknown Role (" + targetId + ")");
                }
                yield new TargetLookupResult(true, false, "@" + role.getName());
            }
            case CHANNEL -> {
                GuildChannel channel = guild.getGuildChannelById(targetId);
                if (channel == null) {
                    // UC-001 BR-006: Withheld private channel metadata is accepted and rendered with masked label.
                    yield new TargetLookupResult(true, false, ChannelLabelFormatter.formatChannelLabel(targetId, null));
                }
                yield new TargetLookupResult(
                        true,
                        false,
                        ChannelLabelFormatter.formatChannelLabel(targetId, channel.getName())
                );
            }
            case BOT -> {
                if (jda.getSelfUser().getIdLong() == targetId) {
                    yield new TargetLookupResult(false, true, jda.getSelfUser().getName());
                }
                try {
                    User user = jda.retrieveUserById(targetId).complete();
                    if (user == null || !user.isBot()) {
                        yield new TargetLookupResult(false, false, "Non-bot user (" + targetId + ")");
                    }
                    yield new TargetLookupResult(true, false, user.getName());
                } catch (Exception e) {
                    yield new TargetLookupResult(false, false, "Unknown Bot (" + targetId + ")");
                }
            }
        };
    }

    // UC-001 BR-006: Resolve channel display label with obfuscated private channel fallback.
    @Override
    public String resolveChannelLabel(long guildId, long channelId) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return ChannelLabelFormatter.formatChannelLabel(channelId, null);
        }
        GuildChannel channel = guild.getGuildChannelById(channelId);
        return ChannelLabelFormatter.formatChannelLabel(channelId, channel == null ? null : channel.getName());
    }

    @Override
    public boolean isValidGuildTextChannel(long guildId, long channelId) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return false;
        }
        GuildChannel channel = guild.getGuildChannelById(channelId);
        // Accept visible message channels and withheld private channels (UC-001 BR-006).
        return channel == null || channel instanceof GuildMessageChannel;
    }

    @Override
    public boolean deleteMessage(long guildId, long channelId, long messageId) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return false;
        }
        GuildMessageChannel channel = guild.getChannelById(GuildMessageChannel.class, channelId);
        if (channel == null) {
            return false;
        }
        try {
            channel.deleteMessageById(messageId).complete();
            return true;
        } catch (Exception e) {
            LOG.warnf("Failed to delete message %d in guild %d: %s", messageId, guildId, e.getMessage());
            return false;
        }
    }

    // UC-006 BR-003: Execute deterministic member enforcement action through Discord.
    @Override
    public boolean executeMemberAction(long guildId, long userId, EscalationStep step, String reason) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return false;
        }
        try {
            return switch (step.actionType()) {
                case WARN, DELETE, MANUAL_REVIEW -> true;
                case TIMEOUT -> {
                    Member member = fetchMember(guildId, userId);
                    if (member == null) {
                        yield false;
                    }
                    member.timeoutFor(Duration.ofMinutes(step.timeoutDurationMinutes()))
                            .reason(reason)
                            .complete();
                    yield true;
                }
                case KICK -> {
                    Member member = fetchMember(guildId, userId);
                    if (member == null) {
                        yield false;
                    }
                    guild.kick(member).reason(reason).complete();
                    yield true;
                }
                case BAN -> {
                    guild.ban(User.fromId(userId), 0, TimeUnit.SECONDS).reason(reason).complete();
                    yield true;
                }
            };
        } catch (Exception e) {
            LOG.warnf("Discord action %s failed for user %d in guild %d: %s",
                    step.actionType().dbValue(), userId, guildId, e.getMessage());
            return false;
        }
    }

    @Override
    public boolean liftTimeout(long guildId, long userId) {
        Member member = fetchMember(guildId, userId);
        if (member == null) {
            return false;
        }
        try {
            member.removeTimeout().reason("System One Moderation: Pardoned by moderator").complete();
            return true;
        } catch (Exception e) {
            LOG.debugf("Could not lift timeout for user %d in guild %d: %s", userId, guildId, e.getMessage());
            return false;
        }
    }

    @Override
    public boolean sendDirectMessage(long userId, String message) {
        JDA jda = lifecycle.jda().orElse(null);
        if (jda == null) {
            return false;
        }
        try {
            User user = jda.retrieveUserById(userId).complete();
            if (user == null) {
                return false;
            }
            user.openPrivateChannel()
                    .flatMap(ch -> ch.sendMessage(message))
                    .complete();
            return true;
        } catch (Exception e) {
            LOG.debugf("Direct message could not be delivered to user %d: %s", userId, e.getMessage());
            return false;
        }
    }

    @Override
    public Optional<Long> postModerationLog(
            long guildId,
            long moderationLogChannelId,
            ViolationRecord record,
            boolean includeApproveButton,
            boolean includePardonButton,
            String note
    ) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return Optional.empty();
        }
        TextChannel logChannel = guild.getTextChannelById(moderationLogChannelId);
        if (logChannel == null) {
            return Optional.empty();
        }
        try {
            MessageEmbed embed = buildEmbed(record, note);
            var action = logChannel.sendMessageEmbeds(embed);
            List<Button> buttons = buildButtons(record.id(), includeApproveButton, includePardonButton, false);
            if (!buttons.isEmpty()) {
                action = action.setActionRow(buttons);
            }
            return Optional.of(action.complete().getIdLong());
        } catch (Exception e) {
            LOG.warnf("Failed to post Moderation Log in guild %d: %s", guildId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public boolean updateModerationLog(
            long guildId,
            long moderationLogChannelId,
            long moderationLogMessageId,
            ViolationRecord record,
            boolean offerSaveExceptionButton,
            String note
    ) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return false;
        }
        TextChannel logChannel = guild.getTextChannelById(moderationLogChannelId);
        if (logChannel == null) {
            return false;
        }
        try {
            MessageEmbed embed = buildEmbed(record, note);
            var action = logChannel.editMessageEmbedsById(moderationLogMessageId, embed);
            List<Button> buttons = buildButtons(record.id(), false, false, offerSaveExceptionButton);
            if (buttons.isEmpty()) {
                action = action.setComponents();
            } else {
                action = action.setActionRow(buttons);
            }
            action.complete();
            return true;
        } catch (Exception e) {
            LOG.warnf("Failed to update Moderation Log message %d in guild %d: %s",
                    moderationLogMessageId, guildId, e.getMessage());
            return false;
        }
    }

    private Member fetchMember(long guildId, long userId) {
        Guild guild = lifecycle.jda().map(j -> j.getGuildById(guildId)).orElse(null);
        if (guild == null) {
            return null;
        }
        Member cached = guild.getMemberById(userId);
        if (cached != null) {
            return cached;
        }
        try {
            return guild.retrieveMemberById(userId).complete();
        } catch (Exception e) {
            return null;
        }
    }

    private static MessageEmbed buildEmbed(ViolationRecord r, String note) {
        Color color = switch (r.status()) {
            case ENFORCED -> Color.RED;
            case PENDING_REVIEW -> Color.ORANGE;
            case PARDONED -> Color.GREEN;
            case SHADOW_LOGGED -> Color.CYAN;
        };
        EmbedBuilder eb = new EmbedBuilder()
                .setColor(color)
                .setTitle("Moderation Record #" + r.id() + " [" + r.status().dbValue() + "]")
                .addField("Member", "<@" + r.authorUserId() + ">", true)
                .addField("Channel", "<#" + r.channelId() + ">", true)
                .addField("Source", r.detectionSource().dbValue(), true)
                .addField("Category", r.violationCategory(), true)
                .addField("Zone", r.confidenceZone().dbValue(), true)
                .addField("Confidence", r.confidenceScore() == null ? "deterministic" : r.confidenceScore().toPlainString(), true)
                .addField("Excerpt", r.messageExcerpt(), false);
        if (r.appliedAction() != null) {
            eb.addField("Action", r.appliedAction().dbValue(), true);
        }
        if (r.reviewedByUserId() != null) {
            eb.addField("Reviewed By", "<@" + r.reviewedByUserId() + ">", true);
        }
        if (note != null && !note.isBlank()) {
            eb.setFooter(note);
        }
        return eb.build();
    }

    private static List<Button> buildButtons(
            Long violationId,
            boolean includeApprove,
            boolean includePardon,
            boolean includeSaveException
    ) {
        List<Button> buttons = new ArrayList<>();
        if (violationId == null) {
            return buttons;
        }
        if (includeApprove) {
            buttons.add(Button.danger(BTN_APPROVE_PREFIX + violationId, "Approve"));
        }
        if (includePardon) {
            buttons.add(Button.success(BTN_PARDON_PREFIX + violationId, "Pardon"));
        }
        if (includeSaveException) {
            buttons.add(Button.secondary(BTN_SAVE_EXCEPTION_PREFIX + violationId, "Save Guild Exception"));
        }
        return buttons;
    }
}
