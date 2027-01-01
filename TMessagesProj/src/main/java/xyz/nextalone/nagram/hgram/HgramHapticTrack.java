package xyz.nextalone.nagram.hgram;

import java.util.Arrays;

/** Immutable, sequential touch feedback. Each step owns the silence before it. */
public final class HgramHapticTrack {
    public static final int MAX_STEPS = 6;
    public static final int MAX_PAUSE_MS = 250;
    public static final int MIN_DURATION_MS = 10;
    public static final int MAX_DURATION_MS = 140;
    private static final String VERSION = "t1";

    public static final class Step {
        public final HgramHapticEffect effect;
        public final int strength;
        public final int durationMs;
        public final int pauseMs;

        public Step(HgramHapticEffect effect, int strength, int durationMs, int pauseMs) {
            this.effect = effect == null ? HgramHapticEffect.AUTO : effect;
            this.strength = Math.max(5, Math.min(100, strength));
            this.durationMs = Math.max(MIN_DURATION_MS, Math.min(MAX_DURATION_MS, durationMs));
            this.pauseMs = Math.max(0, Math.min(MAX_PAUSE_MS, pauseMs));
        }

        public HgramHapticProfile pulse() {
            HgramHapticProfile pulse = new HgramHapticProfile(50, durationMs, 0, 60, effect);
            pulse.setStrengthPercent(strength);
            return pulse;
        }
    }

    public enum Preset {
        ECHO(new Step(HgramHapticEffect.CLICK, 64, 30, 0),
                new Step(HgramHapticEffect.TICK, 32, 18, 68)),
        WAVE(new Step(HgramHapticEffect.RISE, 58, 80, 0),
                new Step(HgramHapticEffect.SPIN, 72, 90, 15),
                new Step(HgramHapticEffect.FALL, 48, 65, 20)),
        ACCENT(new Step(HgramHapticEffect.TICK, 32, 20, 0),
                new Step(HgramHapticEffect.RISE, 75, 70, 40),
                new Step(HgramHapticEffect.THUD, 85, 45, 40));

        public final HgramHapticTrack track;

        Preset(Step... steps) {
            track = new HgramHapticTrack(steps);
        }
    }

    private final Step[] steps;

    public HgramHapticTrack(Step... steps) {
        if (steps.length < 1 || steps.length > MAX_STEPS) throw new IllegalArgumentException();
        this.steps = steps.clone();
        for (Step step : this.steps) {
            if (step == null) throw new IllegalArgumentException();
        }
    }

    public int size() {
        return steps.length;
    }

    public Step step(int index) {
        return steps[index];
    }

    public int durationMs() {
        int duration = 0;
        for (Step step : steps) duration += step.pauseMs + step.durationMs;
        return duration;
    }

    public HgramHapticTrack replace(int index, Step step) {
        Step[] result = steps.clone();
        result[index] = step;
        return new HgramHapticTrack(result);
    }

    public HgramHapticTrack append(Step step) {
        if (steps.length == MAX_STEPS) return this;
        Step[] result = Arrays.copyOf(steps, steps.length + 1);
        result[steps.length] = step;
        return new HgramHapticTrack(result);
    }

    public HgramHapticTrack swap(int a, int b) {
        Step[] result = steps.clone();
        result[a] = steps[b];
        result[b] = steps[a];
        return new HgramHapticTrack(result);
    }

    public HgramHapticTrack remove(int index) {
        if (steps.length == 1) return this;
        Step[] result = Arrays.copyOf(steps, steps.length - 1);
        System.arraycopy(steps, index + 1, result, index, result.length - index);
        return new HgramHapticTrack(result);
    }

    HgramHapticTrack scaled(float scale) {
        Step[] result = new Step[steps.length];
        for (int i = 0; i < steps.length; i++) {
            Step step = steps[i];
            result[i] = new Step(step.effect, Math.round(step.strength * scale), step.durationMs, step.pauseMs);
        }
        return new HgramHapticTrack(result);
    }

    String encoded() {
        StringBuilder value = new StringBuilder(VERSION);
        for (Step step : steps) {
            value.append(';').append(step.effect.csvName()).append(':').append(step.strength)
                    .append(':').append(step.durationMs).append(':').append(step.pauseMs);
        }
        return value.toString();
    }

    static HgramHapticTrack parse(String value) {
        if (value.length() > 160) return null;
        String[] parts = value.split(";", -1);
        if (!VERSION.equals(parts[0]) || parts.length < 2 || parts.length > MAX_STEPS + 1) return null;
        Step[] steps = new Step[parts.length - 1];
        try {
            for (int i = 0; i < steps.length; i++) {
                String[] fields = parts[i + 1].split(":", -1);
                if (fields.length != 4) return null;
                HgramHapticEffect effect = HgramHapticEffect.parse(fields[0]);
                if (!effect.csvName().equals(fields[0])) return null;
                steps[i] = new Step(effect, Integer.parseInt(fields[1]),
                        Integer.parseInt(fields[2]), Integer.parseInt(fields[3]));
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return new HgramHapticTrack(steps);
    }
}
