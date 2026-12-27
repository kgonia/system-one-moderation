package org.systemonemoderation.domain.model;

public enum ViolationStatus {
    PENDING_REVIEW("PendingReview"),
    ENFORCED("Enforced"),
    PARDONED("Pardoned"),
    SHADOW_LOGGED("ShadowLogged");

    private final String dbValue;

    ViolationStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static ViolationStatus fromDbValue(String value) {
        for (ViolationStatus status : values()) {
            if (status.dbValue.equalsIgnoreCase(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("Invalid ViolationStatus: " + value);
    }
}
