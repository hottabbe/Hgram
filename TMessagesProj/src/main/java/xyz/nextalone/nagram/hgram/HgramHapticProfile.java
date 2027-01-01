package xyz.nextalone.nagram.hgram;

import android.content.SharedPreferences;

/** One customizable haptic profile per application place. */
public final class HgramHapticProfile {

    public static final String PLACE_TOGGLES = "toggles";
    public static final String PLACE_LIST_ITEMS = "list_items";
    public static final String PLACE_LONG_PRESS = "long_press";
    public static final String PLACE_MESSAGE_ACTIONS = "message_actions";
    public static final String PLACE_VOICE_RECORD = "voice_record";
    public static final String PLACE_EMOJI_STICKERS = "emoji_stickers";
    public static final String PLACE_ALBUMS_SWIPE = "albums_swipe";
    public static final String PLACE_STORIES = "stories";
    public static final String PLACE_CALLS = "calls";
    public static final String PLACE_CAMERA_PAINT = "camera_paint";
    public static final String PLACE_PASSCODE_LOCK = "passcode_lock";
    public static final String PLACE_ANTIPEEK = "anti_peek";
    public static final String PLACE_SECRET_SPACE = "secret_space";
    public static final String PLACE_TEXT_CURSOR = "text_cursor";
    public static final String PLACE_MINIAPPS = "miniapps";

    /** Backwards-compatible aliases for HAPTIC-2 profiles. */
    public static final String PLACE_TOGGLE = PLACE_TOGGLES;
    public static final String PLACE_ALBUM = PLACE_ALBUMS_SWIPE;
    public static final String PLACE_HINT = PLACE_LONG_PRESS;
    public static final String PLACE_RESET = PLACE_LIST_ITEMS;
    public static final String PLACE_UNLOCK = PLACE_SECRET_SPACE;

    public static final String[] PLACES = {
            PLACE_TOGGLES, PLACE_LIST_ITEMS, PLACE_LONG_PRESS, PLACE_MESSAGE_ACTIONS,
            PLACE_VOICE_RECORD, PLACE_EMOJI_STICKERS, PLACE_ALBUMS_SWIPE, PLACE_STORIES,
            PLACE_CALLS, PLACE_CAMERA_PAINT, PLACE_PASSCODE_LOCK, PLACE_ANTIPEEK,
            PLACE_SECRET_SPACE, PLACE_TEXT_CURSOR, PLACE_MINIAPPS
    };

    /** Lowest representable intensity: 10% of the 255 amplitude range. */
    public static final int MIN_INTENSITY = Math.round(255 * 0.10f);
    public static final int PRESET_GENTLE = 0;
    public static final int PRESET_BALANCED = 1;
    public static final int PRESET_SHARP = 2;
    public static final int PRESET_CUSTOM = 3;
    public static final int CUSTOM_PATTERN = 3;
    public static final int CUSTOM_STEP_COUNT = 6;
    public static final int MAX_CUSTOM_OFFSET_MS = 2000;

    private static final String GLOBAL_PRESET = "haptic_global_preset";
    private static final String CUSTOM_BASE_PRESET = "haptic_custom_base_preset";
    private static final int CUSTOM_STEP_MASK = (1 << CUSTOM_STEP_COUNT) - 1;

    public int intensity;
    public int durationMs;
    public int pattern;
    public int gapMs;
    public int customSteps = 1;
    /** Relative starts, either packed in active-step order or indexed by all six steps. */
    public int[] customOffsetsMs;
    /** Built-in effect; {@link HgramHapticEffect#AUTO} resolves the slot's character. */
    public HgramHapticEffect effect;
    /** Optional immutable track. The original pulse settings remain editable underneath. */
    public HgramHapticTrack track;

    public HgramHapticProfile(int intensity, int durationMs, int pattern, int gapMs) {
        this(intensity, durationMs, pattern, gapMs, HgramHapticEffect.AUTO);
    }

    public HgramHapticProfile(int intensity, int durationMs, int pattern, int gapMs,
                              HgramHapticEffect effect) {
        this.intensity = clamp(intensity, MIN_INTENSITY, 255);
        this.durationMs = clamp(durationMs, 10, 300);
        this.pattern = pattern == CUSTOM_PATTERN ? CUSTOM_PATTERN : clamp(pattern, 0, 2);
        this.gapMs = clamp(gapMs, 20, 200);
        this.effect = effect == null ? HgramHapticEffect.AUTO : effect;
    }

    public int strengthPercent() {
        return clamp(Math.round(intensity * 100f / 255f), 5, 100);
    }

    public void setStrengthPercent(int percent) {
        intensity = Math.round(clamp(percent, 5, 100) * 255f / 100f);
    }

    static boolean hasPlace(String place) {
        for (String knownPlace : PLACES) {
            if (knownPlace.equals(place)) return true;
        }
        return false;
    }

    public static HgramHapticProfile defaults(String place) {
        if (PLACE_LIST_ITEMS.equals(place)) {
            return new HgramHapticProfile(50, 20, 0, 60);
        }
        if (PLACE_LONG_PRESS.equals(place)) {
            return new HgramHapticProfile(40, 15, 0, 60);
        }
        if (PLACE_MESSAGE_ACTIONS.equals(place)) {
            return new HgramHapticProfile(70, 30, 0, 60);
        }
        if (PLACE_VOICE_RECORD.equals(place)) {
            return new HgramHapticProfile(80, 35, 1, 60);
        }
        if (PLACE_EMOJI_STICKERS.equals(place)) {
            return new HgramHapticProfile(45, 15, 0, 60);
        }
        if (PLACE_ALBUMS_SWIPE.equals(place)) {
            return new HgramHapticProfile(50, 20, 0, 60);
        }
        if (PLACE_STORIES.equals(place)) {
            return new HgramHapticProfile(55, 20, 0, 60);
        }
        if (PLACE_CALLS.equals(place)) {
            return new HgramHapticProfile(90, 40, 0, 60);
        }
        if (PLACE_CAMERA_PAINT.equals(place)) {
            return new HgramHapticProfile(50, 20, 0, 60);
        }
        if (PLACE_PASSCODE_LOCK.equals(place)) {
            return new HgramHapticProfile(80, 30, 0, 60);
        }
        if (PLACE_ANTIPEEK.equals(place)) {
            return new HgramHapticProfile(70, 30, 0, 60);
        }
        if (PLACE_SECRET_SPACE.equals(place)) {
            return new HgramHapticProfile(70, 30, 0, 60);
        }
        if (PLACE_TEXT_CURSOR.equals(place)) {
            return new HgramHapticProfile(40, 10, 0, 60);
        }
        if (PLACE_MINIAPPS.equals(place)) {
            return new HgramHapticProfile(60, 25, 0, 60);
        }
        return new HgramHapticProfile(60, 30, 0, 60);
    }

    public static synchronized HgramHapticProfile of(String place) {
        SharedPreferences prefs = preferences();
        HgramHapticProfile profile = read(prefs, place);
        int preset = prefs.getInt(GLOBAL_PRESET, PRESET_BALANCED);
        if (preset == PRESET_CUSTOM) {
            if (prefs.getBoolean(customKey(place), false)) {
                return profile;
            }
            preset = prefs.getInt(CUSTOM_BASE_PRESET, PRESET_BALANCED);
        }
        if (preset == PRESET_GENTLE || preset == PRESET_SHARP) {
            float scale = preset == PRESET_GENTLE ? 0.65f : 1.30f;
            profile.setStrengthPercent(Math.round(profile.strengthPercent() * scale));
            if (profile.track != null) profile.track = profile.track.scaled(scale);
        }
        return profile;
    }

    private static HgramHapticProfile read(SharedPreferences prefs, String place) {
        String raw = prefs.getString(key(place), null);
        if (raw != null && raw.length() <= 512) {
            String[] parts = raw.split(",", 8);
            if (parts.length >= 4) {
                try {
                    final HgramHapticEffect effect = parts.length >= 5
                            ? HgramHapticEffect.parse(parts[4]) : HgramHapticEffect.AUTO;
                    int intensity = Integer.parseInt(parts[0].trim());
                    int pattern = Integer.parseInt(parts[2].trim());
                    HgramHapticProfile profile = new HgramHapticProfile(intensity,
                            Integer.parseInt(parts[1].trim()), parts.length >= 6 ? pattern : clamp(pattern, 0, 2),
                            Integer.parseInt(parts[3].trim()), effect);
                    if (parts.length >= 6) {
                        profile.intensity = clamp(intensity, Math.round(255 * 0.05f), 255);
                        profile.customSteps = Integer.parseInt(parts[5].trim()) & CUSTOM_STEP_MASK;
                        if (parts.length >= 7 && !parts[6].isEmpty()) {
                            profile.customOffsetsMs = parseOffsets(parts[6]);
                        }
                        if (parts.length == 8) profile.track = HgramHapticTrack.parse(parts[7]);
                    }
                    return profile;
                } catch (NumberFormatException ignore) {
                }
            }
        }
        return defaults(place);
    }

    public HgramHapticProfile copy() {
        HgramHapticProfile copy = new HgramHapticProfile(intensity, durationMs, pattern, gapMs, effect);
        copy.intensity = intensity;
        copy.customSteps = customSteps;
        copy.customOffsetsMs = customOffsetsMs == null ? null : customOffsetsMs.clone();
        copy.track = track;
        return copy;
    }

    public static synchronized int getGlobalPreset() {
        return preferences().getInt(GLOBAL_PRESET, PRESET_BALANCED);
    }

    public static synchronized void setGlobalPreset(int preset) {
        SharedPreferences prefs = preferences();
        if (preset == PRESET_CUSTOM) {
            enterCustom(prefs, prefs.edit()).apply();
        } else if (preset >= PRESET_GENTLE && preset <= PRESET_SHARP) {
            prefs.edit().putInt(GLOBAL_PRESET, preset).apply();
        }
    }

    public void save(String place) {
        synchronized (HgramHapticProfile.class) {
            SharedPreferences prefs = preferences();
            enterCustom(prefs, prefs.edit()).putString(key(place), encoded())
                    .putBoolean(customKey(place), true).apply();
        }
    }

    public static synchronized void reset(String place) {
        SharedPreferences prefs = preferences();
        enterCustom(prefs, prefs.edit()).remove(key(place))
                .putBoolean(customKey(place), true).apply();
    }

    private static SharedPreferences.Editor enterCustom(SharedPreferences prefs,
                                                         SharedPreferences.Editor editor) {
        int preset = prefs.getInt(GLOBAL_PRESET, PRESET_BALANCED);
        if (preset != PRESET_CUSTOM) {
            editor.putInt(GLOBAL_PRESET, PRESET_CUSTOM).putInt(CUSTOM_BASE_PRESET, preset);
            for (String place : PLACES) editor.remove(customKey(place));
        }
        return editor;
    }

    public static synchronized void resetAll() {
        android.content.SharedPreferences.Editor editor = preferences().edit();
        for (String place : PLACES) {
            editor.remove(key(place)).remove(customKey(place));
        }
        editor.remove(GLOBAL_PRESET).remove(CUSTOM_BASE_PRESET).apply();
    }

    String encoded() {
        StringBuilder value = new StringBuilder().append(intensity).append(',').append(durationMs)
                .append(',').append(pattern).append(',').append(gapMs).append(',')
                .append((effect == null ? HgramHapticEffect.AUTO : effect).csvName())
                .append(',').append(customSteps & CUSTOM_STEP_MASK);
        boolean hasOffsets = customOffsetsMs != null && customOffsetsMs.length <= CUSTOM_STEP_COUNT;
        if (hasOffsets || track != null) value.append(',');
        if (hasOffsets) {
            for (int i = 0; i < customOffsetsMs.length; i++) {
                if (i > 0) value.append(':');
                value.append(clamp(customOffsetsMs[i], 0, MAX_CUSTOM_OFFSET_MS));
            }
        }
        if (track != null) value.append(',').append(track.encoded());
        return value.toString();
    }

    private static int[] parseOffsets(String value) {
        String[] parts = value.split(":");
        if (parts.length > CUSTOM_STEP_COUNT) return null;
        int[] offsets = new int[parts.length];
        try {
            for (int i = 0; i < offsets.length; i++) {
                offsets[i] = clamp(Integer.parseInt(parts[i].trim()), 0, MAX_CUSTOM_OFFSET_MS);
            }
            return offsets;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public String summary() {
        if (track != null) return "track · " + track.size() + " · " + track.durationMs() + " ms";
        String repeat = pattern == 0 ? "single" : pattern == 1 ? "double"
                : pattern == 2 ? "triple" : "custom";
        String result = strengthPercent() + "% · " + durationMs + " ms · " + repeat;
        final HgramHapticEffect value = effect == null ? HgramHapticEffect.AUTO : effect;
        if (value != HgramHapticEffect.AUTO) {
            result += " · " + value.csvName();
        }
        return result;
    }

    public static String key(String place) {
        return "haptic_profile_" + (place == null ? PLACE_TOGGLE : place);
    }

    private static String customKey(String place) {
        return key(place) + "_custom_strength";
    }

    private static SharedPreferences preferences() {
        return HgramConfig.preferences();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
