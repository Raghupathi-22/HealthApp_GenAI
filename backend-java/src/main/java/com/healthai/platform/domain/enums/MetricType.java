package com.healthai.platform.domain.enums;

/**
 * Supported health metric types with their default unit and simple adult reference ranges
 * used to classify a reading as NORMAL / WARNING / CRITICAL.
 * For {@link #BLOOD_PRESSURE} the primary value is systolic and the secondary value diastolic.
 */
public enum MetricType {
    HEART_RATE("bpm", 60, 100, 45, 120),
    BLOOD_PRESSURE("mmHg", 90, 129, 80, 159),
    BLOOD_GLUCOSE("mg/dL", 70, 140, 54, 200),
    WEIGHT("kg", 0, Double.MAX_VALUE, 0, Double.MAX_VALUE),
    SLEEP_HOURS("hours", 7, 9, 5, 11),
    STEPS("steps", 5000, Double.MAX_VALUE, 2000, Double.MAX_VALUE),
    SPO2("%", 95, 100, 90, 100),
    TEMPERATURE("°C", 36.1, 37.5, 35.0, 38.9);

    private final String defaultUnit;
    private final double normalMin;
    private final double normalMax;
    private final double warningMin;
    private final double warningMax;

    MetricType(String defaultUnit, double normalMin, double normalMax, double warningMin, double warningMax) {
        this.defaultUnit = defaultUnit;
        this.normalMin = normalMin;
        this.normalMax = normalMax;
        this.warningMin = warningMin;
        this.warningMax = warningMax;
    }

    public String getDefaultUnit() {
        return defaultUnit;
    }

    /**
     * Classifies a reading. Values inside the normal band are NORMAL, inside the wider warning band WARNING,
     * otherwise CRITICAL. A {@code null} value is treated as NORMAL (no data, nothing to flag).
     */
    public MetricStatus evaluate(Double value) {
        if (value == null) {
            return MetricStatus.NORMAL;
        }
        if (value >= normalMin && value <= normalMax) {
            return MetricStatus.NORMAL;
        }
        if (value >= warningMin && value <= warningMax) {
            return MetricStatus.WARNING;
        }
        return MetricStatus.CRITICAL;
    }
}
