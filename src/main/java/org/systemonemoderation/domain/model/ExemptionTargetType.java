package org.systemonemoderation.domain.model;

public enum ExemptionTargetType {
    ROLE("Role"),
    CHANNEL("Channel"),
    BOT("Bot");

    private final String dbValue;

    ExemptionTargetType(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    // UC-001 BR-002: Allowed exemption target types are Role, Channel, or Bot.
    public static ExemptionTargetType fromDbValue(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Exemption target type is required");
        }
        for (ExemptionTargetType type : values()) {
            if (type.dbValue.equalsIgnoreCase(value.trim())) {
                return type;
            }
        }
        throw new IllegalArgumentException("Invalid Exemption target type: " + value);
    }
}
