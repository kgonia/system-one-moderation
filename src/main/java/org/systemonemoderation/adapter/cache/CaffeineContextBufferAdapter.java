package org.systemonemoderation.adapter.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.systemonemoderation.domain.model.BufferedMessage;
import org.systemonemoderation.domain.port.ContextBufferPort;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

// ADR-004: Bounded in-memory Caffeine Context Buffer keyed by (guild_id, channel_id).
@ApplicationScoped
public class CaffeineContextBufferAdapter implements ContextBufferPort {

    private record ChannelKey(long guildId, long channelId) {
    }

    private final Cache<ChannelKey, List<BufferedMessage>> cache;
    private final int maxMessagesPerChannel;
    private final int maxExcerptChars;

    public CaffeineContextBufferAdapter(
            @ConfigProperty(name = "som.context-buffer.max-weight-bytes", defaultValue = "33554432") long maxWeightBytes,
            @ConfigProperty(name = "som.context-buffer.max-messages-per-channel", defaultValue = "5") int maxMessagesPerChannel,
            @ConfigProperty(name = "som.context-buffer.max-excerpt-chars", defaultValue = "500") int maxExcerptChars,
            @ConfigProperty(name = "som.context-buffer.ttl-minutes", defaultValue = "15") int ttlMinutes
    ) {
        this.maxMessagesPerChannel = Math.max(1, maxMessagesPerChannel);
        this.maxExcerptChars = Math.max(50, maxExcerptChars);
        // UC-002 BR-004: Enforce global memory ceiling (default 32 MB) and 15-minute idle TTL.
        this.cache = Caffeine.newBuilder()
                .maximumWeight(Math.max(1024L * 1024L, maxWeightBytes))
                .weigher((ChannelKey key, List<BufferedMessage> list) -> {
                    int total = 128;
                    for (BufferedMessage msg : list) {
                        total += msg.approximateWeightBytes();
                    }
                    return total;
                })
                .expireAfterWrite(Duration.ofMinutes(Math.max(1, ttlMinutes)))
                .build();
    }

    // UC-002 BR-002: Isolate Context Buffer reads strictly by (guild_id, channel_id).
    @Override
    public List<BufferedMessage> getRecentMessages(long guildId, long channelId) {
        List<BufferedMessage> existing = cache.getIfPresent(new ChannelKey(guildId, channelId));
        return existing == null ? List.of() : List.copyOf(existing);
    }

    // UC-002 BR-004: Keep at most 5 truncated messages per channel strictly in volatile RAM.
    @Override
    public void recordMessage(long guildId, long channelId, BufferedMessage message) {
        BufferedMessage truncated = truncate(message);
        ChannelKey key = new ChannelKey(guildId, channelId);
        cache.asMap().compute(key, (k, existing) -> {
            List<BufferedMessage> updated = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
            updated.add(truncated);
            while (updated.size() > maxMessagesPerChannel) {
                updated.removeFirst();
            }
            return List.copyOf(updated);
        });
    }

    // UC-002 BR-004: Refresh buffered excerpt when an edited message is re-evaluated.
    @Override
    public void updateMessage(long guildId, long channelId, BufferedMessage updatedMessage) {
        BufferedMessage truncated = truncate(updatedMessage);
        ChannelKey key = new ChannelKey(guildId, channelId);
        cache.asMap().compute(key, (k, existing) -> {
            List<BufferedMessage> list = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
            boolean replaced = false;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).messageId() == truncated.messageId()) {
                    list.set(i, truncated);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                list.add(truncated);
                while (list.size() > maxMessagesPerChannel) {
                    list.removeFirst();
                }
            }
            return List.copyOf(list);
        });
    }

    private BufferedMessage truncate(BufferedMessage message) {
        String text = message.excerpt();
        if (text != null && text.length() > maxExcerptChars) {
            text = text.substring(0, maxExcerptChars);
        }
        return new BufferedMessage(
                message.messageId(),
                message.authorUserId(),
                message.authorLabel(),
                text,
                message.replyToMessageId(),
                message.timestamp()
        );
    }
}
