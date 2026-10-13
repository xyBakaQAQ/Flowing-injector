package com.xybakaqaq.flowing.modules.settings;

import java.util.Objects;

/**
 * A numeric setting bounded to {@code [min, max]} and snapped to {@code step}.
 * Rendered as a slider in the ClickGUI.
 */
public class NumberSetting extends Setting<Double> {
    private final double min;
    private final double max;
    private final double step;
    private NumberSetting minimumSetting;
    private NumberSetting maximumSetting;

    public NumberSetting(String name, double defaultValue, double min, double max, double step) {
        super(name, defaultValue);
        if (!Double.isFinite(min) || !Double.isFinite(max) || !Double.isFinite(step)
                || min > max || step <= 0 || !Double.isFinite(defaultValue)
                || defaultValue < min || defaultValue > max) {
            throw new IllegalArgumentException("Invalid numeric bounds for " + name);
        }
        this.min = min;
        this.max = max;
        this.step = step;
    }

    public double getMin() {
        return min;
    }

    public double getMax() {
        return max;
    }

    public double getStep() {
        return step;
    }

    /** Link this minimum to its maximum; moving either endpoint keeps the range ordered. */
    public void linkMaximum(NumberSetting maximum) {
        Objects.requireNonNull(maximum);
        if (maximum == this || minimumSetting != null || maximumSetting != null
                || maximum.minimumSetting != null || maximum.maximumSetting != null
                || min != maximum.min || max != maximum.max || step != maximum.step) {
            throw new IllegalArgumentException("Range endpoints must have matching bounds and belong to one pair");
        }
        maximumSetting = maximum;
        maximum.minimumSetting = this;
        if (getValue() > maximum.getValue()) maximum.setNumber(getValue());
    }

    public NumberSetting getMaximumSetting() {
        return maximumSetting;
    }

    /** Load both endpoints together, retaining old profiles whose endpoints were reversed. */
    public void setRange(double first, double second) {
        if (maximumSetting == null) throw new IllegalStateException("This setting is not a range minimum");
        double lower = normalized(Math.min(first, second));
        double upper = normalized(Math.max(first, second));
        maximumSetting.setNumber(upper);
        setNumber(lower);
    }

    /** Clamps to {@code [min, max]}, snaps to the nearest {@code step}, then stores. */
    public void setNumber(double value) {
        setValue(value);
    }

    @Override
    public void setValue(Double value) {
        double normalized = normalized(Objects.requireNonNull(value));
        // Move the other endpoint first so every persisted snapshot is already ordered.
        if (minimumSetting != null && normalized < minimumSetting.getValue()) minimumSetting.setNumber(normalized);
        if (maximumSetting != null && normalized > maximumSetting.getValue()) maximumSetting.setNumber(normalized);
        super.setValue(normalized);
    }

    private double normalized(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Expected a finite number for " + getName());
        double clamped = Math.max(min, Math.min(max, value));
        double snapped = min + Math.round((clamped - min) / step) * step;
        return Math.max(min, Math.min(max, snapped));
    }
}
