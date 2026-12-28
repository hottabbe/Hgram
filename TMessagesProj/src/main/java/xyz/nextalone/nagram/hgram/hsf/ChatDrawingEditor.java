package xyz.nextalone.nagram.hgram.hsf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static xyz.nextalone.nagram.hgram.hsf.ChatDrawing.*;

/** Transparent sibling of the chat list. Ink is painted by the list, below these controls.
 * The editor consumes gestures itself; panning never synthesizes taps or swipes on messages. */
public final class ChatDrawingEditor extends FrameLayout {
    public interface Delegate {
        void cancel();
        void send(MessageObject target, Drawing drawing);
    }

    private static final int PAN = 6, CANCEL = 7, UNDO = 8, PICK = 9, SEND = 10;
    private static final int[] LABELS = {R.string.HsfDrawingPen, R.string.PaintArrow, R.string.HsfDrawingMarker,
            R.string.HsfDrawingDots, R.string.HsfDrawingEraser, R.string.HsfDrawingGlow, R.string.HsfDrawingPan,
            R.string.Cancel, R.string.Undo, R.string.HsfDrawingPick, R.string.Send};
    private static final int[] COLORS = {0x000000, 0x308bec, 0x61b657, 0xffca39, 0xff8826, 0xe83944, 0xcc147d, 0xffffff};
    private static final int[] COLOR_NAMES = {R.string.Black, R.string.Blue, R.string.Green, R.string.Yellow,
            R.string.Orange, R.string.Red, R.string.HsfDrawingMagenta, R.string.White};
    final DrawingSession session = new DrawingSession();
    DrawingPainter painter = new DrawingPainter(session.snapshot());
    private final Delegate delegate;
    private final ChatDrawingLayer layer;
    private final RecyclerView list;
    private final Theme.ResourcesProvider theme;
    private final Tool[] tools = new Tool[LABELS.length];
    private final View[] swatches = new View[COLORS.length];
    private final TextView add;
    private final SeekBar thickness;
    private final int panel, ink, accent;
    private int tool = NEON, rgb;
    private float lastY;
    private boolean pan, picking;
    private AlertDialog colorDialog;

    public ChatDrawingEditor(Context context, Theme.ResourcesProvider theme, ChatDrawingLayer layer, Delegate delegate) {
        super(context);
        this.theme = theme;
        this.delegate = delegate;
        this.layer = layer;
        list = layer.list;
        panel = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhite, theme), 242);
        ink = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, theme);
        accent = Theme.getColor(Theme.key_chat_messagePanelSend, theme);
        setFocusableInTouchMode(true);
        setMotionEventSplittingEnabled(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(getString(R.string.HsfDrawing));

        LinearLayout row = row();
        for (int i = 0; i <= PAN; i++) {
            int kind = i;
            button(row, i, () -> {
                tool = kind;
                picking = false;
                update();
                if (kind == PAN) hint(R.string.HsfDrawingPanHint);
            });
        }
        HorizontalScrollView bar = scroll(row);
        bar.setBackground(Theme.createRoundRectDrawable(dp(24), panel));
        bar.setElevation(dp(2));
        addView(bar, new LayoutParams(WRAP_CONTENT, dp(44), Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        LinearLayout bottom = row();
        bottom.setBackground(Theme.createRoundRectDrawable(dp(24), panel));
        bottom.setElevation(dp(2));
        button(bottom, CANCEL, delegate::cancel);
        button(bottom, UNDO, () -> {
            int space = session.space(), anchor = session.anchor();
            session.undo();
            if (space != session.space() || space != 0 && anchor != session.anchor()) layer.invalidateSpace();
            rebuild();
        });
        button(bottom, PICK, () -> {
            if (!session.hasInk()) {
                customColor();
                return;
            }
            picking = !picking;
            if (picking) hint(R.string.HsfDrawingPickHint);
            update();
        });
        tools[PICK].setOnLongClickListener(v -> {
            customColor();
            return true;
        });
        LinearLayout palette = row();
        for (int i = 0; i < COLORS.length; i++) {
            int index = i;
            FrameLayout box = new FrameLayout(context);
            box.setContentDescription(getString(COLOR_NAMES[i]));
            box.setOnClickListener(v -> color(COLORS[index]));
            palette.addView(box, new LinearLayout.LayoutParams(dp(36), dp(44)));
            View swatch = swatches[i] = new View(context);
            box.addView(swatch, new LayoutParams(dp(23), dp(23), Gravity.CENTER));
        }
        bottom.addView(scroll(palette), new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        button(bottom, SEND, this::send);
        addView(bottom, new LayoutParams(MATCH_PARENT, dp(48), Gravity.BOTTOM));

        add = new TextView(context);
        add.setText(getString(R.string.HsfDrawingSpace));
        add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        add.setTextColor(ink);
        add.setGravity(Gravity.CENTER);
        add.setSingleLine();
        add.setEllipsize(TextUtils.TruncateAt.END);
        add.setPadding(dp(16), 0, dp(16), 0);
        add.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(22), panel, Theme.getColor(Theme.key_listSelector, theme)));
        add.setElevation(dp(1));
        add.setOnClickListener(v -> addSpace());
        LayoutParams spaceParams = new LayoutParams(WRAP_CONTENT, dp(40), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        spaceParams.bottomMargin = dp(54);
        addView(add, spaceParams);

        FrameLayout track = new FrameLayout(context);
        track.setBackground(Theme.createRoundRectDrawable(dp(22), panel));
        thickness = new SeekBar(context);
        thickness.setContentDescription(getString(R.string.HsfDrawingWidth));
        thickness.setMax(MAX_WIDTH - MIN_WIDTH);
        thickness.setProgress(18 - MIN_WIDTH);
        thickness.setRotation(-90);
        thickness.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        track.addView(thickness, new LayoutParams(dp(152), dp(44), Gravity.CENTER));
        addView(track, new LayoutParams(dp(44), dp(152), Gravity.LEFT | Gravity.CENTER_VERTICAL));
        layer.edit(this);
        color(0);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private HorizontalScrollView scroll(LinearLayout row) {
        HorizontalScrollView scroll = new HorizontalScrollView(getContext());
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row, new LayoutParams(WRAP_CONTENT, MATCH_PARENT));
        return scroll;
    }

    private void button(LinearLayout parent, int kind, Runnable action) {
        Tool view = tools[kind] = new Tool(getContext(), kind);
        view.setContentDescription(getString(LABELS[kind]));
        view.setOnClickListener(v -> action.run());
        parent.addView(view, new LinearLayout.LayoutParams(dp(44), dp(44)));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int height = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
        int track = Math.max(dp(64), Math.min(dp(152), height - dp(112)));
        ((View) thickness.getParent()).getLayoutParams().height = track;
        thickness.getLayoutParams().width = track;
        super.onMeasure(widthSpec, heightSpec);
    }

    private void update() {
        for (int i = 0; i < tools.length; i++) {
            tools[i].setSelected(i == (picking ? PICK : tool));
            tools[i].invalidate();
        }
        tools[UNDO].setEnabled(session.canUndo());
        tools[UNDO].setAlpha(session.canUndo() ? 1f : .38f);
        add.setEnabled(session.space() < MAX_SPACE);
        add.setAlpha(add.isEnabled() ? 1f : .5f);
    }

    private void color(int value) {
        rgb = value & 0xffffff;
        picking = false;
        if (tool == PAN || tool == ERASE) tool = PEN;
        for (int i = 0; i < swatches.length; i++) {
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(COLORS[i] | 0xff000000);
            circle.setStroke(dp(rgb == COLORS[i] ? 3 : 1), rgb == COLORS[i] ? accent : ColorUtils.setAlphaComponent(ink, 65));
            swatches[i].setBackground(circle);
            ((View) swatches[i].getParent()).setSelected(rgb == COLORS[i]);
        }
        update();
    }

    private void customColor() {
        if (colorDialog != null || !layer.active()) return;
        LinearLayout sliders = new LinearLayout(getContext());
        sliders.setOrientation(LinearLayout.VERTICAL);
        sliders.setPadding(dp(20), 0, dp(20), 0);
        TextView preview = new TextView(getContext());
        preview.setGravity(Gravity.CENTER);
        sliders.addView(preview, MATCH_PARENT, dp(44));
        SeekBar[] channels = new SeekBar[3];
        int[] names = {R.string.Red, R.string.Green, R.string.Blue};
        for (int i = 0; i < 3; i++) {
            SeekBar channel = channels[i] = new SeekBar(getContext());
            channel.setContentDescription(getString(names[i]));
            channel.setMax(255);
            channel.setProgress(rgb >> (16 - 8 * i) & 255);
            channel.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff000000 | 255 << (16 - 8 * i)));
            sliders.addView(channel, MATCH_PARENT, dp(44));
        }
        SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean user) {
                int c = selectedColor(channels);
                preview.setBackground(Theme.createRoundRectDrawable(dp(10), c));
                preview.setTextColor(contrast(c));
                preview.setText(String.format(java.util.Locale.ROOT, "#%06X", c & 0xffffff));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        for (SeekBar channel : channels) channel.setOnSeekBarChangeListener(listener);
        listener.onProgressChanged(null, 0, false);
        colorDialog = new AlertDialog.Builder(getContext(), theme)
                .setTitle(getString(R.string.HsfDrawingColor)).setView(sliders)
                .setPositiveButton(getString(R.string.OK), (dialog, which) -> color(selectedColor(channels)))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setOnPreDismissListener(dialog -> colorDialog = null).show();
    }

    private static int selectedColor(SeekBar[] bars) {
        return Color.rgb(bars[0].getProgress(), bars[1].getProgress(), bars[2].getProgress());
    }

    private static int contrast(int color) {
        return ColorUtils.calculateLuminance(color) > .35 ? Color.BLACK : Color.WHITE;
    }

    private void sample(float x, float y, float bottom) {
        // Render just one pixel of this unsent drawing. Never copy a window, chat, photo or text.
        Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(pixel);
        canvas.translate(.5f - x, .5f - y);
        painter.draw(canvas, 0, bottom, list.getWidth(), 0, list.getHeight());
        int c = pixel.getPixel(0, 0);
        pixel.recycle();
        if (Color.alpha(c) != 0) color(c);
        else hint(R.string.HsfDrawingPickHint);
    }

    private void hint(int message) {
        Toast.makeText(getContext(), getString(message), Toast.LENGTH_SHORT).show();
    }

    private void rebuild() {
        painter = new DrawingPainter(session.snapshot());
        update();
        list.invalidate();
    }

    private void addSpace() {
        ChatMessageCell target = session.anchor() == 0 ? layer.nearest(add.getY() + getY() - list.getY())
                : layer.editorTarget(session.anchor());
        if (target == null) {
            hint(R.string.HsfDrawingAnchor);
            return;
        }
        if (!session.addSpace(target.getMessageObject().getId())) return;
        layer.invalidateSpace();
        update();
        // Reverse-layout lists can move the anchor when the decoration is measured.
        OneShotPreDrawListener.add(list, () -> {
            if (!isAttachedToWindow() || session.space() == 0) return;
            ChatMessageCell cell = layer.editorTarget(session.anchor());
            if (cell == null) return;
            float center = cell.getY() + cell.getHeight() + layer.spaceBelow(cell) / 2f;
            float visibleCenter = (getPaddingTop() + dp(44) + add.getY()) / 2f + getY() - list.getY();
            list.scrollBy(0, Math.round(center - visibleCenter));
        });
    }

    private void send() {
        if (!session.hasInk()) {
            hint(R.string.HsfDrawingEmpty);
            return;
        }
        ChatMessageCell target = layer.editorTarget(session.anchor());
        if (target == null) {
            hint(R.string.HsfDrawingAnchor);
            return;
        }
        delegate.send(target.getMessageObject(), session.snapshot());
    }

    public void interruptStroke() {
        session.cancelStroke();
        painter.clearPreview();
        pan = false;
        list.invalidate();
    }

    public void close() {
        if (colorDialog != null) colorDialog.dismiss();
        layer.edit(null);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (!layer.active() || action == MotionEvent.ACTION_CANCEL) {
            interruptStroke();
            return true;
        }
        float x = event.getX() + getX() - list.getX(), y = event.getY() + getY() - list.getY();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            list.stopScroll();
            interruptStroke();
            pan = tool == PAN && !picking || event.getPointerCount() > 1;
            lastY = event.getY();
        }
        if (pan) {
            if (action == MotionEvent.ACTION_MOVE) {
                list.scrollBy(0, Math.round(lastY - event.getY()));
                lastY = event.getY();
            } else if (action == MotionEvent.ACTION_POINTER_UP) {
                lastY = event.getY(event.getActionIndex() == 0 ? 1 : 0);
            } else if (action == MotionEvent.ACTION_UP) {
                pan = false;
            }
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN && !session.drawing()) return true;
        if (action == MotionEvent.ACTION_DOWN && !layer.contains(x, y)) return true;
        ChatMessageCell target = !session.hasInk() && !session.drawing() ? layer.nearest(y) : layer.editorTarget(session.anchor());
        if (target == null || list.getWidth() == 0) {
            interruptStroke();
            hint(R.string.HsfDrawingAnchor);
            return true;
        }
        float bottom = target.getY() + target.getHeight();
        float scale = (float) UNIT / list.getWidth();
        if (action == MotionEvent.ACTION_DOWN) {
            if (picking) {
                sample(x, y, bottom);
                return true;
            }
            if (tool == ERASE && !session.hasInk()) {
                hint(R.string.HsfDrawingEmpty);
                return true;
            }
            if (!session.begin(target.getMessageObject().getId(), tool, thickness.getProgress() + MIN_WIDTH,
                    rgb, x * scale, (y - bottom) * scale)) hint(R.string.HsfDrawingLimit);
        } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            for (int i = 0; i < event.getHistorySize() && session.drawing(); i++) {
                session.add((event.getHistoricalX(i) + getX() - list.getX()) * scale,
                        (event.getHistoricalY(i) + getY() - list.getY() - bottom) * scale);
            }
            if (!session.drawing() || !session.add(x * scale, (y - bottom) * scale)) {
                interruptStroke();
                hint(R.string.HsfDrawingLimit);
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (!session.finish()) hint(R.string.HsfDrawingLimit);
                if (session.space() != 0) layer.invalidateSpace();
                rebuild();
                return true;
            }
        }
        if (session.drawing()) session.preview(painter);
        list.invalidate();
        return true;
    }

    /** Small vector glyphs drawn at 24dp inside 44dp touch targets. */
    private final class Tool extends View {
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Tool(Context context, int kind) {
            super(context);
            this.kind = kind;
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            switch (kind) {
                case PEN:
                    path.moveTo(-9, 9); path.lineTo(-8, 4); path.lineTo(5, -9); path.lineTo(9, -5); path.lineTo(-4, 8); path.close();
                    path.moveTo(2, -6); path.lineTo(6, -2);
                    break;
                case ARROW:
                    path.moveTo(0, 9); path.lineTo(0, -9); path.moveTo(-7, -2); path.lineTo(0, -9); path.lineTo(7, -2);
                    break;
                case MARKER:
                    path.moveTo(-7, 1); path.lineTo(2, -9); path.lineTo(9, -2); path.lineTo(-1, 7); path.close();
                    path.moveTo(-8, 4); path.lineTo(-10, 8); path.lineTo(-4, 8); path.close();
                    path.moveTo(0, 9); path.lineTo(9, 9);
                    break;
                case ERASE:
                    path.moveTo(-9, 2); path.lineTo(2, -9); path.lineTo(10, -1); path.lineTo(1, 8); path.lineTo(-3, 8); path.close();
                    path.moveTo(-4, -3); path.lineTo(4, 5); path.moveTo(-3, 8); path.lineTo(10, 8);
                    break;
                case NEON:
                    path.moveTo(-10, 1); path.quadTo(-1, 0, 0, -10); path.quadTo(1, 0, 10, 1);
                    path.quadTo(1, 2, 0, 10); path.quadTo(-1, 2, -10, 1);
                    path.moveTo(7, -10); path.lineTo(7, -5); path.moveTo(4.5f, -7.5f); path.lineTo(9.5f, -7.5f);
                    break;
                case PAN:
                    path.moveTo(0, -10); path.lineTo(0, 10);
                    path.moveTo(-6, -4); path.lineTo(0, -10); path.lineTo(6, -4);
                    path.moveTo(-6, 4); path.lineTo(0, 10); path.lineTo(6, 4);
                    break;
                case CANCEL:
                    path.moveTo(-7, -7); path.lineTo(7, 7); path.moveTo(-7, 7); path.lineTo(7, -7);
                    break;
                case UNDO:
                    path.moveTo(-3, -9); path.lineTo(-9, -3); path.lineTo(-3, 3);
                    path.moveTo(-9, -3); path.lineTo(3, -3); path.cubicTo(11, -3, 11, 8, 3, 8); path.lineTo(-4, 8);
                    break;
                case PICK:
                    path.moveTo(-9, 9); path.lineTo(-7, 3); path.lineTo(1, -5); path.lineTo(5, -1); path.lineTo(-3, 7); path.close();
                    path.moveTo(-1, -7); path.lineTo(7, 1); path.moveTo(3, -4); path.lineTo(8, -9); path.lineTo(9, -8); path.lineTo(4, -3);
                    break;
                case SEND:
                    path.moveTo(-10, -3); path.lineTo(10, -9); path.lineTo(3, 10); path.lineTo(-1, 1); path.close();
                    path.moveTo(-1, 1); path.lineTo(10, -9);
                    break;
            }
        }

        @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }

        @Override protected void onDraw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            float scale = getWidth() / 44f;
            canvas.scale(scale, scale);
            int color = kind == PICK ? 0xff000000 | rgb : accent;
            boolean filled = kind == PICK || kind == SEND || isSelected();
            if (filled || isPressed()) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(filled ? color : ColorUtils.setAlphaComponent(ink, 32));
                canvas.drawCircle(0, 0, isPressed() ? 16 : 18, p);
            }
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            if (kind == PICK) {
                p.setColor(isSelected() ? accent : ColorUtils.setAlphaComponent(ink, 72));
                canvas.drawCircle(0, 0, isSelected() ? 20 : 18, p);
            }
            p.setColor(filled ? contrast(color) : ink);
            if (kind == DOTS) {
                p.setStrokeWidth(4);
                canvas.drawPoint(0, 0, p);
                for (int i = 0; i < 6; i++) {
                    canvas.drawPoint(0, -8, p);
                    canvas.rotate(60);
                }
            } else canvas.drawPath(path, p);
            canvas.restoreToCount(save);
        }
    }
}
