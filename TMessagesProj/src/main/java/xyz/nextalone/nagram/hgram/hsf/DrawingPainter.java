package xyz.nextalone.nagram.hgram.hsf;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;

import static xyz.nextalone.nagram.hgram.hsf.ChatDrawing.*;

/** Paths are built on data change, never during list drawing. One isolated layer per drawing
 * containing an eraser: CLEAR cannot touch a bubble or another author's ink. */
final class DrawingPainter {
    private static final PorterDuffXfermode CLEAR = new PorterDuffXfermode(PorterDuff.Mode.CLEAR);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Shape[] shapes;
    private Shape preview;
    private boolean hasClear;

    DrawingPainter(Drawing drawing) {
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        shapes = new Shape[drawing.strokes.size()];
        for (int i = 0; i < shapes.length; i++) {
            Stroke s = drawing.strokes.get(i);
            hasClear |= s.tool == ERASE;
            Shape shape = shapes[i] = new Shape();
            shape.begin(s.tool, s.width, s.rgb, s.x(0), s.y(0));
            for (int j = 1; j < s.size(); j++) shape.point(s.x(j), s.y(j), j == s.size() - 1);
        }
    }

    void preview(int tool, int width, int rgb, int[] xy, int size) {
        if (preview == null) preview = new Shape();
        preview.begin(tool, width, rgb, xy[0], xy[1]);
        for (int i = 2; i < size; i += 2) preview.point(xy[i], xy[i + 1], i == size - 2);
    }

    void clearPreview() { preview = null; }

    void draw(Canvas canvas, float left, float bottom, int width, int topClip, int bottomClip) {
        if (width <= 0 || topClip >= bottomClip) return;
        int save = canvas.save();
        if (canvas.clipRect(left, topClip, left + width, bottomClip)) {
            if (hasClear || preview != null && preview.tool == ERASE) {
                canvas.saveLayer(left, topClip, left + width, bottomClip, null);
            }
            canvas.translate(left, bottom);
            float scale = (float) width / UNIT;
            canvas.scale(scale, scale);
            for (Shape shape : shapes) shape.draw(canvas, paint);
            if (preview != null) preview.draw(canvas, paint);
        }
        canvas.restoreToCount(save);
    }

    private static final class Shape {
        final Path path = new Path();
        int tool, width, color;
        float x, y, untilDot;
        boolean single;

        void begin(int tool, int width, int rgb, float x, float y) {
            this.tool = tool;
            this.width = width;
            color = 0xff000000 | rgb;
            this.x = x;
            this.y = y;
            single = true;
            path.rewind();
            if (tool == DOTS) dot(x, y);
            else path.moveTo(x, y);
        }

        private void dot(float x, float y) {
            path.addCircle(x, y, width * .5f, Path.Direction.CW);
            untilDot = Math.max(12f, width * 1.8f);
        }

        void point(float nextX, float nextY, boolean last) {
            single = false;
            if (tool == ARROW) {
                path.lineTo(nextX, nextY);
                float dx = nextX - x, dy = nextY - y;
                float length = (float) Math.hypot(dx, dy);
                float head = Math.min(length * .45f, Math.max(36f, width * 3f));
                float u = dx * head / length, v = dy * head / length;
                path.moveTo(nextX - u + .56f * v, nextY - v - .56f * u);
                path.lineTo(nextX, nextY);
                path.lineTo(nextX - u - .56f * v, nextY - v + .56f * u);
            } else if (tool == DOTS) {
                float dx = nextX - x, dy = nextY - y;
                float length = (float) Math.hypot(dx, dy);
                float t = untilDot;
                while (t <= length) {
                    dot(x + dx * t / length, y + dy * t / length);
                    t += untilDot;
                }
                untilDot = t - length;
            } else {
                path.quadTo(x, y, (x + nextX) / 2f, (y + nextY) / 2f);
                if (last) path.lineTo(nextX, nextY);
            }
            x = nextX;
            y = nextY;
        }

        void draw(Canvas canvas, Paint paint) {
            paint.setStyle(tool == DOTS ? Paint.Style.FILL : Paint.Style.STROKE);
            if (tool == ERASE) paint.setXfermode(CLEAR);
            if (tool == NEON) {
                // Concentric translucent strokes also work on hardware canvases without blur filters.
                for (int i = 8; i > 0; i--) {
                    paint.setColor(((9 - i) * 7 << 24) | 0x9e32ff);
                    stroke(canvas, paint, width + i * Math.min(14, width * .58f + 2));
                }
            }
            paint.setColor(color);
            if (tool == MARKER) paint.setAlpha(100);
            stroke(canvas, paint, tool == MARKER || tool == ERASE ? width * 2.5f : width);
            if (tool == ERASE) paint.setXfermode(null);
        }

        private void stroke(Canvas canvas, Paint paint, float width) {
            paint.setStrokeWidth(width);
            if (single && tool != DOTS) canvas.drawPoint(x, y, paint);
            else canvas.drawPath(path, paint);
        }
    }
}
