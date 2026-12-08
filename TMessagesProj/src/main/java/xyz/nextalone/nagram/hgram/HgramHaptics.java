package xyz.nextalone.nagram.hgram;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.View;

import java.util.Arrays;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import tw.nekomimi.nekogram.NekoConfig;

/** Single entry point for every Hgram haptic response. */
public final class HgramHaptics {

    private static volatile String lastPath = "";

    /** Where the produced vibration actually comes from. */
    public enum PreviewBackend {
        ENVELOPE, PRIMITIVE, SHAPED, ON_OFF, UNAVAILABLE
    }

    private HgramHaptics() {
    }

    public static boolean isEnabled() {
        return HgramConfig.isHapticEnabled() && !NekoConfig.disableVibration.Bool();
    }

    public static void setEnabled(boolean enabled) {
        HgramConfig.setHapticEnabled(enabled);
    }

    public static void play(String place) {
        play(ApplicationLoader.applicationContext, place, HgramHapticProfile.of(place));
    }

    public static void play(String place, int fallbackEffect) {
        play(place);
    }

    public static void play(View view, String place) {
        play(view, place, fallbackEffect(place), 0);
    }

    /**
     * Routes a converted {@code view.performHapticFeedback(constant, flags)} call through Hgram.
     * The original constant and flags are preserved when no Hgram slot is available.
     * <p>From API 33 {@code FLAG_IGNORE_GLOBAL_SETTING} is forwarded as-is but does not guarantee
     * a vibration when system touch haptics are switched off; Hgram does not substitute other
     * usage attributes for it. {@code FLAG_IGNORE_VIEW_SETTING} skips only the
     * {@link View#isHapticFeedbackEnabled()} check and never the Hgram master switch.
     */
    public static void play(View view, String place, int systemConstant, int systemFlags) {
        lastPath = "";
        if (view == null) {
            // No View state to honour: keep the usual Hgram master/profile path instead of
            // forcing a context vibration and without pretending the platform call happened.
            play(place);
            return;
        }
        if (!isEnabled() || !canPlayOnView(view, systemFlags)) {
            return;
        }
        final boolean ignoreGlobal =
                (systemFlags & HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING) != 0;
        final Context context = view.getContext();
        if (!HgramHapticProfile.hasPlace(place)) {
            if (canPlay(context, ignoreGlobal) && view.performHapticFeedback(systemConstant, systemFlags)) {
                lastPath = "View";
            }
            return;
        }
        playProfile(context, place, HgramHapticProfile.of(place), ignoreGlobal, false);
    }

    /** Plays a raw Mini Apps/Bot API effect without remapping its amplitudes. */
    public static void playRaw(android.os.VibrationEffect effect, long[] fallbackTimings) {
        lastPath = "";
        final Context context = ApplicationLoader.applicationContext;
        if (context == null || !isEnabled() || !canPlay(context)) {
            return;
        }
        try {
            final Vibrator vibrator = HgramHapticCapabilities.vibrator(context);
            if (vibrator == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                VibrationEffect play = effect != null ? effect
                        : VibrationEffect.createWaveform(fallbackTimings, -1);
                try {
                    if (Build.VERSION.SDK_INT >= 33) {
                        vibrator.vibrate(play, new VibrationAttributes.Builder()
                                .setUsage(VibrationAttributes.USAGE_TOUCH).build());
                    } else {
                        vibrator.vibrate(play, new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build());
                    }
                } catch (Throwable fallback) {
                    vibrator.vibrate(play, new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                }
                lastPath = "Raw";
            } else {
                vibrator.vibrate(fallbackTimings, -1);
                lastPath = "Legacy";
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    public static String preview(String place) {
        preview(ApplicationLoader.applicationContext, place, HgramHapticProfile.of(place));
        return lastPath;
    }

    public static String lastPath() {
        return lastPath;
    }

    private static int fallbackEffect(String place) {
        if (HgramHapticProfile.PLACE_LONG_PRESS.equals(place)) {
            return android.view.HapticFeedbackConstants.LONG_PRESS;
        }
        if (HgramHapticProfile.PLACE_TEXT_CURSOR.equals(place)) {
            return android.view.HapticFeedbackConstants.TEXT_HANDLE_MOVE;
        }
        if (HgramHapticProfile.PLACE_LIST_ITEMS.equals(place)) {
            return android.view.HapticFeedbackConstants.VIRTUAL_KEY;
        }
        return android.view.HapticFeedbackConstants.CONFIRM;
    }

    public static void play(Context context, String place) {
        play(context, place, HgramHapticProfile.of(place));
    }

    public static void play(Context context, HgramHapticProfile profile) {
        play(context, null, profile);
    }

    public static void preview(Context context, HgramHapticProfile profile) {
        preview(context, null, profile);
    }

    public static void preview(Context context, String place, HgramHapticProfile profile) {
        playProfile(context, place, profile, false, true);
    }

    public static void play(Context context, String place, HgramHapticProfile profile) {
        playProfile(context, place, profile, false, false);
    }

    public static PreviewBackend previewBackend(Context context, String place, HgramHapticProfile profile) {
        HgramHapticSynthesis.Plan plan = previewPlan(context, place, profile);
        return plan == null ? PreviewBackend.UNAVAILABLE : plan.backend;
    }

    public static int previewDurationMs(Context context, String place, HgramHapticProfile profile) {
        HgramHapticSynthesis.Plan plan = previewPlan(context, place, profile);
        return plan == null ? 0 : plan.durationMs();
    }

    public static void samplePreview(String place, HgramHapticProfile profile, float[] samples) {
        if (samples == null || samples.length == 0) return;
        HgramHapticSynthesis.Plan plan = previewPlan(ApplicationLoader.applicationContext, place, profile);
        if (plan == null) {
            Arrays.fill(samples, 0f);
        } else {
            plan.sample(samples);
        }
    }

    private static HgramHapticSynthesis.Plan previewPlan(Context context, String place,
                                                         HgramHapticProfile profile) {
        if (profile == null) return null;
        Vibrator vibrator = HgramHapticCapabilities.vibrator(context);
        return HgramHapticSynthesis.plan(place, profile, vibrator,
                HgramHapticCapabilities.detect(context, vibrator));
    }

    private static void playProfile(Context context, String place, HgramHapticProfile profile,
                                    boolean ignoreGlobalSetting, boolean preview) {
        lastPath = "";
        if (context == null || profile == null || !isEnabled()) return;
        try {
            final Vibrator vibrator = HgramHapticCapabilities.vibrator(context);
            final HgramHapticCapabilities capabilities = HgramHapticCapabilities.detect(context, vibrator);
            if (!capabilities.systemHapticsEnabled && !ignoreGlobalSetting) {
                return;
            }
            if (!capabilities.hasVibrator) return;

            HgramHapticSynthesis.Plan plan = HgramHapticSynthesis.plan(place, profile, vibrator, capabilities);
            if (preview) vibrator.cancel();
            if (plan.backend == PreviewBackend.UNAVAILABLE) return;
            if (capabilities.useWaveform()) {
                playEffect(vibrator, plan.effect(), capabilities);
            } else {
                vibrator.vibrate(plan.onOffTimings(), -1);
            }
            lastPath = plan.backend.name();
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void playEffect(Vibrator vibrator, VibrationEffect effect,
                                   HgramHapticCapabilities capabilities) {
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, new VibrationAttributes.Builder()
                    .setUsage(capabilities.vibrationUsage()).build());
        } else {
            vibrator.vibrate(effect, new AudioAttributes.Builder()
                    .setUsage(capabilities.audioUsage())
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
        }
    }

    /**
     * A converted platform call must not bypass the View state: a detached View or a View with
     * haptic feedback disabled stays silent exactly like the original
     * {@code View.performHapticFeedback} call. {@code FLAG_IGNORE_VIEW_SETTING} bypasses only
     * the enabled flag; the Hgram master switch is checked before this helper and always wins.
     */
    private static boolean canPlayOnView(View view, int systemFlags) {
        if (view == null || !view.isAttachedToWindow()) {
            return false;
        }
        return (systemFlags & HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING) != 0
                || view.isHapticFeedbackEnabled();
    }

    private static boolean canPlay(Context context) {
        return canPlay(context, false);
    }

    private static boolean canPlay(Context context, boolean ignoreGlobalSetting) {
        if (context == null) {
            return false;
        }
        try {
            if (!ignoreGlobalSetting && !HgramHapticCapabilities.systemHapticsEnabled(context)) {
                return false;
            }
            final Vibrator vibrator = HgramHapticCapabilities.vibrator(context);
            return vibrator != null && vibrator.hasVibrator();
        } catch (Throwable ignore) {
            return false;
        }
    }
}
