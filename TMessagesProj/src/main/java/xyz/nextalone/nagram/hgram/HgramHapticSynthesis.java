package xyz.nextalone.nagram.hgram;

import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.vibrator.VibratorEnvelopeEffectInfo;

import java.util.Arrays;

import xyz.nextalone.nagram.hgram.HgramHaptics.PreviewBackend;

import static android.os.VibrationEffect.Composition.PRIMITIVE_CLICK;
import static android.os.VibrationEffect.Composition.PRIMITIVE_LOW_TICK;
import static android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_FALL;
import static android.os.VibrationEffect.Composition.PRIMITIVE_QUICK_RISE;
import static android.os.VibrationEffect.Composition.PRIMITIVE_SLOW_RISE;
import static android.os.VibrationEffect.Composition.PRIMITIVE_SPIN;
import static android.os.VibrationEffect.Composition.PRIMITIVE_THUD;
import static android.os.VibrationEffect.Composition.PRIMITIVE_TICK;

final class HgramHapticSynthesis {
    private static final int SLICE_MS = 5;
    private static final int MAX_PRIMITIVE_MS = 45;

    private HgramHapticSynthesis() {}

    static Plan plan(String place, HgramHapticProfile profile, Vibrator vibrator,
                     HgramHapticCapabilities capabilities) {
        // A single waveform preserves every recorded gap. Native primitives can change
        // the duration of a pulse, and separate vibrate() calls would cancel one another.
        if (profile.track != null) {
            Plan track = new Plan(place, profile.track);
            if (capabilities.hasVibrator) {
                track.backend = capabilities.exactIntensity() ? PreviewBackend.SHAPED : PreviewBackend.ON_OFF;
            }
            return track;
        }
        HgramHapticEffect effect = resolveEffect(place, profile.effect);
        int[] starts = pulseStarts(profile);
        int amplitude = amplitude(profile.strengthPercent());
        Plan requested = new Plan(effect, starts, profile.durationMs, amplitude);
        if (starts.length == 0 || !capabilities.hasVibrator) return requested;

        if (capabilities.supportsEnvelope) {
            try {
                if (Envelope.prepare(requested, vibrator)) return requested;
            } catch (RuntimeException ignored) {
                // An unavailable or invalid device capability should not suppress playback.
            }
        }
        if (capabilities.useComposition() && requested.pulseMs <= MAX_PRIMITIVE_MS) {
            try {
                if (requested.preparePrimitives(vibrator, regularSpacing(profile))) return requested;
            } catch (RuntimeException ignored) {
                // Some vendor services cannot report primitive duration.
            }
        }
        requested.backend = capabilities.exactIntensity() ? PreviewBackend.SHAPED : PreviewBackend.ON_OFF;
        return requested;
    }

    private static int amplitude(int strength) {
        return (int) Math.round(28 + Math.pow(strength / 100d, 1.35) * 227);
    }

    private static HgramHapticEffect resolveEffect(String place, HgramHapticEffect effect) {
        if (effect != null && effect != HgramHapticEffect.AUTO) return effect;
        if (place == null) return HgramHapticEffect.CLICK;
        switch (place) {
            case HgramHapticProfile.PLACE_LIST_ITEMS:
            case HgramHapticProfile.PLACE_TEXT_CURSOR:
            case HgramHapticProfile.PLACE_EMOJI_STICKERS:
            case HgramHapticProfile.PLACE_ALBUMS_SWIPE:
            case HgramHapticProfile.PLACE_STORIES:
            case HgramHapticProfile.PLACE_CAMERA_PAINT:
                return HgramHapticEffect.TICK;
            case HgramHapticProfile.PLACE_LONG_PRESS:
            case HgramHapticProfile.PLACE_CALLS:
            case HgramHapticProfile.PLACE_ANTIPEEK:
                return HgramHapticEffect.THUD;
            case HgramHapticProfile.PLACE_MESSAGE_ACTIONS:
                return HgramHapticEffect.POP;
            case HgramHapticProfile.PLACE_VOICE_RECORD:
            case HgramHapticProfile.PLACE_SECRET_SPACE:
                return HgramHapticEffect.RISE;
            default:
                return HgramHapticEffect.CLICK;
        }
    }

    static int[] pulseStarts(HgramHapticProfile profile) {
        int spacing = profile.durationMs + profile.gapMs;
        if (profile.pattern != HgramHapticProfile.CUSTOM_PATTERN) {
            int[] starts = new int[Math.max(1, Math.min(3, profile.pattern + 1))];
            for (int i = 1; i < starts.length; i++) starts[i] = i * spacing;
            return starts;
        }
        int mask = profile.customSteps & ((1 << HgramHapticProfile.CUSTOM_STEP_COUNT) - 1);
        int[] starts = new int[Integer.bitCount(mask)];
        int[] offsets = regularSpacing(profile) == 0 ? profile.customOffsetsMs : null;
        for (int step = 0, index = 0; step < HgramHapticProfile.CUSTOM_STEP_COUNT; step++) {
            if ((mask & (1 << step)) == 0) continue;
            int start = step * spacing;
            if (offsets != null) {
                start = offsets.length == HgramHapticProfile.CUSTOM_STEP_COUNT
                        ? offsets[step] : offsets[index];
                start = Math.max(0, Math.min(start, HgramHapticProfile.MAX_CUSTOM_OFFSET_MS));
            }
            starts[index++] = start;
        }
        Arrays.sort(starts);
        return starts;
    }

    private static int regularSpacing(HgramHapticProfile profile) {
        int[] offsets = profile.customOffsetsMs;
        if (profile.pattern == HgramHapticProfile.CUSTOM_PATTERN && offsets != null
                && (offsets.length == HgramHapticProfile.CUSTOM_STEP_COUNT
                || offsets.length == Integer.bitCount(profile.customSteps & 0x3f))) {
            return 0;
        }
        return profile.durationMs + profile.gapMs;
    }

    /**
     * API 36 envelope support is isolated so that older runtimes never resolve
     * {@link VibrationEffect.BasicEnvelopeBuilder} or {@link VibratorEnvelopeEffectInfo}.
     */
    private static final class Envelope {
        static boolean prepare(Plan plan, Vibrator vibrator) {
            VibratorEnvelopeEffectInfo info = vibrator.getEnvelopeEffectInfo();
            if (info == null || info.getMaxSize() < 2 || plan.durationMs() > info.getMaxDurationMillis()) {
                return false;
            }
            int min = (int) Math.max(1, info.getMinControlPointDurationMillis());
            int max = (int) info.getMaxControlPointDurationMillis();
            if (max < min) return false;
            int[] boundaries = plan.boundaries();
            int[] counts = new int[boundaries.length - 1];
            int pointCount = 0;
            for (int i = 0; i < counts.length; i++) {
                int width = boundaries[i + 1] - boundaries[i];
                boolean active = plan.isActive(boundaries[i] + width / 2f);
                counts[i] = Math.max(active ? 2 : 1, (width + max - 1) / max);
                if (width / counts[i] < min) return false;
                pointCount += counts[i];
            }
            int limit = Math.min(16, info.getMaxSize());
            if (pointCount > limit) return false;
            while (pointCount < limit) {
                int longestInterval = SLICE_MS;
                int next = -1;
                for (int i = 0; i < counts.length; i++) {
                    int width = boundaries[i + 1] - boundaries[i];
                    if (width / counts[i] > longestInterval && width / (counts[i] + 1) >= min
                            && plan.isActive(boundaries[i] + width / 2f)) {
                        longestInterval = width / counts[i];
                        next = i;
                    }
                }
                if (next == -1) break;
                counts[next]++;
                pointCount++;
            }
            plan.envelopeTimes = new int[pointCount];
            plan.envelopeLevels = new float[pointCount];
            for (int i = 0, index = 0; i < counts.length; i++) {
                int width = boundaries[i + 1] - boundaries[i];
                for (int j = 1; j <= counts[i]; j++) {
                    int time = boundaries[i] + width * j / counts[i];
                    plan.envelopeTimes[index] = time;
                    plan.envelopeLevels[index++] = plan.levelAt(time, true);
                }
            }
            plan.backend = PreviewBackend.ENVELOPE;
            return true;
        }

        static VibrationEffect build(Plan plan) {
            float sharpness;
            switch (plan.effect) {
                case THUD:
                    sharpness = 0.15f;
                    break;
                case TICK:
                    sharpness = 0.95f;
                    break;
                case POP:
                    sharpness = 0.75f;
                    break;
                default:
                    sharpness = 0.5f;
            }
            VibrationEffect.BasicEnvelopeBuilder builder = new VibrationEffect.BasicEnvelopeBuilder()
                    .setInitialSharpness(sharpness);
            int previous = 0;
            for (int i = 0; i < plan.envelopeTimes.length; i++) {
                builder.addControlPoint(plan.envelopeLevels[i], sharpness,
                        plan.envelopeTimes[i] - previous);
                previous = plan.envelopeTimes[i];
            }
            return builder.build();
        }
    }

    static final class Plan {
        private final HgramHapticEffect effect;
        private final int[] starts;
        private final int amplitude;
        private int pulseMs;
        private HgramHapticTrack track;
        private HgramHapticEffect[] stepEffects;
        private int[] stepAmplitudes;
        PreviewBackend backend = PreviewBackend.UNAVAILABLE;
        private int[] primitives;
        private int primitiveRepeats = 1;
        private int[] envelopeTimes;
        private float[] envelopeLevels;

        Plan(HgramHapticEffect effect, int[] starts, int pulseMs, int amplitude) {
            this.effect = effect;
            this.starts = starts;
            this.pulseMs = pulseMs;
            this.amplitude = amplitude;
        }

        Plan(String place, HgramHapticTrack track) {
            this(null, new int[track.size()], 0, 0);
            this.track = track;
            stepEffects = new HgramHapticEffect[track.size()];
            stepAmplitudes = new int[track.size()];
            int time = 0;
            for (int i = 0; i < track.size(); i++) {
                HgramHapticTrack.Step step = track.step(i);
                starts[i] = time + step.pauseMs;
                stepEffects[i] = resolveEffect(place, step.effect);
                stepAmplitudes[i] = amplitude(step.strength);
                time = starts[i] + step.durationMs;
            }
        }

        private int width(int index) {
            return track == null ? pulseMs : track.step(index).durationMs;
        }

        int durationMs() {
            int last = starts.length - 1;
            return last < 0 ? 0 : starts[last] + width(last);
        }

        private boolean preparePrimitives(Vibrator vibrator, int spacing) {
            int[][] candidates;
            switch (effect) {
                case TICK:
                    candidates = new int[][]{{PRIMITIVE_LOW_TICK}, {PRIMITIVE_TICK}};
                    break;
                case CLICK:
                    candidates = new int[][]{{PRIMITIVE_CLICK}};
                    break;
                case THUD:
                    candidates = new int[][]{{PRIMITIVE_THUD}};
                    break;
                case POP:
                    candidates = new int[][]{{PRIMITIVE_QUICK_RISE, PRIMITIVE_QUICK_FALL},
                            {PRIMITIVE_QUICK_RISE}};
                    break;
                case RISE:
                    candidates = new int[][]{{PRIMITIVE_SLOW_RISE}, {PRIMITIVE_QUICK_RISE}};
                    break;
                case FALL:
                    candidates = new int[][]{{PRIMITIVE_QUICK_FALL}};
                    break;
                case SPIN:
                    candidates = new int[][]{{PRIMITIVE_SPIN}};
                    break;
                default:
                    return false;
            }

            int bestDistance = Integer.MAX_VALUE;
            int bestDuration = 0;
            int bestRepeats = 1;
            for (int[] candidate : candidates) {
                if (!vibrator.areAllPrimitivesSupported(candidate)) continue;
                int duration = 0;
                for (int primitiveDuration : vibrator.getPrimitiveDurations(candidate)) {
                    if (primitiveDuration <= 0) {
                        duration = 0;
                        break;
                    }
                    duration += primitiveDuration;
                }
                if (duration <= 0 || duration > MAX_PRIMITIVE_MS) continue;
                // A short primitive is repeated inside the pulse so 15-30 ms profiles stay native.
                int repeats = Math.max(1, Math.min(4, Math.round(pulseMs / (float) duration)));
                int total = duration * repeats;
                int distance = Math.abs(pulseMs - total);
                if (total > MAX_PRIMITIVE_MS || distance > Math.max(5, duration / 4)
                        || distance >= bestDistance || (spacing == 0 && !nonOverlapping(total))) {
                    continue;
                }
                primitives = candidate;
                bestDistance = distance;
                bestDuration = total;
                bestRepeats = repeats;
            }
            if (primitives == null) return false;
            if (spacing != 0) {
                for (int i = 0; i < starts.length; i++) {
                    starts[i] = starts[i] / spacing * (spacing - pulseMs + bestDuration);
                }
            }
            primitiveRepeats = bestRepeats;
            pulseMs = bestDuration;
            backend = PreviewBackend.PRIMITIVE;
            return true;
        }

        private boolean nonOverlapping(int width) {
            for (int i = 1; i < starts.length; i++) {
                if (starts[i] - starts[i - 1] < width) return false;
            }
            return true;
        }

        VibrationEffect effect() {
            switch (backend) {
                case PRIMITIVE:
                    VibrationEffect.Composition composition = VibrationEffect.startComposition();
                    int previousEnd = 0;
                    for (int start : starts) {
                        for (int repeat = 0; repeat < primitiveRepeats; repeat++) {
                            composition.addPrimitive(primitives[0], amplitude / 255f,
                                    repeat == 0 ? start - previousEnd : 0);
                            for (int i = 1; i < primitives.length; i++) {
                                composition.addPrimitive(primitives[i], amplitude / 255f);
                            }
                        }
                        previousEnd = start + pulseMs;
                    }
                    return composition.compose();
                case ENVELOPE:
                    return Envelope.build(this);
                case SHAPED:
                    return shapedEffect();
                case ON_OFF:
                    return VibrationEffect.createWaveform(onOffTimings(), -1);
                default:
                    throw new IllegalStateException("No playable haptic pulse");
            }
        }

        private VibrationEffect shapedEffect() {
            int[] boundaries = boundaries();
            int capacity = durationMs() / SLICE_MS + boundaries.length;
            long[] times = new long[capacity];
            int[] amplitudes = new int[capacity];
            int count = 0;
            for (int i = 1; i < boundaries.length; i++) {
                int end = boundaries[i];
                int t = boundaries[i - 1];
                while (t < end) {
                    int width = isActive(t + 0.5f) ? Math.min(SLICE_MS, end - t) : end - t;
                    times[count] = width;
                    amplitudes[count++] = Math.round(levelAt(t + width / 2f, false) * 255);
                    t += width;
                }
            }
            return VibrationEffect.createWaveform(Arrays.copyOf(times, count),
                    Arrays.copyOf(amplitudes, count), -1);
        }

        long[] onOffTimings() {
            long[] times = new long[starts.length * 2];
            int count = 0;
            int end = 0;
            for (int i = 0; i < starts.length; i++) {
                int start = starts[i];
                int width = width(i);
                int nextEnd = start + width;
                if (count > 0 && start <= end) {
                    times[count - 1] += nextEnd - end;
                } else {
                    times[count++] = start - end;
                    times[count++] = width;
                }
                end = nextEnd;
            }
            return Arrays.copyOf(times, count);
        }

        void sample(float[] target) {
            int[] boundaries = backend == PreviewBackend.SHAPED ? boundaries() : null;
            float duration = durationMs();
            if (starts.length == 0 || duration <= 0) {
                Arrays.fill(target, 0f);
                return;
            }
            int segment = 0;
            for (int i = 0; i < target.length; i++) {
                float t = target.length == 1 ? duration / 2f : duration * i / (target.length - 1);
                if (backend == PreviewBackend.ENVELOPE) {
                    while (t > envelopeTimes[segment]) segment++;
                    int from = segment == 0 ? 0 : envelopeTimes[segment - 1];
                    float level = segment == 0 ? 0 : envelopeLevels[segment - 1];
                    target[i] = level + (envelopeLevels[segment] - level)
                            * ((t - from) / (envelopeTimes[segment] - from));
                } else if (backend == PreviewBackend.ON_OFF) {
                    target[i] = isActive(t) ? 1f : 0f;
                } else if (boundaries != null && t < duration) {
                    while (t >= boundaries[segment + 1]) segment++;
                    int from = boundaries[segment];
                    int slice = from + (int) ((t - from) / SLICE_MS) * SLICE_MS;
                    int width = Math.min(SLICE_MS, boundaries[segment + 1] - slice);
                    target[i] = Math.round(levelAt(slice + width / 2f, false) * 255) / 255f;
                } else {
                    target[i] = levelAt(t, false);
                }
            }
        }

        private int[] boundaries() {
            int[] result = new int[starts.length * 2 + 1];
            for (int i = 0; i < starts.length; i++) {
                result[i * 2 + 1] = starts[i];
                result[i * 2 + 2] = starts[i] + width(i);
            }
            Arrays.sort(result);
            int count = 1;
            for (int i = 1; i < result.length; i++) {
                if (result[i] != result[count - 1]) result[count++] = result[i];
            }
            return Arrays.copyOf(result, count);
        }

        private boolean isActive(float time) {
            for (int i = 0; i < starts.length; i++) {
                if (time >= starts[i] && time < starts[i] + width(i)) return true;
            }
            return false;
        }

        private float levelAt(float time, boolean envelope) {
            double level = 0;
            for (int i = 0; i < starts.length; i++) {
                float elapsed = time - starts[i];
                int width = width(i);
                if (elapsed < 0 || elapsed >= width || (envelope && elapsed == 0)) continue;
                HgramHapticEffect type = track == null ? effect : stepEffects[i];
                double height = Math.min(1, shape(type, elapsed / width));
                level = Math.max(level, height * (track == null ? amplitude : stepAmplitudes[i]));
            }
            return (float) level / 255f;
        }
    }

    private static double shape(HgramHapticEffect effect, double u) {
        switch (effect) {
            case TICK:
                return gaussian(u, 0.27, 0.16);
            case CLICK:
                return gaussian(u, 0.30, 0.21) + 0.32 * gaussian(u, 0.73, 0.13);
            case THUD:
                return Math.pow(Math.sin(Math.PI * u), 1.35);
            case POP:
                return Math.min(u / 0.16, Math.exp(-5 * Math.max(0, u - 0.16)))
                        + 0.28 * gaussian(u, 0.58, 0.09);
            case RISE:
                return Math.pow(u, 2.2);
            case FALL:
                return Math.exp(-4.2 * u);
            case SPIN:
                return Math.sin(Math.PI * u) * (0.62 + 0.38 * Math.cos(6 * Math.PI * u));
            default:
                return 0;
        }
    }

    private static double gaussian(double u, double center, double width) {
        double distance = (u - center) / width;
        return Math.exp(-0.5 * distance * distance);
    }
}
