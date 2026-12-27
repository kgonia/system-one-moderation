package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.BufferedMessage;

import java.util.List;

// NFR-012: Pluggable volatile Context Buffer port (RAM/Caffeine in v1.0, swappable to volatile Redis).
public interface ContextBufferPort {
    List<BufferedMessage> getRecentMessages(long guildId, long channelId);
    void recordMessage(long guildId, long channelId, BufferedMessage message);
    void updateMessage(long guildId, long channelId, BufferedMessage updated);
}
