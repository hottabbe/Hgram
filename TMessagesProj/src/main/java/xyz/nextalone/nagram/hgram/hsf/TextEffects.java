package xyz.nextalone.nagram.hgram.hsf;

import android.content.Context;

import androidx.annotation.StringRes;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.util.Collections;
import java.util.Map;
import java.util.function.Consumer;

/** HSF v1 text_effects: fields = {"effect":"hearts"}. Only the stable key travels. */
public final class TextEffects extends HsfModule.Attachment<TextEffects.Effect> {
    public static final TextEffects INSTANCE = new TextEffects();

    public enum Effect {
        // Use the exact emoji.pack keys (without emoji presentation selectors).
        HEARTS("hearts", R.string.HsfEffectHearts, "❤", 0xffec4675),
        GIFT("gift", R.string.HsfEffectGift, "🎁", 0xffed526b),
        CONFETTI("confetti", R.string.HsfEffectConfetti, "🎉", 0xff9a62f5),
        FIRE("fire", R.string.HsfEffectFire, "🔥", 0xffff7625),
        METEORS("meteor_shower", R.string.HsfEffectMeteors, "☄", 0xff736bff),
        ICE("ice", R.string.HsfEffectIce, "❄", 0xff3cbbea),
        INK("ink", R.string.HsfEffectInk, "🖋", 0xff6253d1),
        LAUGH("laugh", R.string.HsfEffectLaugh, "😂", 0xffffbb24),
        SKULL("skull", R.string.HsfEffectSkull, "💀", 0xff9c84cc),
        CLOWN("clown", R.string.HsfEffectClown, "🤡", 0xffff5052),
        POPCORN("popcorn", R.string.HsfEffectPopcorn, "🍿", 0xffed9933),
        PEEK("peek", R.string.HsfEffectPeek, "👀", 0xff5e9dd9),
        STONE("stone", R.string.HsfEffectStone, "🗿", 0xff89929b),
        HUG("hug", R.string.HsfEffectHug, "🫂", 0xff5395f5);

        final String key, emoji;
        @StringRes public final int label;
        final int color;

        Effect(String key, int label, String emoji, int color) {
            this.key = key;
            this.label = label;
            this.emoji = emoji;
            this.color = color;
        }
    }

    private TextEffects() {
        super("text_effects", R.string.HsfTextEffects, true);
    }

    @Override public AlertDialog edit(Context context, Theme.ResourcesProvider theme, CharSequence draftText,
                                      Consumer<Effect> accept) {
        return EffectPicker.show(context, theme, draftText, accept);
    }

    @Override public int labelFor(Effect choice) { return choice.label; }

    @Override protected Effect validate(Map<String, Object> fields) {
        if (fields.size() != 1 || !(fields.get("effect") instanceof String key)) return null;
        for (Effect effect : Effect.values()) if (effect.key.equals(key)) return effect;
        return null;
    }

    @Override protected Map<String, Object> serialize(Effect choice) {
        return Collections.singletonMap("effect", choice.key);
    }

    @Override protected Painter dialogOverlay(Effect choice) {
        return new EffectAnimation(choice);
    }
}
