package org.systemonemoderation.domain.model;

public enum ActionType {
    WARN("Warn"),
    DELETE("Delete"),
    TIMEOUT("Timeout"),
    KICK("Kick"),
    BAN("Ban"),
    MANUAL_REVIEW("ManualReview");

    private final String dbValue;

    ActionType(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static ActionType fromDbValue(String value) {
        if (value == null) {
            return null;
        }
        for (ActionType type : values()) {
            if (type.dbValue.equalsIgnoreCase(value.trim())) {
                return type;
            }
        }
        throw new IllegalArgumentException("Invalid ActionType: " + value);
    }
}
