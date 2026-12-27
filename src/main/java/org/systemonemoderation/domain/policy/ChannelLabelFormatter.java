package org.systemonemoderation.domain.policy;

public final class ChannelLabelFormatter {

    public static final String DISCORD_OBFUSCATED_NAME = "___hidden___";

    private ChannelLabelFormatter() {
    }

    // UC-001 BR-006: Detect Discord obfuscated or withheld private channel metadata.
    public static boolean isObfuscatedOrWithheld(String rawChannelName) {
        return rawChannelName == null
                || rawChannelName.isBlank()
                || DISCORD_OBFUSCATED_NAME.equals(rawChannelName.trim());
    }

    // UC-001 BR-006: Render masked fallback label for obfuscated or withheld private channels.
    // UC-002 BR-005: Substitute masked channel label in evaluation context without failing moderation.
    public static String formatChannelLabel(long channelId, String rawChannelName) {
        if (isObfuscatedOrWithheld(rawChannelName)) {
            return "Hidden Channel (" + channelId + ")";
        }
        return "#" + rawChannelName.trim();
    }
}
