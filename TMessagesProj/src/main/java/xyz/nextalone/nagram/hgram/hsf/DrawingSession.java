package xyz.nextalone.nagram.hgram.hsf;

import java.util.ArrayList;
import java.util.Arrays;

import static xyz.nextalone.nagram.hgram.hsf.ChatDrawing.*;

/** Local history only. An entry is either a whole stroke (including clear) or one gap increase. */
final class DrawingSession {
    private final ArrayList<Stroke> strokes = new ArrayList<>();
    private final ArrayList<Integer> spaceAt = new ArrayList<>(2);
    private final int[] samples = new int[4096];
    private int anchor, provisional, initialSpaceAnchor, size, tool, width, rgb;
    private double length;

    int anchor() { return anchor; }
    int space() { return spaceAt.size() * SPACE; }
    boolean canUndo() { return !strokes.isEmpty() || !spaceAt.isEmpty(); }
    boolean hasInk() { return !strokes.isEmpty(); }
    boolean drawing() { return size != 0; }
    Drawing snapshot() { return new Drawing(space(), strokes); }

    boolean addSpace(int target) {
        if (drawing() || target <= 0 || anchor != 0 && anchor != target || space() >= MAX_SPACE) return false;
        anchor = target;
        spaceAt.add(strokes.size());
        return true;
    }

    void undo() {
        cancelStroke();
        if (!spaceAt.isEmpty() && spaceAt.get(spaceAt.size() - 1) == strokes.size()) {
            spaceAt.remove(spaceAt.size() - 1);
        } else if (hasInk()) {
            strokes.remove(strokes.size() - 1);
            if (!hasInk()) anchor = initialSpaceAnchor;
        }
        if (!canUndo()) anchor = 0;
    }

    boolean begin(int target, int tool, int width, int rgb, float x, float y) {
        if (drawing() || target <= 0 || hasInk() && anchor != target
                || strokes.size() >= MAX_STROKES || tool == ERASE && !hasInk()) return false;
        this.tool = tool;
        this.width = width;
        this.rgb = tool == ERASE ? 0 : rgb;
        // Add space may precede the first stroke. The first actual mark fixes the final row.
        provisional = anchor;
        anchor = target;
        length = 0;
        if (add(x, y)) return true;
        anchor = provisional;
        return false;
    }

    boolean add(float x, float y) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || x < 0 || x > UNIT || y < -MAX_Y || y > MAX_Y) {
            cancelStroke();
            return false;
        }
        int px = Math.round(x), py = Math.round(y);
        if (tool == ARROW && size > 2) size = 2;
        if (size != 0) {
            int dx = px - samples[size - 2], dy = py - samples[size - 1];
            if (dx == 0 && dy == 0) return true;
            if (tool != ARROW) length += Math.hypot(dx, dy);
        }
        if (size == samples.length || length > MAX_LENGTH) {
            cancelStroke();
            return false;
        }
        samples[size++] = px;
        samples[size++] = py;
        return true;
    }

    void preview(DrawingPainter painter) {
        painter.preview(tool, width, rgb, samples, size);
    }

    void cancelStroke() {
        if (drawing()) anchor = provisional;
        size = 0;
        if (!canUndo()) anchor = 0;
    }

    boolean finish() {
        if (!drawing()) return false;
        if (tool == ARROW && size < 4) {
            cancelStroke();
            return false;
        }
        strokes.add(new Stroke(tool, width, rgb, simplify(samples, size)));
        if (valid(snapshot())) {
            if (strokes.size() == 1) initialSpaceAnchor = provisional;
            size = 0;
            return true;
        }
        strokes.remove(strokes.size() - 1);
        cancelStroke();
        return false;
    }

    // Iterative Ramer-Douglas-Peucker. Preserve the endpoints and turns to within 2.5 units
    // (about 1 dp on a phone). Never discard the tail to meet a wire or point budget.
    private static int[] simplify(int[] xy, int size) {
        if (size <= 4) return Arrays.copyOf(xy, size);
        boolean[] keep = new boolean[size];
        int[] stack = new int[size];
        int end = size - 2, n = 0;
        keep[0] = keep[end] = true;
        stack[n++] = 0;
        stack[n++] = end;
        while (n > 0) {
            int b = stack[--n], a = stack[--n], pivot = -1;
            double dx = xy[b] - xy[a], dy = xy[b + 1] - xy[a + 1];
            double squared = dx * dx + dy * dy, max = 2.5 * 2.5;
            for (int i = a + 2; i < b; i += 2) {
                double x = xy[i] - xy[a], y = xy[i + 1] - xy[a + 1];
                double t = squared == 0 ? 0 : Math.max(0, Math.min(1, (x * dx + y * dy) / squared));
                x -= dx * t;
                y -= dy * t;
                double distance = x * x + y * y;
                if (distance > max) {
                    max = distance;
                    pivot = i;
                }
            }
            if (pivot != -1) {
                keep[pivot] = true;
                stack[n++] = a;
                stack[n++] = pivot;
                stack[n++] = pivot;
                stack[n++] = b;
            }
        }
        for (int i = 0; i < size; i += 2) {
            if (!keep[i] || n > 0 && xy[n - 2] == xy[i] && xy[n - 1] == xy[i + 1]) continue;
            xy[n++] = xy[i];
            xy[n++] = xy[i + 1];
        }
        return Arrays.copyOf(xy, n);
    }
}
