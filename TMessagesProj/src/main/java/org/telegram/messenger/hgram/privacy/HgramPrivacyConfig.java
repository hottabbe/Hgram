package org.telegram.messenger.hgram.privacy;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

import java.util.Locale;

/**
 * Authoritative Hgram history/TTL switches.
 *
 * <p>Options that already exist in Nagram/Hgram (ghost mode, protected copy, screenshots,
 * sponsored messages and regex filters) are deliberately not mirrored here: their original
 * settings remain the single source of truth. This class owns only the new local history archive
 * and TTL retention options.</p>
 *
 * <p>Values are cached in an immutable snapshot so {@link #get(Flag)} is a single volatile read
 * after the first load. The first load is the only place that touches SharedPreferences.</p>
 */
public final class HgramPrivacyConfig {

    public enum Flag {
        SAVE_DELETED,
        SAVE_PRIVATE,
        SAVE_GROUPS,
        SAVE_CHANNELS,
        IGNORE_OWN_DELETES,
        SAVE_EDITS,
        SAVE_MEDIA,
        KEEP_AFTER_KICK,
        SAVE_TTL
    }

    private static final String PREFERENCES = "hgram_privacy";
    private static final String KEY_INITIALIZED = "initialized_v1";
    private static final String KEY_DELETED_MARK = "deleted_mark";
    private static final String KEY_EDITED_MARK = "edited_mark";

    private static final int MAX_MARK_LENGTH = 64;

    private static final Object LOCK = new Object();
    private static final boolean[] DEFAULTS = new boolean[Flag.values().length];

    static {
        DEFAULTS[Flag.SAVE_DELETED.ordinal()] = false;
        DEFAULTS[Flag.SAVE_PRIVATE.ordinal()] = true;
        DEFAULTS[Flag.SAVE_GROUPS.ordinal()] = true;
        DEFAULTS[Flag.SAVE_CHANNELS.ordinal()] = true;
        DEFAULTS[Flag.IGNORE_OWN_DELETES.ordinal()] = true;
        DEFAULTS[Flag.SAVE_EDITS.ordinal()] = false;
        DEFAULTS[Flag.SAVE_MEDIA.ordinal()] = false;
        DEFAULTS[Flag.KEEP_AFTER_KICK.ordinal()] = true;
        DEFAULTS[Flag.SAVE_TTL.ordinal()] = false;
    }

    private static volatile Snapshot snapshot;

    private HgramPrivacyConfig() {
    }

    /** Loads the snapshot early when the app context is already available. Safe to call often. */
    public static void warmUp() {
        snapshot();
    }

    public static boolean get(Flag flag) {
        if (flag == null) {
            return false;
        }
        return snapshot().flags[flag.ordinal()];
    }

    public static void set(Flag flag, boolean value) {
        if (flag == null) {
            return;
        }
        synchronized (LOCK) {
            final Snapshot current = snapshot();
            final boolean[] flags = current.flags.clone();
            flags[flag.ordinal()] = value;

            snapshot = new Snapshot(flags, current.deletedMark, current.editedMark);
            writeFlags(current.flags, flags);
        }
    }

    public static String getDeletedMark() {
        return snapshot().deletedMark;
    }

    public static void setDeletedMark(String value) {
        final String mark = normalizeMark(value);
        synchronized (LOCK) {
            final Snapshot current = snapshot();
            if (mark.equals(current.deletedMark)) {
                return;
            }
            snapshot = new Snapshot(current.flags, mark, current.editedMark);
            final SharedPreferences preferences = preferences();
            if (preferences != null) {
                preferences.edit().putString(KEY_DELETED_MARK, mark).apply();
            }
        }
    }

    public static String getEditedMark() {
        return snapshot().editedMark;
    }

    public static void setEditedMark(String value) {
        final String mark = normalizeMark(value);
        synchronized (LOCK) {
            final Snapshot current = snapshot();
            if (mark.equals(current.editedMark)) {
                return;
            }
            snapshot = new Snapshot(current.flags, current.deletedMark, mark);
            final SharedPreferences preferences = preferences();
            if (preferences != null) {
                preferences.edit().putString(KEY_EDITED_MARK, mark).apply();
            }
        }
    }

    private static Snapshot snapshot() {
        Snapshot current = snapshot;
        if (current != null) {
            return current;
        }
        synchronized (LOCK) {
            current = snapshot;
            if (current != null) {
                return current;
            }
            final Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                // Do not cache defaults before the application context exists; a later call must
                // still be able to read user settings.
                return Snapshot.defaults();
            }
            current = load(context);
            snapshot = current;
            return current;
        }
    }

    private static Snapshot load(Context context) {
        final SharedPreferences preferences = context.getSharedPreferences(
                PREFERENCES, Context.MODE_PRIVATE);
        final boolean initialized = readBoolean(preferences, KEY_INITIALIZED, false);
        final boolean[] flags = DEFAULTS.clone();

        for (Flag flag : Flag.values()) {
            final String key = key(flag);
            if (preferences.contains(key)) {
                flags[flag.ordinal()] = readBoolean(preferences, key, flags[flag.ordinal()]);
            }
        }

        final String deletedMark = normalizeMark(readString(preferences, KEY_DELETED_MARK, ""));
        final String editedMark = normalizeMark(readString(preferences, KEY_EDITED_MARK, ""));

        if (!initialized) {
            final SharedPreferences.Editor editor = preferences.edit();
            for (Flag flag : Flag.values()) {
                editor.putBoolean(key(flag), flags[flag.ordinal()]);
            }
            editor.putString(KEY_DELETED_MARK, deletedMark);
            editor.putString(KEY_EDITED_MARK, editedMark);
            editor.putBoolean(KEY_INITIALIZED, true);
            editor.apply();
        }

        return new Snapshot(flags, deletedMark, editedMark);
    }

    private static boolean readBoolean(SharedPreferences preferences, String key, boolean fallback) {
        try {
            return preferences.getBoolean(key, fallback);
        } catch (ClassCastException ignored) {
            return fallback;
        }
    }

    private static String readString(SharedPreferences preferences, String key, String fallback) {
        try {
            final String value = preferences.getString(key, fallback);
            return value == null ? fallback : value;
        } catch (ClassCastException ignored) {
            return fallback;
        }
    }

    private static void writeFlags(boolean[] before, boolean[] after) {
        final SharedPreferences preferences = preferences();
        if (preferences == null) {
            return;
        }
        final SharedPreferences.Editor editor = preferences.edit();
        boolean changed = false;
        for (Flag flag : Flag.values()) {
            final int index = flag.ordinal();
            if (before[index] != after[index]) {
                editor.putBoolean(key(flag), after[index]);
                changed = true;
            }
        }
        if (changed) {
            editor.putBoolean(KEY_INITIALIZED, true);
            editor.apply();
        }
    }

    private static String normalizeMark(String value) {
        if (value == null) {
            return "";
        }
        String mark = value.trim();
        if (mark.length() > MAX_MARK_LENGTH) {
            mark = mark.substring(0, MAX_MARK_LENGTH);
        }
        return mark;
    }

    private static SharedPreferences preferences() {
        final Context context = ApplicationLoader.applicationContext;
        return context == null ? null
                : context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static String key(Flag flag) {
        return "flag_" + flag.name().toLowerCase(Locale.US);
    }

    private static final class Snapshot {
        final boolean[] flags;
        final String deletedMark;
        final String editedMark;

        Snapshot(boolean[] flags, String deletedMark, String editedMark) {
            this.flags = flags.clone();
            this.deletedMark = deletedMark == null ? "" : deletedMark;
            this.editedMark = editedMark == null ? "" : editedMark;
        }

        static Snapshot defaults() {
            return new Snapshot(DEFAULTS, "", "");
        }
    }
}
