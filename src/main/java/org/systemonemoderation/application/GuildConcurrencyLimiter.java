package org.systemonemoderation.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Enforces per-Guild concurrent AI request caps (UC-002 BR-006) and global RPS throttling (NFR-003).
 */
@ApplicationScoped
public class GuildConcurrencyLimiter {

    private final ConcurrentHashMap<Long, AtomicInteger> activeByGuild = new ConcurrentHashMap<>();
    private final int globalMaxRps;
    private volatile long currentSecond = 0L;
    private final AtomicInteger currentSecondCount = new AtomicInteger(0);

    @Inject
    public GuildConcurrencyLimiter(InstanceConfig config) {
        this.globalMaxRps = Math.max(1, config.decisionEngine().globalMaxRps());
    }

    // UC-002 BR-006: Enforce configurable per-Guild concurrent AI evaluation ceiling.
    public boolean tryAcquireGuildPermit(long guildId, int maxConcurrent) {
        AtomicInteger counter = activeByGuild.computeIfAbsent(guildId, k -> new AtomicInteger(0));
        while (true) {
            int current = counter.get();
            if (current >= maxConcurrent) {
                return false;
            }
            if (counter.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    public void releaseGuildPermit(long guildId) {
        AtomicInteger counter = activeByGuild.get(guildId);
        if (counter != null) {
            counter.updateAndGet(v -> Math.max(0, v - 1));
        }
    }

    // NFR-003: Throttle aggregate outbound Decision Engine requests below configurable global RPS ceiling.
    public synchronized boolean tryAcquireGlobalRpsSlot() {
        long nowSec = System.currentTimeMillis() / 1000L;
        if (nowSec != currentSecond) {
            currentSecond = nowSec;
            currentSecondCount.set(0);
        }
        if (currentSecondCount.get() >= globalMaxRps) {
            return false;
        }
        currentSecondCount.incrementAndGet();
        return true;
    }
}
