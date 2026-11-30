package xyz.nextalone.nagram.hgram;

/** Pure selection and gesture state for the Hgram compact album stack. */
public final class HgramAlbumState {

    private HgramAlbumState() {
    }

    /** Wraps a visual album index, including negative and oversized accessibility steps. */
    public static int wrap(int index, int count) {
        if (count <= 0) {
            return 0;
        }
        return (index % count + count) % count;
    }

    public static int advance(int index, int delta, int count) {
        return wrap(index + delta, count);
    }

    /** Maps a visual card index to the group's storage order. Invalid input stays invalid. */
    public static int messageIndex(int visualIndex, int count, boolean reversed) {
        if (count <= 0 || visualIndex < 0 || visualIndex >= count) {
            return -1;
        }
        return reversed ? count - 1 - visualIndex : visualIndex;
    }

    /** Negative offsets move forward in the LTR card sequence; positive offsets move back. */
    public static int direction(float offset) {
        return offset < 0f ? 1 : offset > 0f ? -1 : 0;
    }

    public static float clampOffset(float offset, float width) {
        final float limit = Math.max(0f, width);
        return Math.max(-limit, Math.min(limit, offset));
    }

    public enum Gesture {
        NONE, FORWARD, BACKWARD
    }

    public static final class GestureDecision {
        public static final GestureDecision NONE = new GestureDecision(Gesture.NONE, 0f, 0);

        public final Gesture gesture;
        public final float targetOffset;
        public final int indexDelta;

        private GestureDecision(Gesture gesture, float targetOffset, int indexDelta) {
            this.gesture = gesture;
            this.targetOffset = targetOffset;
            this.indexDelta = indexDelta;
        }
    }

    /**
     * Resolves a released drag into the same raw card direction the renderer is animating.
     * The index delta and target offset therefore always have the same sign, including RTL.
     */
    public static GestureDecision resolveGesture(boolean released, float offset, float width,
                                                 float minThreshold, boolean rtl) {
        if (!released || width <= 0f
                || Math.abs(offset) <= HgramCompactAlbumRenderer.swipeThreshold(width, minThreshold)) {
            return GestureDecision.NONE;
        }
        final int delta = direction(offset);
        return new GestureDecision(delta > 0 ? Gesture.FORWARD : Gesture.BACKWARD,
                delta * width, delta);
    }

    /** A cancelled gesture never commits, and the threshold itself is not enough to advance. */
    public static boolean shouldAdvance(boolean released, float offset, float width,
                                        float minThreshold, boolean rtl) {
        return resolveGesture(released, offset, width, minThreshold, rtl).gesture == Gesture.FORWARD;
    }

    public static float settleTarget(float offset, boolean forward, float width) {
        final int direction = direction(offset);
        return forward && direction != 0 ? direction * Math.max(0f, width) : 0f;
    }

    public static boolean isHead(int minX, int minY) {
        return minX == 0 && minY == 0;
    }

    public static boolean isTail(int minX, int minY) {
        return minX != 0 || minY != 0;
    }

    /** Telegram keeps footer metadata on the last cell and on the bottom-left cell. */
    public static boolean isFooter(boolean tail, boolean last, boolean bottom, boolean left) {
        return tail && (last || bottom && left);
    }
}
