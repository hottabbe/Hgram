package xyz.nextalone.nagram.hgram.hsf;

import android.content.Context;
import android.graphics.Canvas;

import androidx.annotation.StringRes;

import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.util.Map;
import java.util.function.Consumer;

/**
 * A compiled, stateless descriptor. T must be immutable. Only local picker actions open editors.
 * Validation and painting must be pure: no IO, commands, timers, retained views or shared state.
 */
public abstract class HsfModule<T> {
    public final String id;
    @StringRes public final int label;
    public final boolean hasDialogEffect;

    protected HsfModule(String id, @StringRes int label, boolean hasDialogEffect) {
        this.id = id;
        this.label = label;
        this.hasDialogEffect = hasDialogEffect;
    }

    /** A sheet-based module returns a choice for the composer chip. Live drawing owns the chat
     * surface instead and confirms its selection on the editor's Send button. */
    public abstract static class Attachment<T> extends HsfModule<T> {
        protected Attachment(String id, @StringRes int label, boolean hasDialogEffect) {
            super(id, label, hasDialogEffect);
        }

        /** Return the shown dialog so that the composer can dismiss it on pause or navigation. */
        public abstract AlertDialog edit(Context context, Theme.ResourcesProvider theme, CharSequence draftText,
                                         Consumer<T> accept);

        @StringRes public int labelFor(T choice) { return label; }
    }

    /** Reject missing, unknown, mistyped or out-of-range fields by returning null. */
    protected abstract T validate(Map<String, Object> fields);
    protected abstract Map<String, Object> serialize(T value);

    /** Canvas coordinates are local and clipped. Only dialog effects advance (progress 0..1). */
    @FunctionalInterface
    public interface Painter {
        void draw(Canvas canvas, int width, int height, float progress);
    }

    protected Painter inline(T value) { return null; }
    protected Painter messageOverlay(T value) { return null; }
    protected Painter dialogOverlay(T value) { return null; }
}
