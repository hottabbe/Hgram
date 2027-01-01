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
        // Local timing in milliseconds: total, entrance, and final fade.
        HEARTS("hearts", R.string.HsfEffectHearts, "❤", 0xffec4675, 3400, 250, 780),
        GIFT("gift", R.string.HsfEffectGift, "🎁", 0xffed526b, 3600, 170, 950),
        CONFETTI("confetti", R.string.HsfEffectConfetti, "🎉", 0xff9a62f5, 3800, 140, 950),
        FIRE("fire", R.string.HsfEffectFire, "🔥", 0xffff7625, 4000, 300, 1000),
        METEORS("meteor_shower", R.string.HsfEffectMeteors, "☄", 0xff736bff, 4200, 220, 850),
        ICE("ice", R.string.HsfEffectIce, "❄", 0xff3cbbea, 4500, 480, 1250),
        INK("ink", R.string.HsfEffectInk, "🖋", 0xff6253d1, 3600, 230, 900),
        LAUGH("laugh", R.string.HsfEffectLaugh, "😂", 0xffffbb24, 3100, 170, 700),
        SKULL("skull", R.string.HsfEffectSkull, "💀", 0xff9c84cc, 4200, 420, 1150),
        CLOWN("clown", R.string.HsfEffectClown, "🤡", 0xffff5052, 3300, 190, 720),
        POPCORN("popcorn", R.string.HsfEffectPopcorn, "🍿", 0xffed9933, 3800, 220, 840),
        PEEK("peek", R.string.HsfEffectPeek, "👀", 0xff5e9dd9, 3200, 200, 720),
        STONE("stone", R.string.HsfEffectStone, "🗿", 0xff89929b, 3700, 220, 1100),
        HUG("hug", R.string.HsfEffectHug, "🫂", 0xff5395f5, 3900, 360, 1050);

        final String key, emoji;
        @StringRes public final int label;
        final int color;
        final int durationMs;
        private final int entranceMs, fadeMs;

        Effect(String key, int label, String emoji, int color, int durationMs, int entranceMs, int fadeMs) {
            this.key = key;
            this.label = label;
            this.emoji = emoji;
            this.color = color;
            this.durationMs = durationMs;
            this.entranceMs = entranceMs;
            this.fadeMs = fadeMs;
        }

        float visibility(float progress) {
            float elapsed = progress * durationMs;
            return Math.max(0, Math.min(1, Math.min(elapsed / entranceMs, (durationMs - elapsed) / fadeMs)));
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
