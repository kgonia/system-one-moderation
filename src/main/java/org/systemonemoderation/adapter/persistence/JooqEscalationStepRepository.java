package org.systemonemoderation.adapter.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.systemonemoderation.adapter.persistence.SchemaTables.EscalationStepTable;
import org.systemonemoderation.domain.model.ActionType;
import org.systemonemoderation.domain.model.EscalationStep;
import org.systemonemoderation.domain.port.EscalationStepRepository;

import java.util.List;

@ApplicationScoped
public class JooqEscalationStepRepository implements EscalationStepRepository {

    private final DSLContext dsl;

    @Inject
    public JooqEscalationStepRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<EscalationStep> findByGuildId(long guildId) {
        return dsl.selectFrom(EscalationStepTable.TABLE)
                .where(EscalationStepTable.GUILD_ID.eq(guildId))
                .orderBy(EscalationStepTable.VIOLATION_COUNT_THRESHOLD.asc())
                .fetch(this::map);
    }

    // UC-004 BR-003: Upsert escalation step by unique (guild_id, violation_count_threshold).
    @Override
    public EscalationStep upsert(EscalationStep step) {
        step.validate();
        Record record = dsl.insertInto(EscalationStepTable.TABLE)
                .set(EscalationStepTable.GUILD_ID, step.guildId())
                .set(EscalationStepTable.VIOLATION_COUNT_THRESHOLD, step.violationCountThreshold())
                .set(EscalationStepTable.ACTION_TYPE, step.actionType().dbValue())
                .set(EscalationStepTable.DELETE_MESSAGE, step.deleteMessage())
                .set(EscalationStepTable.TIMEOUT_DURATION_MINUTES, step.timeoutDurationMinutes())
                .set(EscalationStepTable.NOTIFY_MEMBER, step.notifyMember())
                .onConflict(EscalationStepTable.GUILD_ID, EscalationStepTable.VIOLATION_COUNT_THRESHOLD)
                .doUpdate()
                .set(EscalationStepTable.ACTION_TYPE, step.actionType().dbValue())
                .set(EscalationStepTable.DELETE_MESSAGE, step.deleteMessage())
                .set(EscalationStepTable.TIMEOUT_DURATION_MINUTES, step.timeoutDurationMinutes())
                .set(EscalationStepTable.NOTIFY_MEMBER, step.notifyMember())
                .returning(EscalationStepTable.ALL_FIELDS)
                .fetchOne();
        return map(record);
    }

    // UC-004 BR-001: Seed default escalation ladder when a Guild has no configured steps yet.
    @Override
    public void insertDefaultsIfEmpty(long guildId, List<EscalationStep> defaults) {
        boolean exists = dsl.fetchExists(
                dsl.selectOne().from(EscalationStepTable.TABLE)
                        .where(EscalationStepTable.GUILD_ID.eq(guildId))
        );
        if (!exists) {
            for (EscalationStep step : defaults) {
                upsert(step);
            }
        }
    }

    private EscalationStep map(Record r) {
        return new EscalationStep(
                r.get(EscalationStepTable.ID),
                r.get(EscalationStepTable.GUILD_ID),
                r.get(EscalationStepTable.VIOLATION_COUNT_THRESHOLD),
                ActionType.fromDbValue(r.get(EscalationStepTable.ACTION_TYPE)),
                Boolean.TRUE.equals(r.get(EscalationStepTable.DELETE_MESSAGE)),
                r.get(EscalationStepTable.TIMEOUT_DURATION_MINUTES),
                Boolean.TRUE.equals(r.get(EscalationStepTable.NOTIFY_MEMBER))
        );
    }
}
