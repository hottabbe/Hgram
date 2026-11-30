package xyz.nextalone.nagram.hgram;

/**
 * Pure geometry for the optional Hgram album stack: one full-width hero over N-1 thumbnails.
 * MessageObject remains responsible for applying the returned slots to its positions.
 */
public final class HgramAlbumLayout {

    private static final int LEFT = 1;
    private static final int RIGHT = 2;
    private static final int TOP = 4;
    private static final int BOTTOM = 8;

    public static final int DEFAULT_WIDTH = 800;
    public static final int DEFAULT_FIRST_SPAN_ADDITIONAL_SIZE = 200;
    public static final int AVATAR_OFFSET = 108;

    private HgramAlbumLayout() {
    }

    public static final class Slot {
        public final int minX;
        public final int maxX;
        public final int minY;
        public final int maxY;
        public final int width;
        public final float height;
        public final int flags;
        public final int spanSize;
        public final int leftSpanOffset;
        public final boolean edge;

        private Slot(int minX, int maxX, int minY, int maxY, int width, float height,
                     int flags, int spanSize, int leftSpanOffset, boolean edge) {
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.maxY = maxY;
            this.width = width;
            this.height = height;
            this.flags = flags;
            this.spanSize = spanSize;
            this.leftSpanOffset = leftSpanOffset;
            this.edge = edge;
        }
    }

    public static final class Layout {
        public final int maxX;
        public final Slot[] slots;

        private Layout(int maxX, Slot[] slots) {
            this.maxX = maxX;
            this.slots = slots;
        }
    }

    public static boolean isEligible(boolean enabled, int count, boolean documents,
                                     boolean compact, boolean paidMedia, boolean groupMedia,
                                     boolean nativeSibling) {
        return enabled && count >= 3 && !documents && !compact && !paidMedia
                && !groupMedia && !nativeSibling;
    }

    /** Mirrors the native grid branches whose side-stacked siblings must remain native. */
    public static boolean isNativeSibling(int count, float firstAspectRatio, boolean forceCalc) {
        if (forceCalc) {
            return false;
        }
        return count == 3 && firstAspectRatio < 0.8f
                || count == 4 && !(firstAspectRatio > 1.2f);
    }

    /** Returns null for every pass-through case, leaving the native grid untouched. */
    public static Layout createIfEligible(boolean enabled, int count, boolean documents,
                                          boolean compact, boolean paidMedia, boolean groupMedia,
                                          boolean nativeSibling, int maxSizeWidth,
                                          int firstSpanAdditionalSize, boolean outgoing,
                                          boolean reversed, boolean[] avatarsInStorageOrder) {
        if (!isEligible(enabled, count, documents, compact, paidMedia, groupMedia, nativeSibling)) {
            return null;
        }
        return create(count, maxSizeWidth, firstSpanAdditionalSize, outgoing, reversed,
                avatarsInStorageOrder);
    }

    public static Layout create(int count, int maxSizeWidth, int firstSpanAdditionalSize,
                                boolean outgoing, boolean reversed, boolean[] avatarsInStorageOrder) {
        if (count < 3 || maxSizeWidth <= 0
                || avatarsInStorageOrder != null && avatarsInStorageOrder.length != count) {
            return null;
        }
        final int thumbnailCount = count - 1;
        final int thumbnailWidth = maxSizeWidth / thumbnailCount;
        final int maxX = thumbnailCount - 1;
        final Slot[] slots = new Slot[count];

        slots[0] = new Slot(0, maxX, 0, 0, maxSizeWidth, 1f,
                LEFT | RIGHT | TOP, maxSizeWidth, 0, false);
        for (int i = 0; i < thumbnailCount; i++) {
            final int width = i == thumbnailCount - 1
                    ? maxSizeWidth - thumbnailWidth * i : thumbnailWidth;
            int flags = BOTTOM;
            if (i == 0) {
                flags |= LEFT;
            }
            if (i == thumbnailCount - 1) {
                flags |= RIGHT;
            }
            slots[i + 1] = new Slot(i, i, 1, 1, width, 0.01f, flags, width, 0, false);
        }

        for (int i = 0; i < count; i++) {
            final Slot slot = slots[i];
            int spanSize = slot.spanSize;
            int leftSpanOffset = slot.leftSpanOffset;
            boolean edge = slot.edge;
            if (outgoing) {
                if (slot.minX == 0) {
                    spanSize += firstSpanAdditionalSize;
                }
                edge |= (slot.flags & RIGHT) != 0;
            } else {
                if (slot.maxX == maxX || (slot.flags & RIGHT) != 0) {
                    spanSize += firstSpanAdditionalSize;
                }
                edge |= (slot.flags & LEFT) != 0;
            }
            final boolean needsAvatar = !outgoing && avatarsInStorageOrder != null
                    && avatarsInStorageOrder[reversed ? count - 1 - i : i];
            int width = slot.width;
            if (needsAvatar) {
                if (edge) {
                    if (spanSize != 1000) {
                        spanSize += AVATAR_OFFSET;
                    }
                    width += AVATAR_OFFSET;
                } else if ((slot.flags & RIGHT) != 0) {
                    if (spanSize == 1000) {
                        leftSpanOffset += AVATAR_OFFSET;
                    } else {
                        spanSize -= AVATAR_OFFSET;
                    }
                }
            }
            slots[i] = new Slot(slot.minX, slot.maxX, slot.minY, slot.maxY, width, slot.height,
                    slot.flags, spanSize, leftSpanOffset, edge);
        }
        return new Layout(maxX, slots);
    }
}
