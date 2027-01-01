package xyz.nextalone.nagram.hgram.hsf;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

public class TextEffectsTest {
    private static final HsfEngine ENGINE = HsfEngine.INSTALLED;

    @Test public void stableEffectKeysAndExactDraftSurviveTheNormalOutbox() throws Exception {
        Set<String> keys = new HashSet<>();
        Set<Integer> labels = new HashSet<>();
        String text = "  оставь *текст* 🫂\n";
        for (Effect effect : Effect.values()) {
            assertTrue(keys.add(effect.key));
            assertTrue(labels.add(TextEffects.INSTANCE.labelFor(effect)));
            HsfDraft draft = new HsfDraft(1, 7, 0);
            assertTrue(draft.attach(ENGINE.select(TextEffects.INSTANCE, effect)));
            List<String> sent = new ArrayList<>();
            assertEquals(HsfDraft.Result.SENT, draft.commit(1, 7, 0, text, 4096, sent::add));
            assertEquals(1, sent.size());
            HsfWire parsed = HsfWire.decode(sent.get(0));
            assertEquals("text_effects", parsed.module);
            assertEquals(java.util.Map.of("effect", effect.key), parsed.fields);
            HsfEngine.Frame<?> frame = ENGINE.decode(sent.get(0));
            assertSame(effect, frame.effect());
            assertNull(frame.drawing());
            assertNull(frame.inline());
            assertNull(frame.messageOverlay());
            assertEquals(text, frame.text);
            assertNull(ENGINE.decode(ENGINE.select(TextEffects.INSTANCE, effect).encode(null, 4096)).text);
        }
        assertEquals(Set.of("hearts", "gift", "confetti", "fire", "meteor_shower", "ice", "ink", "laugh",
                "skull", "clown", "popcorn", "peek", "stone", "hug"), keys);
    }

    @Test public void rejectsUnknownOrNonCanonicalEffectsAndAdditionalParameters() throws Exception {
        assertNull(ENGINE.select(TextEffects.INSTANCE, null));
        for (Object bad : List.of("Heart", "FIRE", "gift ", "", "💀", "future", 7L, true, List.of("fire"))) {
            assertNull(ENGINE.decode(HsfWire.encode("text_effects", java.util.Map.of("effect", bad), "draft", 4096)));
        }
        assertNull(ENGINE.decode(HsfWire.encode("text_effects", java.util.Map.of(), "draft", 4096)));
        assertNull(ENGINE.decode(HsfWire.encode("text_effects",
                java.util.Map.of("effect", "gift", "open", true), "draft", 4096)));
    }

    @Test public void everyEffectHasAVisibleHoldAndFadesBackToItsRestingState() {
        Set<Integer> durations = new HashSet<>();
        for (Effect effect : Effect.values()) {
            assertTrue(effect.key, effect.durationMs > 3000 && effect.durationMs <= 4500);
            durations.add(effect.durationMs);
            assertEquals(effect.key, 0, effect.visibility(-1), 0);
            assertEquals(effect.key, 0, effect.visibility(0), 0);
            assertEquals(effect.key, 1, effect.visibility(.5f), 0);
            assertTrue(effect.key, effect.visibility(.97f) > 0 && effect.visibility(.97f) < .5f);
            assertEquals(effect.key, 0, effect.visibility(1), 0);
        }
        assertTrue(durations.size() > 1);
    }

    @Test public void giftsAreScopedToOneScreenAndOneUneditedDelivery() {
        HsfMessage.Gifts gifts = new HsfMessage.Gifts();
        TLRPC.TL_message raw = new TLRPC.TL_message();
        raw.id = 42;
        raw.message = ENGINE.select(TextEffects.INSTANCE, Effect.GIFT).encode("secret", 4096);
        HsfMessage source = HsfMessage.resolve(ENGINE, null, 1, 7, raw);
        assertFalse(gifts.isOpen(source));
        assertTrue(gifts.open(source));
        assertFalse(gifts.open(source));
        assertFalse(new HsfMessage.Gifts().isOpen(source));
        raw.message = new String(raw.message);
        assertTrue(gifts.isOpen(HsfMessage.resolve(ENGINE, null, 1, 7, raw)));
        assertFalse(gifts.isOpen(HsfMessage.resolve(ENGINE, null, 1, 8, raw)));
        assertFalse(gifts.isOpen(HsfMessage.resolve(ENGINE, null, 2, 7, raw)));
        raw.id = 43;
        assertFalse(gifts.isOpen(HsfMessage.resolve(ENGINE, null, 1, 7, raw)));
        raw.id = 42;
        raw.edit_date++;
        assertFalse(gifts.isOpen(HsfMessage.resolve(ENGINE, null, 1, 7, raw)));
        raw.edit_date = 0;
        raw.message = ENGINE.select(TextEffects.INSTANCE, Effect.GIFT).encode("edited", 4096);
        assertFalse(gifts.isOpen(HsfMessage.resolve(ENGINE, null, 1, 7, raw)));
        raw.message = ENGINE.select(TextEffects.INSTANCE, Effect.HEARTS).encode("secret", 4096);
        assertFalse(gifts.open(HsfMessage.resolve(ENGINE, null, 1, 7, raw)));
        gifts.clear();
        assertFalse(gifts.isOpen(source));
    }
}
