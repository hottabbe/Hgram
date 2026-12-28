package xyz.nextalone.nagram.hgram.hsf;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.GridLayoutManagerFixed;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper.SendMessageParams;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.TranslateController;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;

import xyz.nextalone.nagram.helper.MessageHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.hgram.HgramAntiPeek;

import static org.junit.Assert.*;
import static xyz.nextalone.nagram.hgram.hsf.TextEffects.Effect;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34, shadows = {HsfAndroidTest.NoJni.class, HsfAndroidTest.LocalLanguages.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HsfAndroidTest {
    @Implements(ConnectionsManager.class)
    public static class NoJni {
        @Implementation protected static int native_isTestBackend(int account) { return 0; }
    }

    // Attaching a real dialog drains the UI queue, including LocaleController's startup language sync.
    @Implements(LocaleController.class)
    public static class LocalLanguages {
        @Implementation protected void loadRemoteLanguages(int account) {}
    }

    private Context context;
    private int linkClicks, effectClicks;
    private final HsfMessage.Gifts gifts = new HsfMessage.Gifts();
    private final HsfEngineTest.TestModule module = new HsfEngineTest.TestModule(R.string.HsfAttach) {
        @Override protected Painter inline(Long value) {
            inline++;
            return (canvas, w, h, p) -> canvas.drawColor(Color.GREEN);
        }

        @Override protected Painter messageOverlay(Long value) {
            overlay++;
            return (canvas, w, h, p) -> canvas.drawColor(Color.RED);
        }

        @Override protected Painter dialogOverlay(Long value) {
            dialog++;
            return (canvas, w, h, p) -> {
                assertEquals(0.5f, p, 0.001f);
                canvas.drawColor(Color.BLUE);
            };
        }
    };
    private final HsfEngine engine = new HsfEngine(module);

    @Before public void setup() {
        context = ApplicationLoader.applicationContext = ApplicationProvider.getApplicationContext();
        AndroidUtilities.density = 1;
        NekoConfig.cachePath.setConfigString(context.getCacheDir().getAbsolutePath());
    }

    @Test public void actualMessageObjectInvalidatesEditsAndKeepsNativeTextAndPrivacy() {
        TLRPC.TL_message raw = new TLRPC.TL_message();
        raw.id = 5;
        raw.dialog_id = 7;
        raw.message = engine.select(module, 2L).encode("hello", 4096);
        MessageObject message = new MessageObject(1, raw, false, false);
        String original = raw.message;
        CharSequence displayed = message.messageText;
        HsfMessage first = message.resolveHsf(engine);
        assertNotNull(first);
        assertTrue(message.isCurrentHsf(first));
        assertSame(first, message.resolveHsf(engine));
        assertSame(displayed, message.messageText);
        assertSame(original, raw.message);
        raw.message = "plain";
        assertFalse(message.isCurrentHsf(first));
        assertNull(message.resolveHsf(engine));
        raw.message = original;
        assertNotSame(first, message.resolveHsf(engine));
        message.isHgramDeleted = true;
        assertNull(message.resolveHsf(engine));
        message.isHgramDeleted = false;
        message.preview = true;
        assertNull(message.resolveHsf(engine));
        message.preview = false;
        message.translated = true;
        HsfMessage translated = message.resolveHsf(engine);
        assertNotNull(translated);
        assertTrue(message.isCurrentHsf(translated));
        assertFalse(TranslateController.isTranslatable(message));
        assertFalse(MessageHelper.isMessageObjectAutoTranslatable(message));
        raw.translatedText = new TLRPC.TL_textWithEntities();
        raw.translatedText.text = "Cached translation";
        message.translatedLocally = true;
        message.messageText = raw.translatedText.text;
        Theme.createChatResources(context, false);
        assertTrue(message.updateTranslation());
        assertFalse(message.translated);
        assertFalse(message.translatedLocally);
        assertEquals(original, message.messageText.toString());
        assertSame(translated, message.resolveHsf(engine));
        raw.dialog_id = org.telegram.messenger.DialogObject.makeEncryptedDialogId(7);
        assertNull(message.resolveHsf(engine));
        assertEquals(0, module.edits + module.inline + module.overlay + module.dialog);
    }

    @Test public void actualTextParamsKeepRootAndDisableRewritesPreviewsAndBilling() {
        HsfDraft draft = new HsfDraft(1, -7, 42);
        assertTrue(draft.attach(engine.select(module, 2L)));
        String text = "  *test* 😃\n";
        TLRPC.TL_message raw = new TLRPC.TL_message();
        raw.id = 42;
        raw.dialog_id = -7;
        raw.message = "topic";
        MessageObject root = new MessageObject(1, raw, false, false);
        ArrayList<SendMessageParams> queued = new ArrayList<>();
        assertEquals(HsfDraft.Result.REJECTED, draft.send(1, -7, 42, null, text, 4096, queued::add));
        raw.dialog_id = -8;
        assertEquals(HsfDraft.Result.REJECTED, draft.send(1, -7, 42, root, text, 4096, queued::add));
        raw.dialog_id = -7;
        assertEquals(HsfDraft.Result.REJECTED, draft.send(1, -7, 42, root, text, 4096, SendMessageParams::wasQueuedLocally));
        assertTrue(draft.pending());
        assertEquals(HsfDraft.Result.SENT, draft.send(1, -7, 42, root, text, 4096, queued::add));
        assertEquals(1, queued.size());
        SendMessageParams params = queued.get(0);
        assertEquals(-7, params.peer);
        assertSame(root, params.replyToMsg);
        assertSame(root, params.replyToTopMsg);
        assertTrue(params.requireFree);
        assertFalse(params.canUsePangu);
        assertFalse(params.canSendGames);
        assertFalse(params.searchLinks);
        assertNull(params.entities);
        assertNull(params.webPage);
        assertNull(params.caption);
        assertEquals(text, engine.decode(params.message).text);
        assertEquals("topic", raw.message);
    }

    @Test public void cardAndDialogAreClippedAndOnlyAShortHeaderTapStartsPlayback() {
        Theme.chat_msgTextPaint = new TextPaint();
        Theme.chat_msgTextPaint.setTextSize(16);
        TLRPC.TL_message raw = new TLRPC.TL_message();
        raw.id = 5;
        raw.message = engine.select(module, 2L).encode("hello\nмир", 4096);
        HsfMessage source = HsfMessage.resolve(engine, null, 1, -7, raw);
        HsfCard card = new HsfCard(source);
        HsfPlayback playback = new HsfPlayback();
        Runnable tap = () -> playback.start(source, () -> source.matches(1, -7, raw), 100);
        int height = card.measure(200);
        assertTrue(height > 48);
        assertTrue(card.description().endsWith("\nhello\nмир"));
        assertFalse(touch(card, MotionEvent.ACTION_DOWN, 10, 10, tap));
        Bitmap bitmap = Bitmap.createBitmap(240, 100 + height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        int saved = canvas.getSaveCount();
        int validations = module.validations;
        for (int i = 0; i < 3; i++) {
            card.draw(canvas, 20, 10, 90, false, null);
            assertEquals(saved, canvas.getSaveCount());
        }
        assertEquals(1, module.inline);
        assertEquals(1, module.overlay);
        assertEquals(validations, module.validations);
        assertEquals(Color.RED, bitmap.getPixel(30, 11));
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(19, 20));
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(30, 10 + height));
        assertEquals(Color.GREEN, bitmap.getPixel(35, 22));
        assertFalse(touch(card, MotionEvent.ACTION_DOWN, 165, 10, tap));
        assertTrue(touch(card, MotionEvent.ACTION_DOWN, 125, 10, tap));
        assertTrue(touch(card, MotionEvent.ACTION_MOVE, 190, 20, tap));
        touch(card, MotionEvent.ACTION_UP, 125, 30, tap);
        touch(card, MotionEvent.ACTION_DOWN, 125, 10, tap);
        touch(card, MotionEvent.ACTION_UP, 125, 11 + ViewConfiguration.getLongPressTimeout(), tap);
        touch(card, MotionEvent.ACTION_DOWN, 125, 10, tap);
        card.cancelTouch();
        touch(card, MotionEvent.ACTION_UP, 125, 30, tap);
        assertEquals(0, module.dialog);
        assertTrue(touch(card, MotionEvent.ACTION_DOWN, 125, 10, tap));
        assertTrue(touch(card, MotionEvent.ACTION_UP, 125, 30, tap));
        assertEquals(1, module.dialog);
        assertTrue(playback.draw(canvas, 240, 30, 120, 100 + HsfPlayback.DURATION_MS / 2));
        assertEquals(Color.GREEN, bitmap.getPixel(30, 29));
        assertEquals(Color.BLUE, bitmap.getPixel(30, 30));
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(35, 122));
        assertEquals(saved, canvas.getSaveCount());
        playback.stop(source);
        assertFalse(playback.active());
    }

    private ChatMessageCell attach(MessageObject message) {
        return attach(message, engine);
    }

    private ChatMessageCell attach(MessageObject message, HsfEngine registry) {
        ApplicationLoader.applicationHandler = new Handler(context.getMainLooper());
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        AndroidUtilities.displaySize.set(400, 800);
        Theme.createChatResources(context, false);
        RecyclerView list = new RecyclerView(activity);
        list.setLayoutManager(new LinearLayoutManager(activity));
        activity.setContentView(list);
        ChatMessageCell cell = new ChatMessageCell(activity, 1);
        cell.setFullyDraw(true);
        cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
            @Override public boolean canPerformActions() { return true; }
            @Override public HsfEngine getHsfEngine(ChatMessageCell view, MessageObject message) {
                return view.isBoundToChatList(list) && message.currentAccount == 1 && message.getDialogId() == 7 ? registry : null;
            }
            @Override public void didPressUrl(ChatMessageCell view, CharacterStyle url, boolean longPress) { linkClicks++; }
            @Override public boolean isHsfGiftOpen(HsfMessage source) { return gifts.isOpen(source); }
            @Override public void didPressHsf(ChatMessageCell view, HsfMessage source) {
                effectClicks++;
                if (gifts.open(source)) view.refreshHsf();
            }
        });
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            { setHasStableIds(true); }
            @Override public long getItemId(int position) { return message.stableId; }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                return new RecyclerView.ViewHolder(cell) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                assertNull(cell.getParent());
                cell.setMessageObject(message, null, false, false, false);
            }
            @Override public void onViewAttachedToWindow(RecyclerView.ViewHolder holder) { cell.refreshHsf(); }
            @Override public int getItemCount() { return 1; }
        });
        list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 400, 800);
        assertSame(list, cell.getParent());
        return cell;
    }

    private static TLRPC.TL_message ordinary(int id, String text) {
        TLRPC.TL_message raw = new TLRPC.TL_message();
        raw.id = id;
        raw.dialog_id = 7;
        raw.peer_id = new TLRPC.TL_peerUser();
        raw.peer_id.user_id = 7;
        raw.message = text;
        return raw;
    }

    private static ChatDrawing.Drawing ink(int color) {
        return new ChatDrawing.Drawing(ChatDrawing.SPACE, List.of(
                new ChatDrawing.Stroke(ChatDrawing.PEN, 32, color & 0xffffff, new int[]{512, 128})));
    }

    private static MessageObject carrier(int id, int anchor, int color) {
        String text = HsfEngine.INSTALLED.select(ChatDrawing.INSTANCE, ink(color)).encode("hello", 4096);
        TLRPC.TL_message raw = ordinary(id, text);
        raw.reply_to = new TLRPC.TL_messageReplyHeader();
        raw.reply_to.reply_to_msg_id = anchor;
        raw.flags |= TLRPC.MESSAGE_FLAG_REPLY;
        return new MessageObject(1, raw, false, false);
    }

    private static int pixel(ChatDrawingLayer layer, int x, int y) {
        Bitmap result = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        layer.draw(canvas, 20, 700);
        int color = result.getPixel(x, y);
        result.recycle();
        return color;
    }

    @Test public void loadedDrawingFollowsAttachedTargetWithoutCarrierCellAndHidesOnReuse() {
        MessageObject anchor = new MessageObject(1, ordinary(7, "target"), false, false);
        ChatMessageCell cell = attach(anchor, HsfEngine.INSTALLED);
        RecyclerView list = (RecyclerView) cell.getParent();
        assertEquals(1, list.getChildCount());
        cell.setY(180 - cell.getHeight());
        AtomicBoolean active = new AtomicBoolean(true);
        ChatDrawingLayer layer = new ChatDrawingLayer(list, (a, d, t) -> active.get(), m -> false);
        MessageObject drawing = carrier(800, 7, Color.RED);
        layer.sync(1, 7, 0, false, List.of(drawing));
        assertEquals(0, layer.spaceBelow(cell));
        assertEquals(0, pixel(layer, 200, 230));
        layer.sync(1, 7, 0, false, List.of(drawing, anchor));
        assertSame(cell, layer.nearest(160));
        assertEquals(150, layer.spaceBelow(cell));
        assertEquals(Color.RED, pixel(layer, 200, 230));
        cell.setY(cell.getY() + 200);
        assertEquals(0, pixel(layer, 200, 230));
        assertEquals(Color.RED, pixel(layer, 200, 430));
        MessageObject newer = carrier(801, 7, Color.BLUE);
        layer.sync(1, 7, 0, false, List.of(newer, anchor, drawing));
        assertEquals(Color.BLUE, pixel(layer, 200, 430));
        assertEquals(150, layer.spaceBelow(cell));
        newer.deleted = true;
        assertEquals(Color.RED, pixel(layer, 200, 430));
        anchor.messageOwner.hide = true;
        assertEquals(0, pixel(layer, 200, 430));
        assertEquals(0, layer.spaceBelow(cell));
        anchor.messageOwner.hide = false;
        active.set(false);
        assertEquals(0, pixel(layer, 200, 430));
        assertEquals(0, layer.spaceBelow(cell));
        active.set(true);
        HgramAntiPeek.setActive(true, true);
        try {
            assertEquals(0, pixel(layer, 200, 430));
            assertEquals(0, layer.spaceBelow(cell));
        } finally {
            HgramAntiPeek.setActive(false, true);
        }
        assertEquals(Color.RED, pixel(layer, 200, 430));
        cell.setMessageObject(new MessageObject(1, ordinary(25, "recycled"), false, false), null, false, false, false);
        assertEquals(0, pixel(layer, 200, 430));
        assertEquals(0, layer.spaceBelow(cell));
        cell.setMessageObject(anchor, null, false, false, false);
        assertEquals(Color.RED, pixel(layer, 200, 430));
        drawing.messageOwner.message = "edited out";
        assertEquals(0, pixel(layer, 200, 430));
        assertEquals(0, layer.spaceBelow(cell));
        layer.sync(1, 7, 0, false, List.of(anchor));
        assertEquals(0, pixel(layer, 200, 430));
    }

    @Test public void reverseChatGridScrollsTheGapAndRemovesItWithTheCarrier() {
        ApplicationLoader.applicationHandler = new Handler(context.getMainLooper());
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        AndroidUtilities.displaySize.set(400, 800);
        Theme.createChatResources(context, false);
        RecyclerView list = new RecyclerView(activity);
        GridLayoutManagerFixed manager = new GridLayoutManagerFixed(activity, 1, LinearLayoutManager.VERTICAL, true);
        list.setLayoutManager(manager);
        activity.setContentView(list);
        ArrayList<MessageObject> rows = new ArrayList<>();
        for (int i = 0; i < 36; i++) rows.add(new MessageObject(1, ordinary(100 - i, "plain"), false, false));
        ChatDrawingLayer layer = new ChatDrawingLayer(list, (a, d, t) -> true, m -> false);
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(Rect offsets, View view, RecyclerView parent, RecyclerView.State state) {
                offsets.bottom = layer.spaceBelow((ChatMessageCell) view);
            }
        });
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                ChatMessageCell cell = new ChatMessageCell(activity, 1);
                cell.setFullyDraw(true);
                cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {});
                return new RecyclerView.ViewHolder(cell) {};
            }

            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                ((ChatMessageCell) holder.itemView).setMessageObject(rows.get(position), null, false, false, false);
            }

            @Override public int getItemCount() { return rows.size(); }
        });
        Runnable layout = () -> {
            list.invalidateItemDecorations();
            list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY));
            list.layout(0, 0, 400, 540);
        };
        layer.sync(1, 7, 0, false, rows);
        layout.run();
        int height = manager.findViewByPosition(2).getHeight();
        ArrayList<MessageObject> loaded = new ArrayList<>(rows);
        loaded.add(carrier(800, 98, Color.GREEN));
        layer.sync(1, 7, 0, false, loaded);
        layout.run();
        ChatMessageCell anchor = (ChatMessageCell) manager.findViewByPosition(2);
        assertEquals(height, anchor.getHeight());
        assertEquals(150, manager.getBottomDecorationHeight(anchor));
        assertEquals(150, manager.findViewByPosition(1).getTop() - anchor.getBottom());
        int y = anchor.getBottom() + 50;
        assertEquals(Color.GREEN, pixel(layer, 200, y));
        assertSame(anchor, layer.nearest(y));
        list.scrollBy(0, -40);
        assertEquals(y + 40, anchor.getBottom() + 50);
        assertEquals(Color.GREEN, pixel(layer, 200, y + 40));
        assertEquals(0, pixel(layer, 200, y));
        layer.sync(1, 7, 0, false, rows);
        layout.run();
        assertEquals(0, manager.getBottomDecorationHeight(manager.findViewByPosition(2)));
        assertEquals(height, manager.findViewByPosition(2).getHeight());

        // The row itself has crossed the top, but its decoration and mark are still visible.
        loaded.set(loaded.size() - 1, carrier(900, 84, Color.GREEN));
        layer.sync(1, 7, 0, false, loaded);
        layout.run();
        manager.scrollToPositionWithOffset(16, 410, true);
        layout.run();
        View row = manager.findViewByPosition(16);
        assertNotNull(row);
        assertEquals(-20, row.getBottom());
        list.scrollBy(0, 4);
        assertNotNull(manager.findViewByPosition(16));
        assertEquals(Color.GREEN, pixel(layer, 200, 26));
    }

    @Test public void replyScopeFilterAndForwardChecksDoNotExposeInkOrSpace() {
        MessageObject anchor = new MessageObject(1, ordinary(7, "target"), false, false);
        ChatMessageCell cell = attach(anchor, HsfEngine.INSTALLED);
        cell.setY(200 - cell.getHeight());
        MessageObject carrier = carrier(80, 7, Color.RED);
        List<MessageObject> rows = List.of(anchor, carrier);
        AtomicBoolean filtered = new AtomicBoolean(false);
        ChatDrawingLayer layer = new ChatDrawingLayer((RecyclerView) cell.getParent(), (a, d, t) -> true,
                m -> m == carrier && filtered.get());
        layer.sync(1, 7, 0, false, rows);
        assertEquals(Color.RED, pixel(layer, 200, 250));
        filtered.set(true);
        layer.sync(1, 7, 0, false, rows);
        assertEquals(0, layer.spaceBelow(cell));
        filtered.set(false);
        layer.sync(2, 7, 0, false, rows);
        assertEquals(0, layer.spaceBelow(cell));
        layer.sync(1, 9, 0, false, rows);
        assertEquals(0, layer.spaceBelow(cell));
        layer.sync(1, 7, 4, true, rows);
        assertEquals(0, layer.spaceBelow(cell));
        carrier.messageOwner.fwd_from = new TLRPC.TL_messageFwdHeader();
        layer.sync(1, 7, 0, false, rows);
        assertEquals(0, pixel(layer, 200, 250));
        assertNotNull(carrier.resolveHsf(HsfEngine.INSTALLED));
        carrier.messageOwner.fwd_from = null;
        carrier.messageOwner.reply_to.reply_to_peer_id = new TLRPC.TL_peerChannel();
        layer.sync(1, 7, 0, false, rows);
        assertEquals(0, layer.spaceBelow(cell));
        carrier.messageOwner.reply_to.reply_to_peer_id = null;
        carrier.messageOwner.reply_to.forum_topic = true;
        carrier.messageOwner.reply_to.reply_to_top_id = 4;
        anchor.messageOwner.reply_to = new TLRPC.TL_messageReplyHeader();
        anchor.messageOwner.reply_to.forum_topic = true;
        anchor.messageOwner.reply_to.reply_to_msg_id = 4;
        layer.sync(1, 7, 4, true, rows);
        assertEquals(0, layer.spaceBelow(cell)); // a regular-chat drawing cannot follow into a thread
        carrier.messageOwner.message = HsfEngine.INSTALLED.select(ChatDrawing.INSTANCE,
                new ChatDrawing.Drawing(true, ChatDrawing.SPACE, ink(Color.RED).strokes)).encode(null, 4096);
        layer.sync(1, 7, 4, true, rows);
        assertEquals(Color.RED, pixel(layer, 200, 250));
        anchor.messageOwner.reply_to.reply_to_msg_id = 3;
        assertEquals(0, layer.spaceBelow(cell));
        carrier.messageOwner.reply_to = null;
        assertEquals(0, ChatDrawingLayer.replyAnchor(carrier.messageOwner));
        assertFalse(ChatDrawingLayer.eligible(carrier));
        anchor.messageOwner.id = -1;
        assertFalse(ChatDrawingLayer.eligible(anchor));
    }

    @Test public void drawingReplyPreservesThreadRootAndRejectsCrossTopicTarget() {
        MessageObject root = new MessageObject(1, ordinary(4, "topic"), false, false);
        root.isTopicMainMessage = true;
        MessageObject target = new MessageObject(1, ordinary(7, "target"), false, false);
        target.messageOwner.reply_to = new TLRPC.TL_messageReplyHeader();
        target.messageOwner.reply_to.forum_topic = true;
        target.messageOwner.reply_to.reply_to_msg_id = 3;
        HsfDraft draft = new HsfDraft(1, 7, 4);
        assertTrue(draft.setDrawing(ink(Color.RED)));
        ArrayList<SendMessageParams> sent = new ArrayList<>();
        assertEquals(HsfDraft.Result.REJECTED, draft.send(1, 7, 4, root, target, "", 4096, sent::add));
        assertTrue(draft.pending());
        target.messageOwner.reply_to.reply_to_msg_id = 4;
        assertEquals(HsfDraft.Result.SENT, draft.send(1, 7, 4, root, target, "", 4096, sent::add));
        assertEquals(1, sent.size());
        assertSame(target, sent.get(0).replyToMsg);
        assertSame(root, sent.get(0).replyToTopMsg);
        assertTrue(HsfEngine.INSTALLED.decode(sent.get(0).message).drawing().threaded);
    }

    @Test public void eraserIsIsolatedAndCoordinatesScaleAndClip() {
        ChatDrawing.Drawing drawing = new ChatDrawing.Drawing(0, List.of(
                new ChatDrawing.Stroke(ChatDrawing.PEN, 36, 0xff0000, new int[]{0, 0, 1024, 0}),
                new ChatDrawing.Stroke(ChatDrawing.ERASE, 20, 0, new int[]{512, -128, 512, 128})));
        DrawingPainter painter = new DrawingPainter(drawing);
        Bitmap image = Bitmap.createBitmap(500, 300, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.BLUE);
        int count = canvas.getSaveCount();
        painter.draw(canvas, 30, 150, 400, 148, 260);
        assertEquals(count, canvas.getSaveCount());
        assertEquals(Color.BLUE, image.getPixel(29, 150));
        assertEquals(Color.BLUE, image.getPixel(431, 150));
        assertEquals(Color.BLUE, image.getPixel(150, 147));
        assertEquals(Color.RED, image.getPixel(150, 150));
        assertEquals(Color.BLUE, image.getPixel(230, 150));
        painter.draw(canvas, 30, 80, 200, 0, 260);
        assertEquals(Color.BLUE, image.getPixel(130, 80));
        assertEquals(Color.RED, image.getPixel(190, 80));
        image.recycle();
    }

    @Test public void brushStylesRenderGlowArrowheadDotsAndTranslucency() {
        ChatDrawing.Drawing drawing = new ChatDrawing.Drawing(0, List.of(
                new ChatDrawing.Stroke(ChatDrawing.NEON, 12, 0, new int[]{40, 100, 160, 100}),
                new ChatDrawing.Stroke(ChatDrawing.ARROW, 10, 0xff8800, new int[]{40, 200, 200, 200}),
                new ChatDrawing.Stroke(ChatDrawing.DOTS, 10, 0xdd0000, new int[]{40, 245, 160, 245}),
                new ChatDrawing.Stroke(ChatDrawing.MARKER, 12, 0x11aaff, new int[]{40, 290, 160, 290})));
        Bitmap image = Bitmap.createBitmap(260, 340, Bitmap.Config.ARGB_8888);
        new DrawingPainter(drawing).draw(new Canvas(image), 0, 0, 1024, 0, 340);
        assertEquals(Color.BLACK, image.getPixel(110, 100));
        int glow = image.getPixel(110, 120);
        assertTrue(Color.alpha(glow) > 0 && Color.blue(glow) > Color.green(glow));
        assertEquals(0xffff8800, image.getPixel(166, 181));
        assertEquals(0xffff8800, image.getPixel(166, 219));
        assertEquals(0xffdd0000, image.getPixel(40, 245));
        assertEquals(0, image.getPixel(49, 245));
        assertEquals(0xffdd0000, image.getPixel(58, 245));
        assertEquals(100, Color.alpha(image.getPixel(100, 300)));
        image.recycle();
    }

    @Test public void editorDrawsOnRealRowCanUndoSpaceAndSendsOneNativeReplyAfterRetry() {
        MessageObject anchor = new MessageObject(1, ordinary(7, "target"), false, false);
        ChatMessageCell cell = attach(anchor, HsfEngine.INSTALLED);
        RecyclerView list = (RecyclerView) cell.getParent();
        cell.setY(220 - cell.getHeight());
        ChatDrawingLayer layer = new ChatDrawingLayer(list, (a, d, t) -> true, m -> false);
        layer.sync(1, 7, 0, false, List.of(anchor));
        HsfDraft draft = new HsfDraft(1, 7, 0);
        String text = "  оставь этот текст  ";
        ArrayList<SendMessageParams> outbox = new ArrayList<>();
        ChatDrawingEditor editor = new ChatDrawingEditor(cell.getContext(), null, layer, new ChatDrawingEditor.Delegate() {
            @Override public void cancel() { draft.cancel(); }
            @Override public void send(MessageObject target, ChatDrawing.Drawing drawing) {
                assertSame(anchor, target);
                assertTrue(draft.setDrawing(drawing));
                assertEquals(HsfDraft.Result.TOO_LONG, draft.send(1, 7, 0, null, target, text, 90, outbox::add));
                assertEquals(HsfDraft.Result.REJECTED, draft.send(1, 7, 0, null, target, text, 4096, p -> false));
            }
        });
        FrameLayout root = (FrameLayout) list.getParent();
        root.addView(editor);
        editor.setPadding(6, 40, 6, 20);
        editor.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        editor.layout(0, 0, 400, 800);
        assertEquals(0, pixel(layer, 200, 220));
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(10, 20, action, action == MotionEvent.ACTION_DOWN ? 150 : 250, 220, 0);
            assertTrue(editor.dispatchTouchEvent(event));
            event.recycle();
        }
        assertEquals(7, editor.session.anchor());
        assertEquals(Color.BLACK, pixel(layer, 200, 220));
        assertTrue(editor.session.hasInk());
        button(editor, R.string.Orange).performClick();
        button(editor, R.string.PaintArrow).performClick();
        stroke(editor, 160, 250, 210, 305);
        assertEquals(ChatDrawing.ARROW, editor.session.snapshot().strokes.get(1).tool);
        assertEquals(0xff8826, editor.session.snapshot().strokes.get(1).rgb);
        button(editor, R.string.HsfDrawingPick).performClick();
        stroke(editor, 190, 220, 190, 220);
        button(editor, R.string.HsfDrawingPen).performClick();
        stroke(editor, 200, 260, 210, 270);
        assertEquals(0, editor.session.snapshot().strokes.get(2).rgb);
        assertEquals(3, editor.session.snapshot().strokes.size());
        button(editor, R.string.HsfDrawingSpace).performClick();
        assertEquals(150, layer.spaceBelow(cell));
        button(editor, R.string.Undo).performClick();
        assertEquals(0, layer.spaceBelow(cell));
        button(editor, R.string.Send).performClick();
        assertTrue(draft.pending());
        assertTrue(editor.session.hasInk());
        assertTrue(outbox.isEmpty());
        assertEquals(HsfDraft.Result.SENT, draft.send(1, 7, 0, null, anchor, text, 4096, outbox::add));
        assertFalse(draft.pending());
        assertEquals(1, outbox.size());
        assertSame(anchor, outbox.get(0).replyToMsg);
        assertNull(outbox.get(0).replyToTopMsg);
        assertTrue(outbox.get(0).requireFree);
        assertEquals(text, HsfEngine.INSTALLED.decode(outbox.get(0).message).text);
        editor.close();
        assertEquals(0, pixel(layer, 200, 220));
    }

    private static void stroke(ChatDrawingEditor editor, int x, int y, int endX, int endY) {
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(10, 20, action, action == MotionEvent.ACTION_DOWN ? x : endX,
                    action == MotionEvent.ACTION_DOWN ? y : endY, 0);
            assertTrue(editor.dispatchTouchEvent(event));
            event.recycle();
        }
    }

    private static View button(ChatDrawingEditor editor, int label) {
        ArrayList<View> found = new ArrayList<>();
        editor.findViewsWithText(found, LocaleController.getString(label),
                View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION | View.FIND_VIEWS_WITH_TEXT);
        assertFalse("Missing control " + label, found.isEmpty());
        return found.get(0);
    }

    @Test public void recognizedBodyReplacesWireInAttachedChatCell() {
        String original = engine.select(module, 2L).encode("first body", 4096);
        TLRPC.TL_message raw = ordinary(5, original);
        TLRPC.TL_messageEntityMention mention = new TLRPC.TL_messageEntityMention();
        mention.offset = HsfWire.FALLBACK.indexOf('@');
        mention.length = HsfWire.FALLBACK.length() - mention.offset;
        raw.entities.add(mention);
        MessageObject message = new MessageObject(1, raw, false, false);
        ChatMessageCell cell = attach(message);
        assertBody(cell, "first body");
        assertSame(original, message.messageOwner.message);
        int bodyHeight = cell.getHeight();
        HsfMessage first = message.resolveHsf(engine);
        assertTrue(cell.isShowingHsf(first));
        cell.setVisibleOnScreen(false, 0, 0);
        assertFalse(cell.isShowingHsf(first));
        assertNull(cell.getAccessibilityNodeProvider().createAccessibilityNodeInfo(View.NO_ID).getText());
        cell.setVisibleOnScreen(true, 0, 0);
        assertTrue(cell.isShowingHsf(first));
        HgramAntiPeek.setActive(true, true);
        try {
            assertFalse(cell.isShowingHsf(first));
            String hidden = layoutCell(cell);
            assertFalse(hidden.contains("first body"));
            assertFalse(hidden.contains("HSF:"));
            assertNull(cell.getAccessibilityNodeProvider().createAccessibilityNodeInfo(View.NO_ID).getText());
        } finally {
            HgramAntiPeek.setActive(false, true);
        }
        raw.message = engine.select(module, 2L).encode("", 4096);
        raw.edit_date++;
        assertFalse(cell.isShowingHsf(first));
        cell.setMessageObject(message, null, false, false, false);
        assertBody(cell, "");
        assertTrue(cell.getHeight() < bodyHeight);
        assertTrue(cell.getHeight() < 100);
        raw.dialog_id = 8;
        assertFalse(cell.isShowingHsf(message.resolveHsf(engine)));
        cell.refreshHsf();
        assertFalse(cell.hasHsfBody());
        raw.dialog_id = 7;
        cell.refreshHsf();
        assertBody(cell, "");

        raw.message = original + "!";
        raw.edit_date++;
        message.applyNewText();
        cell.setMessageObject(message, null, false, false, false);
        assertFalse(cell.hasHsfBody());
        String drawn = layoutCell(cell);
        // StaticLayout omits the space at a soft line wrap when issuing Canvas text runs.
        assertTrue(drawn, drawn.replace(" ", "").contains(raw.message.replace("\n", "").replace(" ", "")));
        assertTrue(cell.getHeight() > bodyHeight);
        AccessibilityNodeProvider provider = cell.getAccessibilityNodeProvider();
        CharSequence description = provider.createAccessibilityNodeInfo(View.NO_ID).getText();
        assertTrue(description.toString().contains(raw.message));
        assertTrue(((Spanned) description).getSpans(0, description.length(), ClickableSpan.class).length > 0);
        AccessibilityNodeInfo mentionNode = provider.createAccessibilityNodeInfo(2000);
        assertEquals("@hgram_updates", mentionNode.getText().toString());
        Rect mentionBounds = new Rect();
        mentionNode.getBoundsInParent(mentionBounds);
        assertFalse(mentionBounds.isEmpty());
        assertTrue(provider.performAction(2000, AccessibilityNodeInfo.ACTION_CLICK, null));
        assertEquals(1, linkClicks);

        raw.message = original;
        message.applyNewText();
        assertTrue(message.textHeight() > bodyHeight);
        cell.setMessageObject(message, null, false, false, false);
        assertBody(cell, "first body");
        assertEquals(bodyHeight, cell.getHeight());
        assertSame(original, message.messageOwner.message);
        assertEquals(original, message.messageText.toString());
        assertNull(provider.createAccessibilityNodeInfo(2000));
        assertFalse(provider.performAction(2000, AccessibilityNodeInfo.ACTION_LONG_CLICK, null));
        tapCell(cell, mentionBounds.centerX(), mentionBounds.centerY());
        assertEquals(1, linkClicks);
    }

    @Test public void reusedCellShowsUnknownWireAndPreservesOrdinaryForwardAttribution() throws Exception {
        TLRPC.TL_message original = ordinary(5, engine.select(module, 2L).encode("first body", 4096));
        ChatMessageCell cell = attach(new MessageObject(1, original, false, false));
        AccessibilityNodeProvider provider = cell.getAccessibilityNodeProvider();
        assertBody(cell, "first body");
        TLRPC.TL_message other = ordinary(6, HsfWire.encode("future", Collections.emptyMap(), null, 4096));
        cell.setMessageObject(new MessageObject(1, other, false, false), null, false, false, false);
        assertFalse(cell.hasHsfBody());
        assertTrue(layoutCell(cell).contains(other.message.substring(HsfWire.FALLBACK.length() + 1)));
        assertTrue(provider.createAccessibilityNodeInfo(View.NO_ID).getText().toString().contains(other.message));
        other.message = engine.select(module, 3L).encode(null, 4096);
        other.flags |= TLRPC.MESSAGE_FLAG_FWD;
        other.fwd_from = new TLRPC.TL_messageFwdHeader();
        other.fwd_from.from_name = "Forward author";
        cell.setMessageObject(new MessageObject(1, other, false, false), null, false, false, false);
        assertBody(cell, "");
        assertTrue(layoutCell(cell).contains("Forward author"));
        assertTrue(provider.createAccessibilityNodeInfo(View.NO_ID).getText().toString().contains("Forward author"));
        assertEquals(0, module.dialog);
    }

    @Test public void outgoingBodyStaysDecodedBeforeAndAfterServerIdAndOnlyThenAllowsPlayback() {
        String wire = engine.select(module, 2L).encode("outgoing", 4096);
        TLRPC.TL_message raw = ordinary(-3, wire);
        raw.out = true;
        raw.local_id = raw.id;
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENDING;
        MessageObject message = new MessageObject(1, raw, false, false);
        ChatMessageCell cell = attach(message);
        assertBody(cell, "outgoing");
        HsfMessage local = message.resolveHsf(engine);
        assertFalse(new HsfPlayback().start(local, () -> true, 0));
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SEND_ERROR;
        cell.setMessageObject(message, null, false, false, false);
        assertBody(cell, "outgoing");
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENDING;
        cell.setMessageObject(message, null, false, false, false);
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENT;
        cell.setMessageObject(message, null, false, false, false);
        assertBody(cell, "outgoing");
        assertEquals(0, effectClicks);
        raw.id = 23;
        assertFalse(cell.isShowingHsf(local));
        cell.setMessageObject(message, null, false, false, false);
        assertBody(cell, "outgoing");
        assertSame(wire, raw.message);
        tapCell(cell, cell.getTextX() + 10, cell.getTextY() + cell.getPaddingTop() + 10);
        assertEquals(1, effectClicks);
    }

    @Test public void outgoingDrawingSurvivesAdapterRebindAtQuickAckAndServerId() throws Exception {
        MessageObject message = carrier(-210000, 7, Color.RED);
        TLRPC.Message raw = message.messageOwner;
        String wire = raw.message;
        raw.out = true;
        raw.local_id = raw.id;
        raw.media = new TLRPC.TL_messageMediaEmpty();
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENDING;
        message.wasJustSent = true;
        ChatMessageCell cell = attach(message, HsfEngine.INSTALLED);
        RecyclerView list = (RecyclerView) cell.getParent();
        // ChatListItemAnimator reuses the same holder for notifyItemChanged.
        ((SimpleItemAnimator) list.getItemAnimator()).setSupportsChangeAnimations(false);
        Runnable rebind = () -> {
            list.getAdapter().notifyItemChanged(0);
            list.requestLayout();
            list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            list.layout(0, 0, 400, 800);
            assertSame(cell, list.getChildAt(0));
        };
        assertBody(cell, "hello", R.string.HsfDrawing);
        HsfMessage local = message.resolveHsf(HsfEngine.INSTALLED);
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENT;
        rebind.run();
        assertSame(local, message.resolveHsf(HsfEngine.INSTALLED));
        assertBody(cell, "hello", R.string.HsfDrawing);

        raw.id = raw.local_id = 23;
        HsfMessage delivered = message.resolveHsf(HsfEngine.INSTALLED);
        assertNotSame(local, delivered);
        rebind.run();
        assertTrue(cell.isShowingHsf(delivered));
        assertBody(cell, "hello", R.string.HsfDrawing);
        assertSame(wire, raw.message);

        raw.message = HsfWire.encode("future", Collections.emptyMap(), null, 4096);
        raw.edit_date++;
        message.applyNewText();
        rebind.run();
        assertFalse(cell.hasHsfBody());
        assertTrue(layoutCell(cell).contains("HSF:"));
        list.setAdapter(null);
        assertFalse(cell.isBoundToChatList(list));
    }

    private static String effectWire(Effect effect, String body) {
        return HsfEngine.INSTALLED.select(TextEffects.INSTANCE, effect).encode(body, 4096);
    }

    private static AccessibilityNodeInfo assertEffectBody(ChatMessageCell cell, String body) {
        assertTrue(cell.hasHsfBody());
        String drawn = layoutCell(cell);
        AccessibilityNodeProvider provider = cell.getAccessibilityNodeProvider();
        AccessibilityNodeInfo host = provider.createAccessibilityNodeInfo(View.NO_ID);
        String accessible = host.getText() + " " + host.getContentDescription();
        for (String visible : new String[]{drawn, accessible}) {
            assertFalse(visible, visible.contains(HsfWire.FALLBACK));
            assertFalse(visible, visible.contains("HSF:"));
            assertFalse(visible, visible.contains(LocaleController.getString(R.string.HsfTextEffects)));
            if (body != null) {
                assertTrue(visible, visible.contains(body));
                assertEquals(visible.indexOf(body), visible.lastIndexOf(body));
            } else {
                assertFalse(visible, visible.contains("secret"));
            }
        }
        assertFalse(drawn.contains(LocaleController.getString(R.string.HsfOpenGift)));
        assertFalse(drawn.contains(LocaleController.getString(R.string.HsfPlayEffect)));
        assertNull(provider.createAccessibilityNodeInfo(2000));
        assertEquals(0, cell.getAdditionalPaddingHeight());
        return host;
    }

    @Test public void allEffectsRenderOnlyTheDraftInANormalSizedChatBubbleWithoutAutoplay() {
        MessageObject plain = new MessageObject(1, ordinary(1, "just text"), false, false);
        ChatMessageCell cell = attach(plain, HsfEngine.INSTALLED);
        plain.applyNewText();
        cell.setMessageObject(plain, null, false, false, false);
        assertTrue(layoutCell(cell).contains("just text"));
        int normalHeight = cell.getHeight();
        for (Effect effect : Effect.values()) {
            String wire = effectWire(effect, "just text");
            MessageObject message = new MessageObject(1, ordinary(10 + effect.ordinal(), wire), false, false);
            cell.setMessageObject(message, null, false, false, false);
            if (effect == Effect.GIFT) {
                assertFalse(layoutCell(cell).contains("just text"));
                assertTrue(gifts.open(message.resolveHsf(HsfEngine.INSTALLED)));
                cell.refreshHsf();
            }
            assertEffectBody(cell, "just text");
            assertEquals(effect.key, normalHeight, cell.getHeight());
            String drawn = layoutCell(cell);
            assertFalse(drawn, drawn.contains(LocaleController.getString(effect.label)));
            assertSame(wire, message.messageOwner.message);
            cell.setVisibleOnScreen(false, 0, 0);
            cell.setVisibleOnScreen(true, 0, 0);
            cell.refreshHsf();
            assertEffectBody(cell, "just text");
        }
        assertEquals(0, effectClicks);
        tapCell(cell, cell.getTextX() + 5, cell.getTextY() + cell.getPaddingTop() + 8);
        assertEquals(1, effectClicks);
    }

    @Test public void outgoingTextEffectHasNoHeaderAtSendQuickAckOrServerId() {
        String wire = effectWire(Effect.ICE, "draft");
        TLRPC.TL_message raw = ordinary(-313, wire);
        raw.out = true;
        raw.local_id = raw.id;
        raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENDING;
        MessageObject message = new MessageObject(1, raw, false, false);
        ChatMessageCell cell = attach(message, HsfEngine.INSTALLED);
        RecyclerView list = (RecyclerView) cell.getParent();
        ((SimpleItemAnimator) list.getItemAnimator()).setSupportsChangeAnimations(false);
        assertEffectBody(cell, "draft");
        int height = cell.getHeight();
        for (int id : new int[]{-313, 42}) {
            raw.id = raw.local_id = id;
            raw.send_state = MessageObject.MESSAGE_SEND_STATE_SENT;
            list.getAdapter().notifyItemChanged(0);
            list.requestLayout();
            list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
            list.layout(0, 0, 400, 800);
            assertSame(cell, list.getChildAt(0));
            assertEffectBody(cell, "draft");
            assertEquals(height, cell.getHeight());
            assertFalse(layoutCell(cell).contains(LocaleController.getString(Effect.ICE.label)));
            assertEquals(id > 0, message.resolveHsf(HsfEngine.INSTALLED).canPlay());
            assertSame(wire, raw.message);
        }
        assertEquals(0, effectClicks);
    }

    @Test public void giftRevealWorksWithoutMotionAndNeverLeaksViaReusedAccessibilityNodes() {
        String wire = effectWire(Effect.GIFT, "secret text");
        MessageObject gift = new MessageObject(1, ordinary(5, wire), false, false);
        ChatMessageCell cell = attach(gift, HsfEngine.INSTALLED);
        AccessibilityNodeInfo wrapped = assertEffectBody(cell, null);
        String cue = LocaleController.getString(R.string.HsfOpenGift);
        assertTrue(wrapped.getText().toString().contains(cue));
        AccessibilityNodeInfo.AccessibilityAction open = wrapped.getActionList().stream()
                .filter(action -> cue.contentEquals(String.valueOf(action.getLabel()))).findFirst().orElseThrow();
        boolean motion = SharedConfig.animationsEnabled();
        SharedConfig.setAnimationsEnabled(false);
        try {
            assertFalse(HsfPlayback.motionEnabled());
            HgramAntiPeek.setActive(true, true);
            try {
                cell.performAccessibilityAction(open.getId(), null);
                assertEquals(0, effectClicks);
                assertNull(cell.getAccessibilityNodeProvider().createAccessibilityNodeInfo(View.NO_ID).getText());
            } finally {
                HgramAntiPeek.setActive(false, true);
            }
            assertTrue(cell.performAccessibilityAction(open.getId(), null));
            assertEquals(1, effectClicks);
            assertFalse(assertEffectBody(cell, "secret text").getText().toString().contains(cue));
            MessageObject other = new MessageObject(1, ordinary(6, wire), false, false);
            cell.setMessageObject(other, null, false, false, false);
            assertEffectBody(cell, null);
            tapCell(cell, cell.getTextX() + 10, cell.getTextY() + cell.getPaddingTop() + 12);
            assertEffectBody(cell, "secret text");
            assertEquals(2, effectClicks);
            MessageObject reloaded = new MessageObject(1, ordinary(5, new String(wire)), false, false);
            cell.setMessageObject(reloaded, null, false, false, false);
            assertEffectBody(cell, "secret text");
            reloaded.messageOwner.edit_date++;
            cell.setMessageObject(reloaded, null, false, false, false);
            assertEffectBody(cell, null);
            assertEquals(2, effectClicks);
        } finally {
            SharedConfig.setAnimationsEnabled(motion);
        }
    }

    private static void tapCell(ChatMessageCell cell, int x, int y) {
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(10, 10 + action * 20L, action, x, y, 0);
            try {
                cell.onTouchEvent(event);
            } finally {
                event.recycle();
            }
        }
    }

    private static void assertBody(ChatMessageCell cell, String body) {
        assertBody(cell, body, R.string.HsfAttach);
    }

    private static void assertBody(ChatMessageCell cell, String body, int label) {
        assertTrue(cell.hasHsfBody());
        String drawn = layoutCell(cell);
        assertEquals(0, cell.getAdditionalPaddingHeight());
        AccessibilityNodeProvider provider = cell.getAccessibilityNodeProvider();
        AccessibilityNodeInfo host = provider.createAccessibilityNodeInfo(View.NO_ID);
        CharSequence description = host.getText();
        assertFalse(String.valueOf(host.getContentDescription()).contains("@hgram_updates"));
        assertFalse(String.valueOf(host.getContentDescription()).contains("HSF:"));
        for (String visible : new String[]{drawn, description.toString()}) {
            assertTrue(visible, visible.contains(LocaleController.getString(label)));
            assertFalse(visible, visible.contains(HsfWire.FALLBACK));
            assertFalse(visible, visible.contains("@hgram_updates"));
            assertFalse(visible, visible.contains("HSF:"));
            assertFalse(visible, visible.contains("eyJoc2ZfdmVy"));
            if (body.isEmpty()) {
                assertFalse(visible.contains("first body"));
            } else {
                assertTrue(visible, visible.contains(body));
                assertEquals(visible.indexOf(body), visible.lastIndexOf(body));
            }
        }
        if (description instanceof Spanned) {
            assertEquals(0, ((Spanned) description).getSpans(0, description.length(), ClickableSpan.class).length);
        }
        assertNull(provider.createAccessibilityNodeInfo(2000));
        assertFalse(provider.performAction(2000, AccessibilityNodeInfo.ACTION_CLICK, null));
        assertFalse(provider.performAction(2000, AccessibilityNodeInfo.ACTION_LONG_CLICK, null));
    }

    private static String layoutCell(ChatMessageCell cell) {
        cell.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        cell.layout(0, 0, 400, cell.getMeasuredHeight());
        return captureText(cell, Bitmap.createBitmap(400, cell.getHeight(), Bitmap.Config.ARGB_8888));
    }

    static String captureText(View view, Bitmap bitmap) {
        StringBuilder text = new StringBuilder();
        view.draw(new Canvas(bitmap) {
            @Override public void drawText(String s, float x, float y, Paint p) { text.append(s); }
            @Override public void drawText(String s, int start, int end, float x, float y, Paint p) { text.append(s, start, end); }
            @Override public void drawText(CharSequence s, int start, int end, float x, float y, Paint p) { text.append(s, start, end); }
            @Override public void drawText(char[] s, int start, int count, float x, float y, Paint p) { text.append(s, start, count); }
            @Override public void drawTextRun(CharSequence s, int start, int end, int cs, int ce, float x, float y, boolean rtl, Paint p) {
                text.append(s, start, end);
            }
            @Override public void drawTextRun(char[] s, int start, int count, int cs, int cc, float x, float y, boolean rtl, Paint p) {
                text.append(s, start, count);
            }
        });
        return text.toString();
    }

    private boolean touch(HsfCard card, int action, int y, int time, Runnable tap) {
        MotionEvent event = MotionEvent.obtain(10, time, action, 35, y, 0);
        try {
            return card.touch(event, context, tap);
        } finally {
            event.recycle();
        }
    }
}
