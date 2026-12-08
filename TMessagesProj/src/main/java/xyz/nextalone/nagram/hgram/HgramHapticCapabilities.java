package xyz.nextalone.nagram.hgram;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.provider.Settings;

/** Snapshot of what the current device can actually play. */
public final class HgramHapticCapabilities {

    public final int sdk;
    public final boolean hasVibrator;
    public final boolean hasAmplitudeControl;
    public final boolean supportsWaveform;
    public final boolean supportsComposition;
    public final boolean supportsEnvelope;
    public final boolean systemHapticsEnabled;

    public HgramHapticCapabilities(int sdk, boolean hasVibrator, boolean hasAmplitudeControl,
                                   boolean supportsWaveform, boolean supportsComposition,
                                   boolean systemHapticsEnabled) {
        this(sdk, hasVibrator, hasAmplitudeControl, supportsWaveform, supportsComposition,
                false, systemHapticsEnabled);
    }

    public HgramHapticCapabilities(int sdk, boolean hasVibrator, boolean hasAmplitudeControl,
                                   boolean supportsWaveform, boolean supportsComposition,
                                   boolean supportsEnvelope, boolean systemHapticsEnabled) {
        this.sdk = sdk;
        this.hasVibrator = hasVibrator;
        this.hasAmplitudeControl = hasAmplitudeControl;
        this.supportsWaveform = supportsWaveform;
        this.supportsComposition = supportsComposition;
        this.supportsEnvelope = supportsEnvelope;
        this.systemHapticsEnabled = systemHapticsEnabled;
    }

    public static HgramHapticCapabilities detect(Context context) {
        return detect(context, vibrator(context));
    }

    static Vibrator vibrator(Context context) {
        if (context == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager = context.getSystemService(VibratorManager.class);
            if (manager != null) {
                Vibrator vibrator = manager.getDefaultVibrator();
                if (vibrator != null) return vibrator;
            }
        }
        return context.getSystemService(Vibrator.class);
    }

    static HgramHapticCapabilities detect(Context context, Vibrator vibrator) {
        int sdk = Build.VERSION.SDK_INT;
        boolean hasVibrator = false;
        boolean amplitude = false;
        boolean envelope = false;
        try {
            hasVibrator = vibrator != null && vibrator.hasVibrator();
            amplitude = hasVibrator && sdk >= Build.VERSION_CODES.O
                    && vibrator.hasAmplitudeControl();
            envelope = hasVibrator && sdk >= 36 && vibrator.areEnvelopeEffectsSupported();
        } catch (Throwable ignore) {
            // A vendor service that cannot answer capability queries is treated as unavailable.
        }
        return new HgramHapticCapabilities(sdk, hasVibrator, amplitude,
                sdk >= Build.VERSION_CODES.O, sdk >= Build.VERSION_CODES.S,
                envelope, systemHapticsEnabled(context));
    }

    static boolean systemHapticsEnabled(Context context) {
        return context != null && Settings.System.getInt(context.getContentResolver(),
                Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
    }

    /** Per-place profiles make no sense on a device that cannot vibrate at all. */
    public boolean canConfigureProfiles() {
        return hasVibrator;
    }

    public boolean showIntensity() {
        return hasVibrator && sdk >= Build.VERSION_CODES.O;
    }

    public boolean exactIntensity() {
        return showIntensity() && hasAmplitudeControl;
    }

    public boolean showPattern() {
        return hasVibrator && supportsWaveform;
    }

    public boolean useWaveform() {
        return hasVibrator && supportsWaveform;
    }

    public boolean useComposition() {
        return hasVibrator && supportsComposition;
    }

    public String intensityHint() {
        if (!showIntensity()) {
            return null;
        }
        return exactIntensity() ? null : "Приблизительно (без точной амплитуды)";
    }

    public int vibrationUsage() {
        return VibrationAttributes.USAGE_TOUCH;
    }

    public int audioUsage() {
        return AudioAttributes.USAGE_ASSISTANCE_SONIFICATION;
    }
}
