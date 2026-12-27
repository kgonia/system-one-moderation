package org.systemonemoderation.domain.model;

public record EscalationStep(
        Long id,
        long guildId,
        int violationCountThreshold,
        ActionType actionType,
        boolean deleteMessage,
        Integer timeoutDurationMinutes,
        boolean notifyMember
) {
    // UC-004 BR-003: Validate escalation threshold bounds and Timeout duration rule.
    public void validate() {
        if (violationCountThreshold < 1 || violationCountThreshold > 100) {
            throw new IllegalArgumentException("violationCountThreshold must be between 1 and 100");
        }
        if (actionType == null) {
            throw new IllegalArgumentException("actionType is required");
        }
        if (actionType == ActionType.TIMEOUT) {
            if (timeoutDurationMinutes == null || timeoutDurationMinutes < 1 || timeoutDurationMinutes > 40320) {
                throw new IllegalArgumentException("timeoutDurationMinutes must be between 1 and 40320 for Timeout");
            }
        } else if (timeoutDurationMinutes != null) {
            throw new IllegalArgumentException("timeoutDurationMinutes must be omitted unless actionType is Timeout");
        }
    }
}
