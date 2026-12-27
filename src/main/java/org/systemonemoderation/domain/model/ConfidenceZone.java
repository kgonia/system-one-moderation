package org.systemonemoderation.domain.model;

public enum ConfidenceZone {
    LOW("Low", 0),
    UNCERTAIN("Uncertain", 1),
    HIGH("High", 2),
    DETERMINISTIC("Deterministic", 3);

    private final String dbValue;
    private final int severityRank;

    ConfidenceZone(String dbValue, int severityRank) {
        this.dbValue = dbValue;
        this.severityRank = severityRank;
    }

    public String dbValue() {
        return dbValue;
    }

    public int severityRank() {
        return severityRank;
    }

    public static ConfidenceZone fromDbValue(String value) {
        for (ConfidenceZone zone : values()) {
            if (zone.dbValue.equalsIgnoreCase(value)) {
                return zone;
            }
        }
        throw new IllegalArgumentException("Invalid ConfidenceZone: " + value);
    }
}
