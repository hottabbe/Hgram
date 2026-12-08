package xyz.nextalone.nagram.hgram;

import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.View;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

/** Canvas chrome for photo OCR. All geometry is in the host's local screen coordinates. */
public final class HgramOcrLiquidUi {
    public static final int NONE = 0;
    public static final int HANDLE_FIRST = 1;
    public static final int HANDLE_LAST = 2;
    public static final int ACTION_COPY = 1;
    public static final int ACTION_SELECT_ALL = 2;
    public static final int ACTION_TRANSLATE = 3;
    public static final int ACTION_SHARE = 4;
    public static final int ACTION_SMART = 5;
    public static final int SMART_NONE = 0;
    public static final int SMART_URL = 1;
    public static final int SMART_EMAIL = 2;
    public static final int SMART_PHONE = 3;
    public static final int SMART_USERNAME = 4;
    public static final long COPY_DURATION_MS = 840;

    private static final long SCAN_DURATION_MS = 430;
    private static final long COPY_FLASH_MS = 260;
    private static final long COPY_HOLD_MS = 650;
    private static final int GLASS = 0xe024252a;

    private final View host;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint scanPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private final RectF chip = new RectF();
    private final RectF panel = new RectF();
    private final RectF loupe = new RectF();
    private final RectF scratch = new RectF();
    private final RectF[] actions = { new RectF(), new RectF(), new RectF(), new RectF(), new RectF() };
    private final String[] actionLabels = new String[actions.length];
    private final float[] actionWidths = new float[actions.length];
    private final String[] smartLabels = new String[SMART_USERNAME + 1];
    private final Path photoClip = new Path();
    private final Path loupeClip = new Path();
    private final Path check = new Path();
    private final Path checkSegment = new Path();
    private final PathMeasure checkMeasure = new PathMeasure();
    private final ScalarMotion chipMotion = new ScalarMotion();
    private final ScalarMotion focusMotion = new ScalarMotion();
    private final ScalarMotion pillMotion = new ScalarMotion();
    private final ScalarMotion loupeMotion = new ScalarMotion();
    private Stem first = new Stem();
    private Stem last = new Stem();

    private String copiedLabel;
    private float copiedWidth;
    private float textBaseline;
    private int smartAction;
    private int activeHandle;
    private float fingerX;
    private float fingerY;
    private float loupeX;
    private float loupeY;
    private boolean loupePlaced;
    private float scanX;
    private float scanY;
    private long scanStart = -1;
    private long focusStart = -1;
    private long selectionStart = -1;
    private long copyStart = -1;
    private long previousFrame = -1;
    private long lastBoundaryHaptic = -30;
    private boolean chipInteractive;
    private boolean pillInteractive;
    private boolean handlesInteractive;
    private boolean actionsAllowed = true;
    private float panelScale = 1;
    private final Runnable copyAccentHaptic = this::confirmHaptic;

    public HgramOcrLiquidUi(View host) {
        this.host = host;
        density = host.getResources().getDisplayMetrics().density;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextAlign(Paint.Align.CENTER);
        scanPaint.setShader(new RadialGradient(0, 0, 1,
                new int[] { 0x00ffffff, 0x00ffffff, 0x13ffffff, 0x95ffffff, 0x00ffffff },
                new float[] { 0, .66f, .79f, .93f, 1 }, Shader.TileMode.CLAMP));
        if (Build.VERSION.SDK_INT >= 29) {
            scanPaint.setBlendMode(BlendMode.SCREEN);
        } else {
            scanPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        }
        flashPaint.setShader(new LinearGradient(0, 0, 1, 0,
                new int[] { 0x00ffffff, 0xcaffffff, 0x00ffffff }, null, Shader.TileMode.CLAMP));
        // Initialize both shaders' local-matrix storage outside the frame loop.
        shaderMatrix.setScale(2, 2);
        scanPaint.getShader().setLocalMatrix(shaderMatrix);
        flashPaint.getShader().setLocalMatrix(shaderMatrix);
        check.moveTo(-dp(6), 0);
        check.lineTo(-dp(2), dp(4));
        check.lineTo(dp(6), -dp(4));
        checkMeasure.setPath(check, false);
        reloadLabels();
    }

    public void reloadLabels() {
        actionLabels[0] = LocaleController.getString(R.string.Copy);
        actionLabels[1] = LocaleController.getString(R.string.SelectAll);
        actionLabels[2] = LocaleController.getString(R.string.TranslateMessage);
        actionLabels[3] = LocaleController.getString(R.string.ShareFile);
        smartLabels[SMART_URL] = LocaleController.getString(R.string.Open);
        smartLabels[SMART_EMAIL] = LocaleController.getString(R.string.HgramOcrWriteEmail);
        smartLabels[SMART_PHONE] = LocaleController.getString(R.string.Call);
        smartLabels[SMART_USERNAME] = LocaleController.getString(R.string.HgramOcrOpenUsername);
        copiedLabel = LocaleController.getString(R.string.HgramOcrCopied);
        text.setTextSize(dp(14));
        textBaseline = -(text.ascent() + text.descent()) / 2f;
        copiedWidth = text.measureText(copiedLabel);
        for (int i = 0; i < ACTION_SMART - 1; i++) {
            actionWidths[i] = text.measureText(actionLabels[i]);
        }
        updateSmartLabel();
    }

    public void setSmartAction(int action) {
        int next = action >= SMART_URL && action <= SMART_USERNAME ? action : SMART_NONE;
        if (next != smartAction) {
            smartAction = next;
            updateSmartLabel();
        }
    }

    private void updateSmartLabel() {
        actionLabels[ACTION_SMART - 1] = smartLabels[smartAction];
        actionWidths[ACTION_SMART - 1] = smartAction == SMART_NONE
                ? 0 : text.measureText(actionLabels[ACTION_SMART - 1]);
        pillInteractive = false;
        host.invalidate();
    }

    public void startScan(float x, float y) {
        scanX = x;
        scanY = y;
        scanStart = SystemClock.uptimeMillis();
        tickHaptic();
        host.invalidate();
    }

    /** Call on each move, with the current logical role after any selection cross-over. */
    public void updateFinger(float x, float y, int handle) {
        if (handle != HANDLE_FIRST && handle != HANDLE_LAST) {
            return;
        }
        if (activeHandle != NONE && activeHandle != handle) {
            Stem crossed = first;
            first = last;
            last = crossed;
        }
        activeHandle = handle;
        fingerX = x;
        fingerY = y;
        pillInteractive = false;
        host.invalidate();
    }

    public void stopDrag() {
        activeHandle = NONE;
        host.invalidate();
    }

    public void setActionsAllowed(boolean allowed) {
        actionsAllowed = allowed;
        if (!allowed) pillInteractive = false;
        host.invalidate();
    }

    public boolean isPhotoEffectRunning() {
        return focusMotion.value > 0
                || scanStart >= 0 && SystemClock.uptimeMillis() - scanStart < SCAN_DURATION_MS;
    }

    public void leaveFocus() {
        host.removeCallbacks(copyAccentHaptic);
        activeHandle = NONE;
        copyStart = scanStart = -1;
        handlesInteractive = pillInteractive = false;
        host.invalidate();
    }

    public void onCharacterBoundary() {
        long now = SystemClock.uptimeMillis();
        if (now - lastBoundaryHaptic >= 30) {
            lastBoundaryHaptic = now;
            if (Build.VERSION.SDK_INT < 27
                    || !host.performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE)) {
                tickHaptic();
            }
        }
    }

    /** Call only after a successful copy; the host closes OCR after COPY_DURATION_MS. */
    public void startCopy() {
        if (copyStart >= 0) {
            return;
        }
        copyStart = SystemClock.uptimeMillis();
        activeHandle = NONE;
        handlesInteractive = false;
        pillInteractive = false;
        tickHaptic();
        host.postDelayed(copyAccentHaptic, 25);
        host.invalidate();
    }

    public void reset() {
        host.removeCallbacks(copyAccentHaptic);
        activeHandle = NONE;
        scanStart = focusStart = selectionStart = copyStart = previousFrame = -1;
        lastBoundaryHaptic = -30;
        chipInteractive = pillInteractive = handlesInteractive = false;
        first.reset();
        last.reset();
        chipMotion.reset();
        focusMotion.reset();
        pillMotion.reset();
        loupeMotion.reset();
        loupePlaced = false;
        setSmartAction(SMART_NONE);
        host.invalidate();
    }

    public boolean hitChip(float x, float y) {
        return chipInteractive && x >= chip.left && x < chip.right
                && y >= chip.top - dp(2) && y < chip.bottom + dp(2);
    }

    public int hitAction(float x, float y) {
        if (!pillInteractive) {
            return NONE;
        }
        x = panel.centerX() + (x - panel.centerX()) / panelScale;
        y = panel.centerY() + (y - panel.centerY()) / panelScale;
        int count = smartAction == SMART_NONE ? ACTION_SHARE : ACTION_SMART;
        for (int i = 0; i < count; i++) {
            if (actions[i].contains(x, y)) {
                return i + 1;
            }
        }
        return NONE;
    }

    public int hitHandle(float x, float y) {
        if (!handlesInteractive) {
            return NONE;
        }
        float firstDistance = first.hitDistance(x, y);
        float lastDistance = last.hitDistance(x, y);
        if (firstDistance == Float.POSITIVE_INFINITY && lastDistance == Float.POSITIVE_INFINITY) {
            return NONE;
        }
        return firstDistance <= lastDistance ? HANDLE_FIRST : HANDLE_LAST;
    }

    /**
     * Draw after restoring the image's Canvas transform. Safe edges are Y coordinates,
     * not inset sizes. Paths/stems are already transformed; bitmapToScreen maps the
     * original bitmap into the very same space.
     */
    public void draw(Canvas canvas, Bitmap bitmap, Matrix bitmapToScreen, Path hintPath,
            Path selectionPath, RectF selectionBounds, float[] firstStem, float[] lastStem,
            int accent, boolean textReady, boolean focus, boolean selection,
            float topSafe, float bottomSafe) {
        long now = SystemClock.uptimeMillis();
        float width = host.getWidth();
        topSafe = clamp(topSafe, 0, host.getHeight());
        bottomSafe = clamp(bottomSafe, topSafe, host.getHeight());
        boolean copying = copyStart >= 0 && focus;
        boolean hasSelection = focus && selection && selectionPath != null
                && selectionBounds != null && !selectionBounds.isEmpty();
        boolean dragging = hasSelection && activeHandle != NONE && !copying;
        boolean hasBitmap = bitmap != null && !bitmap.isRecycled() && bitmapToScreen != null;
        boolean scanning = scanStart >= 0 && now - scanStart < SCAN_DURATION_MS;
        float chipProgress = chipMotion.update(textReady && !focus && !scanning, now, 250, 160, false);
        float focusProgress = focusMotion.update(focus, now, 200, 200, false);
        float pillProgress = pillMotion.update(actionsAllowed && hasSelection && !dragging, now, 200, 110, true);
        float loupeProgress = loupeMotion.update(dragging && hasBitmap, now, 150, 150, true);
        float dt = previousFrame < 0 ? 1f / 60f : clamp((now - previousFrame) / 1000f, .001f, .05f);
        previousFrame = now;
        if (focus && focusStart < 0) {
            focusStart = now;
        } else if (focusProgress <= 0) {
            focusStart = -1;
        }
        if (!hasSelection) {
            selectionStart = -1;
            first.reset();
            last.reset();
        } else if (selectionStart < 0) {
            selectionStart = now;
            if (!copying) {
                confirmHaptic();
            }
        }

        if (hasBitmap && (focusProgress > 0 || scanning)) {
            photoClip.rewind();
            photoClip.addRect(0, 0, bitmap.getWidth(), bitmap.getHeight(), Path.Direction.CW);
            photoClip.transform(bitmapToScreen);
            if (focusProgress > 0) {
                fill.setColor(argb(Color.BLACK, .20f * focusProgress));
                canvas.drawPath(photoClip, fill);
            }
            if (scanning) {
                drawScan(canvas, now, width, host.getHeight());
            }
        }

        boolean hintFlashing = focusStart >= 0 && now - focusStart < 350 && focus;
        if (focusProgress > 0 && hintPath != null) {
            float flash = focusStart < 0 ? 0 : 1 - unit((now - focusStart) / 350f);
            fill.setColor(argb(Color.WHITE, (.04f + .025f * flash) * focusProgress));
            canvas.drawPath(hintPath, fill);
            if (flash > 0) {
                stroke.setStrokeWidth(dp(1));
                stroke.setColor(argb(Color.WHITE, .14f * flash * focusProgress));
                canvas.drawPath(hintPath, stroke);
            }
        }

        boolean movingHandles = false;
        handlesInteractive = hasSelection && !copying;
        pillInteractive = false;
        if (hasSelection) {
            long copyElapsed = copying ? now - copyStart : 0;
            float selectionAlpha = copying ? 1 - ease(unit((copyElapsed - 170) / 200f)) : 1;
            float entry = .92f + .08f * spring(unit((now - selectionStart) / 180f));
            if (selectionAlpha > 0) {
                canvas.save();
                canvas.scale(entry, entry, selectionBounds.centerX(), selectionBounds.centerY());
                drawHighlight(canvas, selectionPath, accent, selectionAlpha);
                if (copying && copyElapsed < COPY_FLASH_MS) {
                    drawCopyFlash(canvas, selectionPath, selectionBounds, copyElapsed);
                }
                canvas.restore();
            }
            movingHandles = first.update(firstStem, dt) | last.update(lastStem, dt);
            if (selectionAlpha > 0) {
                first.draw(canvas, accent, selectionAlpha);
                last.draw(canvas, accent, selectionAlpha);
            }
            if (actionsAllowed && (copying || pillProgress > 0)) {
                drawPanel(canvas, selectionBounds, width, topSafe, bottomSafe,
                        pillProgress, copying, copyElapsed);
            }
        }
        boolean movingLoupe = false;
        if (loupeProgress > 0 && hasBitmap && hasSelection) {
            movingLoupe = drawLoupe(canvas, bitmap, bitmapToScreen, selectionPath, accent,
                    width, topSafe, bottomSafe, loupeProgress, dt);
        } else {
            loupePlaced = false;
        }
        chipInteractive = textReady && !focus && !scanning && chipProgress > .35f;
        if (chipProgress > 0) {
            drawChip(canvas, width, topSafe, bottomSafe, chipProgress);
        }
        if (scanning || hintFlashing || movingHandles || movingLoupe || chipMotion.running || focusMotion.running
                || pillMotion.running || loupeMotion.running
                || hasSelection && now - selectionStart < 180
                || copying && now - copyStart < COPY_DURATION_MS) {
            host.postInvalidateOnAnimation();
        }
    }

    private void drawChip(Canvas canvas, float width, float topSafe, float bottomSafe, float progress) {
        float right = width - dp(16);
        float bottom = Math.max(topSafe + dp(44), bottomSafe - dp(12));
        chip.set(right - dp(58), bottom - dp(44), right, bottom);
        float scale = .85f + .15f * progress;
        float x = chip.centerX();
        float y = chip.centerY();
        canvas.save();
        canvas.scale(scale, scale, x, y);
        drawGlass(canvas, chip, dp(22), progress);
        fill.setColor(argb(Color.WHITE, .09f * progress));
        canvas.drawRoundRect(chip.left + dp(1), chip.top + dp(1),
                chip.right - dp(1), y, dp(20), dp(20), fill);
        stroke.setColor(argb(Color.WHITE, .94f * progress));
        stroke.setStrokeWidth(dp(1.7f));
        canvas.drawLine(x - dp(4), y - dp(5), x + dp(4), y - dp(5), stroke);
        canvas.drawLine(x, y - dp(5), x, y + dp(6), stroke);
        drawChipCorner(canvas, x - dp(12), y - dp(9), 1, 1);
        drawChipCorner(canvas, x + dp(12), y - dp(9), -1, 1);
        drawChipCorner(canvas, x - dp(12), y + dp(9), 1, -1);
        drawChipCorner(canvas, x + dp(12), y + dp(9), -1, -1);
        canvas.restore();
    }

    private void drawChipCorner(Canvas canvas, float x, float y, int dx, int dy) {
        canvas.drawLine(x, y, x + dp(3) * dx, y, stroke);
        canvas.drawLine(x, y, x, y + dp(3) * dy, stroke);
    }

    private void drawScan(Canvas canvas, long now, float width, float height) {
        float progress = unit((now - scanStart) / (float) SCAN_DURATION_MS);
        float radius = Math.max(1, (float) Math.hypot(
                Math.max(scanX, width - scanX), Math.max(scanY, height - scanY)) * ease(progress));
        shaderMatrix.setScale(radius, radius);
        shaderMatrix.postTranslate(scanX, scanY);
        scanPaint.getShader().setLocalMatrix(shaderMatrix);
        scanPaint.setAlpha(Math.round(255 * Math.min(progress * 7, 1 - progress)));
        canvas.save();
        canvas.clipPath(photoClip);
        canvas.drawCircle(scanX, scanY, radius, scanPaint);
        canvas.restore();
    }

    private void drawHighlight(Canvas canvas, Path path, int accent, float alpha) {
        fill.setColor(argb(accent, .34f * alpha));
        canvas.drawPath(path, fill);
        stroke.setStrokeWidth(dp(2.4f));
        stroke.setColor(argb(accent, .10f * alpha));
        canvas.drawPath(path, stroke);
        stroke.setStrokeWidth(dp(1));
        stroke.setColor(argb(accent, .32f * alpha));
        canvas.drawPath(path, stroke);
    }

    private void drawCopyFlash(Canvas canvas, Path path, RectF bounds, long elapsed) {
        float band = clamp(bounds.width() * .52f, dp(48), dp(180));
        float left = bounds.left - band + (bounds.width() + band) * elapsed / COPY_FLASH_MS;
        shaderMatrix.setScale(band, 1);
        shaderMatrix.postTranslate(left, 0);
        flashPaint.getShader().setLocalMatrix(shaderMatrix);
        canvas.save();
        canvas.clipPath(path);
        canvas.drawRect(bounds, flashPaint);
        canvas.restore();
    }

    private boolean drawLoupe(Canvas canvas, Bitmap bitmap, Matrix bitmapToScreen, Path selectionPath,
            int accent, float viewportWidth, float topSafe, float bottomSafe, float progress, float dt) {
        float width = Math.min(dp(132), Math.max(0, viewportWidth - dp(16)));
        float height = Math.min(dp(54), bottomSafe - topSafe);
        if (width <= 0 || height <= 0) {
            return false;
        }
        float targetX = fingerX;
        float targetY = fingerY - dp(74);
        if (targetY - height / 2 < topSafe + dp(4)) {
            targetY = fingerY + dp(68);
            if (targetY + height / 2 > bottomSafe - dp(4)) {
                targetX += (fingerX < viewportWidth / 2 ? 1 : -1) * (width / 2 + dp(20));
                targetY = fingerY;
            }
        }
        float minX = width / 2 + dp(8);
        float maxX = viewportWidth - minX;
        float minY = topSafe + height / 2;
        float maxY = bottomSafe - height / 2;
        targetX = clamp(targetX, minX, maxX);
        targetY = clamp(targetY, minY, maxY);
        float blend = 1 - (float) Math.exp(-36 * dt);
        float x = targetX;
        float y = targetY;
        boolean moving = loupePlaced && Math.abs(loupeX - targetX) + Math.abs(loupeY - targetY) > .25f;
        if (moving) {
            x = clamp(loupeX + (targetX - loupeX) * blend, minX, maxX);
            y = clamp(loupeY + (targetY - loupeY) * blend, minY, maxY);
        }
        loupePlaced = true;
        loupeX = x;
        loupeY = y;
        loupe.set(x - width / 2, y - height / 2, x + width / 2, y + height / 2);
        float radius = height / 2;
        float scale = .5f + .5f * progress;
        float alpha = unit(progress);
        canvas.save();
        canvas.scale(scale, scale, x, y);
        drawShadow(canvas, loupe, radius, alpha, dp(7));
        loupeClip.rewind();
        loupeClip.addRoundRect(loupe, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(loupeClip);
        fill.setColor(argb(0xff191b20, alpha));
        canvas.drawRect(loupe, fill);
        canvas.translate(x - 2 * fingerX, y - 2 * fingerY);
        canvas.scale(2, 2);
        bitmapPaint.setAlpha(Math.round(255 * alpha));
        // Hardware-backed bitmaps can only be drawn on a hardware Canvas.
        if (Build.VERSION.SDK_INT < 26 || canvas.isHardwareAccelerated()
                || bitmap.getConfig() != Bitmap.Config.HARDWARE) {
            canvas.drawBitmap(bitmap, bitmapToScreen, bitmapPaint);
        }
        drawHighlight(canvas, selectionPath, accent, alpha);
        canvas.restore();
        stroke.setStrokeWidth(dp(2.5f));
        stroke.setColor(argb(Color.BLACK, .62f * alpha));
        canvas.drawLine(x, y - dp(16), x, y + dp(16), stroke);
        stroke.setStrokeWidth(dp(1));
        stroke.setColor(argb(Color.WHITE, .98f * alpha));
        canvas.drawLine(x, y - dp(16), x, y + dp(16), stroke);
        stroke.setStrokeWidth(dp(1.5f));
        stroke.setColor(argb(Color.WHITE, .42f * alpha));
        canvas.drawRoundRect(loupe, radius, radius, stroke);
        stroke.setStrokeWidth(dp(1));
        stroke.setColor(argb(Color.WHITE, .68f * alpha));
        canvas.drawLine(loupe.left + radius, loupe.top + dp(1), loupe.right - radius, loupe.top + dp(1), stroke);
        canvas.restore();
        return moving;
    }

    private void drawPanel(Canvas canvas, RectF bounds, float width, float topSafe, float bottomSafe,
            float progress, boolean copying, long elapsed) {
        float available = width - dp(16);
        if (available <= 0 || bottomSafe <= topSafe) {
            return;
        }
        int count = smartAction == SMART_NONE ? ACTION_SHARE : ACTION_SMART;
        float desiredWidth = 0;
        for (int i = 0; i < count; i++) {
            desiredWidth += actionWidth(i);
        }
        int columns = desiredWidth > available ? (count + 1) / 2 : count;
        float normalWidth = Math.min(available, columns == count ? desiredWidth
                : Math.max(rowWidth(0, columns), rowWidth(columns, count)));
        float normalHeight = Math.min(bottomSafe - topSafe, dp(columns == count ? 46 : 84));
        float normalX = clamp(bounds.centerX(), dp(8) + normalWidth / 2, width - dp(8) - normalWidth / 2);
        float above = bounds.top - dp(12) - normalHeight;
        float below = bounds.bottom + dp(24);
        float y = above >= topSafe || bounds.top - topSafe >= bottomSafe - bounds.bottom ? above : below;
        y = clamp(y, topSafe, bottomSafe - normalHeight);
        panel.set(normalX - normalWidth / 2, y, normalX + normalWidth / 2, y + normalHeight);
        layoutActionRow(0, columns, panel.top, columns == count ? panel.bottom : panel.centerY());
        if (columns != count) {
            layoutActionRow(columns, count, panel.centerY(), panel.bottom);
        }
        if (copying) {
            drawCopyBadge(canvas, available, elapsed);
            return;
        }
        panelScale = .9f + .1f * progress;
        pillInteractive = activeHandle == NONE && progress > .6f;
        canvas.save();
        canvas.scale(panelScale, panelScale, panel.centerX(), panel.centerY());
        drawGlass(canvas, panel, dp(16), unit(progress));
        drawActions(canvas, count, unit(progress));
        canvas.restore();
    }

    private float actionWidth(int index) {
        return Math.max(dp(48), actionWidths[index] + dp(21));
    }

    private float rowWidth(int from, int to) {
        float width = 0;
        for (int i = from; i < to; i++) {
            width += actionWidth(i);
        }
        return width;
    }

    private void layoutActionRow(int from, int to, float top, float bottom) {
        float desiredWidth = rowWidth(from, to);
        float rowScale = panel.width() / desiredWidth;
        boolean rtl = LocaleController.isRTL;
        float x = rtl ? panel.right : panel.left;
        for (int i = from; i < to; i++) {
            float width = actionWidth(i) * rowScale;
            if (rtl) {
                actions[i].set(x - width, top, x, bottom);
                x -= width;
            } else {
                actions[i].set(x, top, x + width, bottom);
                x += width;
            }
        }
    }

    private void drawActions(Canvas canvas, int count, float alpha) {
        text.setColor(argb(Color.WHITE, .96f * alpha));
        for (int i = 0; i < count; i++) {
            RectF action = actions[i];
            text.setTextScaleX(clamp((action.width() - dp(10)) / actionWidths[i], .1f, 1));
            canvas.drawText(actionLabels[i], action.centerX(), action.centerY() + textBaseline, text);
        }
        text.setTextScaleX(1);
    }

    private void drawCopyBadge(Canvas canvas, float available, long elapsed) {
        float morph = ease(unit((elapsed - 40) / 185f));
        float fade = ease(unit((elapsed - COPY_HOLD_MS) / (float) (COPY_DURATION_MS - COPY_HOLD_MS)));
        if (fade >= 1) {
            return;
        }
        float alpha = 1 - fade;
        float width = panel.width() + (Math.min(available, copiedWidth + dp(58)) - panel.width()) * morph;
        float height = panel.height() + (dp(42) - panel.height()) * morph;
        float x = panel.centerX();
        float y = panel.centerY() - dp(12) * fade;
        scratch.set(x - width / 2, y - height / 2, x + width / 2, y + height / 2);
        float press = 1 - .06f * (float) Math.sin(Math.PI * unit(elapsed / 120f));
        canvas.save();
        canvas.scale(press, press, x, y);
        drawGlass(canvas, scratch, dp(16) + dp(5) * morph, alpha);
        fill.setColor(argb(0xff2bd99b, .16f * morph * alpha));
        canvas.drawRoundRect(scratch, dp(16) + dp(5) * morph, dp(16) + dp(5) * morph, fill);
        if (morph < .5f) {
            canvas.save();
            canvas.clipRect(scratch);
            drawActions(canvas, smartAction == SMART_NONE ? ACTION_SHARE : ACTION_SMART, 1 - morph * 2);
            canvas.restore();
        }
        float labelAlpha = unit((morph - .3f) / .7f) * alpha;
        if (labelAlpha > 0) {
            boolean rtl = LocaleController.isRTL;
            float labelWidth = Math.max(0, Math.min(copiedWidth, width - dp(52)));
            float checkSize = dp(21);
            float labelX = x + (rtl ? -checkSize : checkSize) / 2;
            float checkX = x + (rtl ? 1 : -1) * (labelWidth + dp(9)) / 2;
            text.setColor(argb(0xffd5fff0, labelAlpha));
            text.setTextScaleX(clamp(labelWidth / copiedWidth, .1f, 1));
            canvas.drawText(copiedLabel, labelX, y + textBaseline, text);
            text.setTextScaleX(1);
            checkSegment.rewind();
            checkMeasure.getSegment(0, checkMeasure.getLength() * labelAlpha, checkSegment, true);
            stroke.setStrokeWidth(dp(2));
            stroke.setColor(argb(0xff76ffcf, labelAlpha));
            canvas.save();
            canvas.translate(checkX, y);
            canvas.drawPath(checkSegment, stroke);
            canvas.restore();
        }
        canvas.restore();
    }

    private void drawGlass(Canvas canvas, RectF rect, float radius, float alpha) {
        drawShadow(canvas, rect, radius, alpha, dp(4));
        fill.setColor(argb(GLASS, Color.alpha(GLASS) / 255f * alpha));
        canvas.drawRoundRect(rect, radius, radius, fill);
        stroke.setStrokeWidth(dp(1));
        stroke.setColor(argb(Color.WHITE, .12f * alpha));
        canvas.drawRoundRect(rect, radius, radius, stroke);
    }

    private void drawShadow(Canvas canvas, RectF rect, float radius, float alpha, float depth) {
        for (int i = 3; i > 0; i--) {
            float spread = i * depth / 3;
            fill.setColor(argb(Color.BLACK, (.12f - i * .025f) * alpha));
            canvas.drawRoundRect(rect.left - spread, rect.top - spread / 2 + depth / 2,
                    rect.right + spread, rect.bottom + spread + depth / 2,
                    radius + spread, radius + spread, fill);
        }
    }

    private void tickHaptic() {
        host.performHapticFeedback(Build.VERSION.SDK_INT >= 34
                ? HapticFeedbackConstants.SEGMENT_TICK : HapticFeedbackConstants.CLOCK_TICK);
    }

    private void confirmHaptic() {
        host.performHapticFeedback(Build.VERSION.SDK_INT >= 30
                ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.LONG_PRESS);
    }

    private float dp(float value) {
        return value * density;
    }

    private static int argb(int color, float alpha) {
        return (color & 0x00ffffff) | (Math.round(255 * unit(alpha)) << 24);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(value, max));
    }

    private static float unit(float value) {
        return clamp(value, 0, 1);
    }

    private static float ease(float fraction) {
        float rest = 1 - fraction;
        return 1 - rest * rest * rest;
    }

    private static float spring(float fraction) {
        if (fraction >= 1) {
            return 1;
        }
        return 1 - (float) (Math.exp(-5.4 * fraction) * Math.cos(9 * fraction));
    }

    private static final class ScalarMotion {
        private boolean target;
        private long changed;
        private float start;
        private float value;
        private boolean running;

        private float update(boolean next, long now, long enter, long exit, boolean springIn) {
            if (next != target) {
                start = value;
                target = next;
                changed = now;
                running = true;
            }
            if (running) {
                float fraction = unit((now - changed) / (float) (target ? enter : exit));
                float blend = target && springIn ? spring(fraction) : ease(fraction);
                value = start + ((target ? 1 : 0) - start) * blend;
                running = fraction < 1;
            }
            return value;
        }

        private void reset() {
            target = running = false;
            start = value = 0;
        }
    }

    private final class Stem {
        private final float[] points = new float[4];
        private final float[] velocity = new float[points.length];
        private boolean valid;
        private float dropX;
        private float dropY;

        private boolean update(float[] target, float dt) {
            if (target == null || target.length < points.length) {
                reset();
                return false;
            }
            boolean moving = false;
            final float damping = 34;
            float decay = (float) Math.exp(-damping * dt);
            for (int i = 0; i < points.length; i++) {
                float displacement = points[i] - target[i];
                if (!valid || Math.abs(displacement) < .1f && Math.abs(velocity[i]) < 3) {
                    points[i] = target[i];
                    velocity[i] = 0;
                } else {
                    float rate = velocity[i] + damping * displacement;
                    points[i] = target[i] + (displacement + rate * dt) * decay;
                    velocity[i] = (velocity[i] - damping * rate * dt) * decay;
                    moving = true;
                }
            }
            valid = true;
            float dx = points[2] - points[0];
            float dy = points[3] - points[1];
            float length = (float) Math.hypot(dx, dy);
            float extension = dp(5.5f);
            dropX = points[2] + (length > .01f ? extension * dx / length : 0);
            dropY = points[3] + (length > .01f ? extension * dy / length : extension);
            return moving;
        }

        private void draw(Canvas canvas, int accent, float alpha) {
            if (!valid) {
                return;
            }
            stroke.setStrokeWidth(dp(2));
            stroke.setColor(argb(accent, alpha));
            canvas.drawLine(points[0], points[1], dropX, dropY, stroke);
            fill.setColor(argb(Color.BLACK, .24f * alpha));
            canvas.drawCircle(dropX, dropY + dp(1.6f), dp(8), fill);
            fill.setColor(argb(accent, alpha));
            canvas.drawCircle(dropX, dropY, dp(6.5f), fill);
            stroke.setStrokeWidth(dp(1.5f));
            stroke.setColor(argb(Color.WHITE, .94f * alpha));
            canvas.drawCircle(dropX, dropY, dp(6.5f), stroke);
        }

        private float hitDistance(float x, float y) {
            float dx = x - dropX;
            float dy = y - dropY - dp(4);
            if (!valid || Math.abs(dx) > dp(24) || Math.abs(dy) > dp(24)) {
                return Float.POSITIVE_INFINITY;
            }
            return dx * dx + dy * dy;
        }

        private void reset() {
            valid = false;
        }
    }
}
