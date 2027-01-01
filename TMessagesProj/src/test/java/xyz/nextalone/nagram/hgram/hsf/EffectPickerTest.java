package xyz.nextalone.nagram.hgram.hsf;

import android.app.Activity;
import android.app.Application;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSystemClock;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.hgram.HgramAntiPeek;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34, shadows = {HsfAndroidTest.NoJni.class, HsfAndroidTest.LocalLanguages.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EffectPickerTest {
    private Activity activity;

    @Before public void setup() {
        ApplicationLoader.applicationContext = ApplicationProvider.getApplicationContext();
        ApplicationLoader.applicationHandler = new Handler(ApplicationLoader.applicationContext.getMainLooper());
        AndroidUtilities.density = 1;
        AndroidUtilities.displaySize.set(400, 800);
        NekoConfig.cachePath.setConfigString(ApplicationLoader.applicationContext.getCacheDir().getAbsolutePath());
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        Theme.createChatResources(activity, false);
        SharedConfig.setAnimationsEnabled(true);
        LiteMode.toggleFlag(LiteMode.FLAG_ANIMATED_STICKERS_CHAT, true);
        LiteMode.setPowerSaverLevel(0);
    }

    private AlertDialog picker(List<Effect> accepted) {
        AlertDialog dialog = TextEffects.INSTANCE.edit(activity, null, "typed draft", accepted::add);
        assertTrue(dialog.isShowing());
        shadowOf(Looper.getMainLooper()).idle();
        View container = dialog.getContainerView();
        container.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(650, View.MeasureSpec.AT_MOST));
        container.layout(0, 0, container.getMeasuredWidth(), container.getMeasuredHeight());
        return dialog;
    }

    private static Bitmap draw(View preview, boolean text) {
        Bitmap frame = Bitmap.createBitmap(preview.getWidth(), preview.getHeight(), Bitmap.Config.ARGB_8888);
        String drawn = HsfAndroidTest.captureText(preview, frame);
        assertEquals(text ? "typed draft" : "", drawn);
        return frame;
    }

    @Test public void livePickerPreviewsEveryChoiceAndOnlyApplyAcceptsTheLastOne() {
        assertTrue(HsfPlayback.motionEnabled());
        List<Effect> accepted = new ArrayList<>();
        AlertDialog dialog = picker(accepted);
        View preview = dialog.getContainerView().getChildAt(0);
        assertTrue(preview instanceof EffectPicker.Preview);
        assertTrue(preview.isAttachedToWindow());
        Bitmap resting = draw(preview, true);
        ShadowSystemClock.advanceBy(Duration.ofMillis(825));
        assertTrue(resting.sameAs(draw(preview, true)));
        for (Effect effect : Effect.values()) {
            TextView button = dialog.getContainerView().findViewWithTag(effect);
            assertEquals(LocaleController.getString(effect.label), button.getText().toString());
            assertFalse(button.getText().toString().startsWith("LOC_ERR"));
            assertNotNull(effect.key, button.getCompoundDrawablesRelative()[0]);
            assertTrue(button.performClick());
            assertTrue(button.isSelected());
            assertTrue(preview.getContentDescription().toString().contains(button.getText()));
            Bitmap initial = draw(preview, effect != Effect.GIFT);
            ShadowSystemClock.advanceBy(Duration.ofMillis(825));
            Bitmap active = draw(preview, true);
            assertFalse(effect.key, active.sameAs(initial));
            ShadowSystemClock.advanceBy(Duration.ofMillis(1400));
            Bitmap late = draw(preview, true);
            assertFalse(effect.key, active.sameAs(late));
            ShadowSystemClock.advanceBy(Duration.ofMillis(effect.durationMs - 2225 + (effect == Effect.GIFT ? 450 : 0)));
            assertFalse(effect.key, late.sameAs(draw(preview, true)));
            assertTrue(accepted.isEmpty());
        }
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        assertEquals(List.of(Effect.HUG), accepted);
        assertTrue(dialog.isDismissed());
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        AlertDialog cancel = picker(accepted);
        cancel.getContainerView().findViewWithTag(Effect.GIFT).performClick();
        cancel.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        picker(accepted).cancel();
        picker(accepted).dismiss();
        assertEquals(List.of(Effect.HUG), accepted);
    }

    @Test public void previewStopsOffscreenAndHonorsAntiPeekAndReducedMotion() {
        AlertDialog dialog = picker(new ArrayList<>());
        View preview = dialog.getContainerView().getChildAt(0);
        dialog.getContainerView().findViewWithTag(Effect.FIRE).performClick();
        Bitmap idle = draw(preview, true);
        ShadowSystemClock.advanceBy(Duration.ofMillis(300));
        assertFalse(idle.sameAs(draw(preview, true)));
        preview.setVisibility(View.INVISIBLE);
        preview.setVisibility(View.VISIBLE);
        assertTrue(idle.sameAs(draw(preview, true)));
        HgramAntiPeek.setActive(true, true);
        try {
            draw(preview, false);
        } finally {
            HgramAntiPeek.setActive(false, true);
        }
        LiteMode.toggleFlag(LiteMode.FLAG_ANIMATED_STICKERS_CHAT, false);
        assertFalse(HsfPlayback.motionEnabled());
        dialog.getContainerView().findViewWithTag(Effect.GIFT).performClick();
        Bitmap wrapped = draw(preview, false);
        ShadowSystemClock.advanceBy(Duration.ofMillis(950));
        assertTrue(wrapped.sameAs(draw(preview, false)));
        preview.performClick();
        assertFalse(wrapped.sameAs(draw(preview, true)));
        dialog.dismiss();
    }

    @Test public void allBubbleTreatmentsFollowTheTelegramContourAndStopWithTheirSource() {
        HashSet<Integer> treatments = new HashSet<>();
        HsfPlayback playback = new HsfPlayback();
        MessageDrawable bubble = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, false);
        bubble.setBounds(54, 4, 225, 49);
        bubble.setTop(0, 300, 240, 0, 0, 0, false, false);
        Bitmap art = Bitmap.createBitmap(300, 60, Bitmap.Config.ARGB_8888);
        Bitmap overlay = Bitmap.createBitmap(300, 240, Bitmap.Config.ARGB_8888);
        Canvas body = new Canvas(art), chat = new Canvas(overlay);
        for (Effect effect : Effect.values()) {
            TLRPC.TL_message raw = new TLRPC.TL_message();
            raw.id = 42;
            raw.message = HsfEngine.INSTALLED.select(TextEffects.INSTANCE, effect).encode("test", 4096);
            HsfMessage source = HsfMessage.resolve(HsfEngine.INSTALLED, null, 1, 7, raw);
            HsfCard card = new HsfCard(source, true);
            card.measure(200);
            assertFalse(playback.active());
            art.eraseColor(Color.TRANSPARENT);
            overlay.eraseColor(Color.TRANSPARENT);
            card.drawBackground(body, bubble, 1);
            assertEquals(0, art.getPixel(54, 4));
            assertEquals(0, art.getPixel(220, 4));
            assertNotEquals(0, art.getPixel(100, 25));
            assertTrue(effect.key, Color.alpha(art.getPixel(100, 25)) <= 21);
            int[] pixels = new int[art.getWidth() * art.getHeight()];
            art.getPixels(pixels, 0, 300, 0, 0, 300, 60);
            assertTrue(effect.key, treatments.add(Arrays.hashCode(pixels)));
            Bitmap still = art.copy(Bitmap.Config.ARGB_8888, false);
            AtomicBoolean visible = new AtomicBoolean(true);
            AtomicBoolean hasBounds = new AtomicBoolean(true);
            HsfPlayback.Bubble target = (message, progress, bounds) -> {
                assertSame(source, message);
                if (!hasBounds.get()) return;
                card.frame(progress, bounds, 0, 125);
                assertEquals(new RectF(54, 129, 225, 174), bounds);
            };
            assertTrue(effect.key, playback.start(source, visible::get, target, 0));
            int saved = chat.getSaveCount();
            assertTrue(effect.key, playback.draw(chat, 300, 40, 205, 680));
            assertEquals(saved, chat.getSaveCount());
            int drawn = 0;
            for (int y = 0; y < 240; y++) {
                for (int x = 0; x < 300; x++) {
                    if (overlay.getPixel(x, y) == 0) continue;
                    assertTrue(effect.key, y >= 40 && y < 132);
                    drawn++;
                }
            }
            assertTrue(effect.key, drawn > 0);
            art.eraseColor(0);
            card.drawBackground(body, bubble, 1);
            assertFalse(effect.key, art.sameAs(still));
            assertTrue(effect.key, Color.alpha(art.getPixel(100, 25)) <= 21);
            assertTrue(effect.key, playback.draw(chat, 300, 40, 205, effect.durationMs - 1));
            assertFalse(effect.key, playback.draw(chat, 300, 40, 205, effect.durationMs));
            art.eraseColor(0);
            card.drawBackground(body, bubble, 1);
            assertTrue(effect.key, art.sameAs(still));
            assertTrue(effect.key, playback.start(source, visible::get, target, 0));
            visible.set(false);
            assertFalse(playback.draw(chat, 300, 40, 205, 750));
            visible.set(true);
            assertFalse(playback.draw(chat, 300, 40, 205, 775));
            art.eraseColor(0);
            card.drawBackground(body, bubble, 1);
            assertTrue(effect.key, art.sameAs(still));
            assertTrue(effect.key, playback.start(source, visible::get, target, 0));
            assertTrue(effect.key, playback.draw(chat, 300, 40, 205, 680));
            hasBounds.set(false);
            assertFalse(effect.key, playback.draw(chat, 300, 40, 205, 681));
        }
        assertEquals(14, treatments.size());
    }

    @Test public void tallBubbleEmitsIntoTheMarginWithoutCoveringTheTextOrControls() {
        EffectAnimation animation = new EffectAnimation(Effect.CONFETTI);
        animation.bounds.set(4, -30, 208, 950);
        Bitmap frame = Bitmap.createBitmap(320, 500, Bitmap.Config.ARGB_8888);
        assertTrue(HsfPlayback.paint(animation, new Canvas(frame), 0, 35, 320, 420, .3f));
        int count = 0;
        for (int y = 0; y < 500; y++) {
            for (int x = 0; x < 320; x++) {
                if (frame.getPixel(x, y) == 0) continue;
                assertTrue(x >= 208 && y >= 35 && y < 420);
                count++;
            }
        }
        assertTrue(count > 0);
        animation.release();
    }
}
