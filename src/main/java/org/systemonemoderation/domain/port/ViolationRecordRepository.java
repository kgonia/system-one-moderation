package org.systemonemoderation.domain.port;

import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.ViolationRecord;
import org.systemonemoderation.domain.model.ViolationStatus;

import java.time.OffsetDateTime;
import java.util.Optional;

public interface ViolationRecordRepository {
    ViolationRecord insert(ViolationRecord record);
    Optional<ViolationRecord> findByGuildAndId(long guildId, long id);
    Optional<ViolationRecord> findByGuildAndLogMessageId(long guildId, long moderationLogMessageId);
    int countActiveEnforced(long guildId, long authorUserId, OffsetDateTime now);
    ViolationRecord updateEnforcement(
            long guildId,
            long id,
            ViolationStatus status,
            ActionType appliedAction,
            Long moderationLogMessageId
    );
    ViolationRecord updateReview(
            long guildId,
            long id,
            ViolationStatus status,
            long reviewedByUserId,
            OffsetDateTime reviewedAt
    );
    int detachAndDeleteExpiredBatch(OffsetDateTime now, int batchSize);
}
