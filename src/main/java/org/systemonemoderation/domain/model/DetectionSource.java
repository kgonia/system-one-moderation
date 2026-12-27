package org.systemonemoderation.domain.model;

public enum DetectionSource {
    LOCAL_FILTER("LocalFilter"),
    DECISION_ENGINE("DecisionEngine"),
    MEDIA_CLASSIFIER("MediaClassifier");

    private final String dbValue;

    DetectionSource(String dbValue) {
        this.dbValue = dbValue;
    }

    public String dbValue() {
        return dbValue;
    }

    public static DetectionSource fromDbValue(String value) {
        for (DetectionSource source : values()) {
            if (source.dbValue.equalsIgnoreCase(value)) {
                return source;
            }
        }
        throw new IllegalArgumentException("Invalid DetectionSource: " + value);
    }
}
