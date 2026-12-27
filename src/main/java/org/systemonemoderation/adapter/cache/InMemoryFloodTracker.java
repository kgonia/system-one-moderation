package org.systemonemoderation.adapter.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bounded volatile sliding-window tracker for Local Filter flood detection (UC-002 BR-003).
 */
@ApplicationScoped
public class InMemoryFloodTracker {

    private record AuthorKey(long guildId, long userId) {
    }

    private final Cache<AuthorKey, Deque<Instant>> windows = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofMinutes(10))
            .build();

    // UC-002 BR-003: Count messages sent by a Guild Member within the Guild's flood window.
    public int recordAndCount(long guildId, long userId, Instant now, int windowSeconds) {
        AuthorKey key = new AuthorKey(guildId, userId);
        Instant cutoff = now.minusSeconds(Math.max(1, windowSeconds));
        Deque<Instant> timestamps = windows.get(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            timestamps.addLast(now);
            return timestamps.size();
        }
    }
}
