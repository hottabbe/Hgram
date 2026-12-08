package xyz.nextalone.nagram.hgram;

import android.graphics.Path;

import java.text.Bidi;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Immutable geometry of one OCR result.
 *
 * <p>All coordinates are normalized to {@code [0..1]} relative to the bitmap that was passed to
 * {@code TessBaseAPI.setImage}. The model retains no bitmap or Android graphics objects, so it
 * can be built on a worker thread and consumed by the viewer later.</p>
 *
 * <p>{@link #SPACE_DISPLAY} means the OCR input was already rotated by the engine; the consumer
 * must not rotate it again. {@link #SPACE_RAW} means the input is unrotated; the consumer applies
 * {@link #mapPoint(float, float, int, int)} once using the viewer orientation/invert.</p>
 */
public final class HgramOcrLayout {

    /** Tesseract input is unrotated (raw stored pixels). */
    public static final int SPACE_RAW = 0;
    /** Tesseract input is already in the orientation the user sees. */
    public static final int SPACE_DISPLAY = 1;

    /** Hard limits protecting memory and the overlay path. */
    public static final int MAX_LINES = 2000;
    public static final int MAX_WORDS = 6000;

    /** One recognized word box. Coordinates are normalized and clamped to {@code [0..1]}. */
    public static final class Word {
        public final float left, top, right, bottom;
        public final String text;
        final int[] offsets;
        final float[] advances;
        final List<Symbol> symbols;

        public Word(float left, float top, float right, float bottom, String text) {
            this(left, top, right, bottom, text, null, Collections.emptyList());
        }

        private Word(float left, float top, float right, float bottom, String text,
                float[] advances, List<Symbol> symbols) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.text = text == null ? "" : text;
            this.offsets = HgramOcrText.graphemeOffsets(this.text);
            this.advances = advances;
            this.symbols = symbols;
        }
    }

    private static final class Symbol {
        final int start, end;
        final float left, top, right, bottom;

        Symbol(int start, int end, int[] box, int width, int height) {
            this.start = start;
            this.end = end;
            left = normalize(box[0], width);
            top = normalize(box[1], height);
            right = normalize(box[2], width);
            bottom = normalize(box[3], height);
        }
    }

    /** One recognized text line with its words. */
    public static final class Line {
        public final float left, top, right, bottom;
        public final String text;
        public final List<Word> words;
        final int paragraph;
        final int splitRow;
        final LineGeometry geometry;

        public Line(float left, float top, float right, float bottom, String text,
                List<Word> words) {
            this(left, top, right, bottom, text, words, -1, -1, 0, 0);
        }

        private Line(float left, float top, float right, float bottom, String text,
                List<Word> words, int paragraph, int splitRow, int width, int height) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.text = text == null ? "" : text;
            this.words = words == null
                    ? Collections.<Word>emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(words));
            this.paragraph = paragraph;
            this.splitRow = splitRow;
            geometry = width > 0 && height > 0 ? new LineGeometry(this, width, height) : null;
        }

        /**
         * Writes the line band into caller storage in normalized OCR coordinates.
         * Order: top-leading, top-trailing, bottom-trailing, bottom-leading.
         */
        public boolean copyHighlightQuad(float[] out) {
            if (geometry == null || out == null || out.length < 8) return false;
            geometry.copyQuad(geometry.left, geometry.right, out);
            return true;
        }

        /** Appends the normalized band for the inactive line hint. */
        public void appendOutline(Path normalizedPath) {
            if (geometry == null) return;
            final float u0 = geometry.left;
            final float u1 = geometry.right;
            final float v0 = geometry.top;
            final float v1 = geometry.bottom;
            normalizedPath.moveTo(geometry.normalizedX(u0, v0), geometry.normalizedY(u0, v0));
            normalizedPath.lineTo(geometry.normalizedX(u1, v0), geometry.normalizedY(u1, v0));
            normalizedPath.lineTo(geometry.normalizedX(u1, v1), geometry.normalizedY(u1, v1));
            normalizedPath.lineTo(geometry.normalizedX(u0, v1), geometry.normalizedY(u0, v1));
            normalizedPath.close();
        }
    }

    static final class Glyph {
        final float left, right;
        final boolean rtl;

        Glyph(float left, float right, boolean rtl) {
            this.left = left;
            this.right = right;
            this.rtl = rtl;
        }

        float edge(boolean leading) {
            return leading != rtl ? left : right;
        }
    }

    /** A band parallel to the OCR line, computed in square-pixel space before normalization. */
    static final class LineGeometry {
        final int width, height;
        final float cos, sin;
        final boolean rtl;
        final Glyph[][] words;
        final float[] wordStarts, wordEnds;
        final float left, right, top, bottom;

        LineGeometry(Line line, int width, int height) {
            this.width = width;
            this.height = height;
            final float angle = lineAngle(line, width, height);
            cos = (float) Math.cos(angle);
            sin = (float) Math.sin(angle);
            final String directionText = line.text.isEmpty() && !line.words.isEmpty()
                    ? line.words.get(0).text : line.text;
            rtl = !HgramOcrText.bidi(directionText, false).baseIsLeftToRight();
            words = new Glyph[line.words.size()][];
            wordStarts = new float[words.length];
            wordEnds = new float[words.length];
            float bandLeft = Float.POSITIVE_INFINITY;
            float bandRight = Float.NEGATIVE_INFINITY;
            final float[] centers = new float[words.length];
            final float[] heights = new float[words.length];
            for (int i = 0; i < words.length; i++) {
                final Word word = line.words.get(i);
                final float centerX = (word.left + word.right) * 0.5f;
                final float centerY = (word.top + word.bottom) * 0.5f;
                final float u = along(centerX, centerY);
                final float v = across(centerX, centerY);
                final float boxWidth = (word.right - word.left) * width;
                final float boxHeight = (word.bottom - word.top) * height;
                final float halfWidth = localHalfExtent(boxWidth, boxHeight);
                final float halfHeight = localHalfExtent(boxHeight, boxWidth);
                centers[i] = v;
                heights[i] = 2f * halfHeight;
                words[i] = wordGlyphs(word, u - halfWidth, u + halfWidth);
                float wordLeft = Float.POSITIVE_INFINITY;
                float wordRight = Float.NEGATIVE_INFINITY;
                for (Glyph glyph : words[i]) {
                    wordLeft = Math.min(wordLeft, glyph.left);
                    wordRight = Math.max(wordRight, glyph.right);
                }
                wordStarts[i] = wordLeft;
                wordEnds[i] = wordRight;
                bandLeft = Math.min(bandLeft, wordLeft);
                bandRight = Math.max(bandRight, wordRight);
            }
            left = words.length == 0 ? line.left * width : bandLeft;
            right = words.length == 0 ? line.right * width : bandRight;
            if (words.length == 0) {
                top = line.top * height;
                bottom = line.bottom * height;
            } else {
                final float center = median(centers);
                final float halfHeight = median(heights) * 0.5f;
                top = center - halfHeight;
                bottom = center + halfHeight;
            }
        }

        private float localHalfExtent(float extent, float otherExtent) {
            final float absCos = Math.abs(cos);
            final float absSin = Math.abs(sin);
            final float determinant = cos * cos - sin * sin;
            if (Math.abs(determinant) > 0.25f) {
                // Invert the expansion of a rotated rectangle into an axis-aligned box.
                final float local = (extent * absCos - otherExtent * absSin) / determinant;
                if (local > 0f) return local * 0.5f;
            }
            return (extent * absCos + otherExtent * absSin) * 0.5f;
        }

        private Glyph[] wordGlyphs(Word word, float start, float end) {
            final int count = word.offsets.length - 1;
            final Bidi bidi = HgramOcrText.bidi(word.text, rtl);
            final byte[] levels = new byte[count];
            final Integer[] visual = new Integer[count];
            float total = 0f;
            for (int i = 0; i < count; i++) {
                levels[i] = (byte) bidi.getLevelAt(word.offsets[i]);
                visual[i] = i;
                total += word.advances == null ? 1f : word.advances[i];
            }
            Bidi.reorderVisually(levels, 0, visual, 0, count);
            final Glyph[] result = new Glyph[count];
            float advance = 0f;
            for (int logical : visual) {
                final float glyphStart = start + (end - start) * advance / total;
                advance += word.advances == null ? 1f : word.advances[logical];
                result[logical] = new Glyph(glyphStart, start + (end - start) * advance / total,
                        (levels[logical] & 1) != 0);
            }
            int symbolIndex = 0;
            for (int i = 0; i < count && symbolIndex < word.symbols.size(); i++) {
                final int startOffset = word.offsets[i];
                final int endOffset = word.offsets[i + 1];
                float min = Float.POSITIVE_INFINITY;
                float max = Float.NEGATIVE_INFINITY;
                int covered = startOffset;
                for (int j = symbolIndex; j < word.symbols.size(); j++) {
                    final Symbol symbol = word.symbols.get(j);
                    if (symbol.start >= endOffset) break;
                    if (symbol.end <= endOffset) symbolIndex = j + 1;
                    if (symbol.start != covered || symbol.end > endOffset) break;
                    covered = symbol.end;
                    final float center = along((symbol.left + symbol.right) * 0.5f,
                            (symbol.top + symbol.bottom) * 0.5f);
                    final float half = localHalfExtent((symbol.right - symbol.left) * width,
                            (symbol.bottom - symbol.top) * height);
                    min = Math.min(min, center - half);
                    max = Math.max(max, center + half);
                }
                if (covered == endOffset && max > min) {
                    result[i] = new Glyph(min, max, result[i].rtl);
                }
            }
            return result;
        }

        float along(float x, float y) {
            return x * width * cos + y * height * sin;
        }

        float across(float x, float y) {
            return -x * width * sin + y * height * cos;
        }

        float alongPad(float px, float py) {
            return Math.abs(cos) * width * px + Math.abs(sin) * height * py;
        }

        float acrossPad(float px, float py) {
            return Math.abs(sin) * width * px + Math.abs(cos) * height * py;
        }

        float normalizedX(float u, float v) {
            return clamp((u * cos - v * sin) / width);
        }

        float normalizedY(float u, float v) {
            return clamp((u * sin + v * cos) / height);
        }

        void copyPoint(float u, float v, float[] out, int offset) {
            out[offset] = normalizedX(u, v);
            out[offset + 1] = normalizedY(u, v);
        }

        void copyQuad(float from, float to, float[] out) {
            final float leading = rtl ? to : from;
            final float trailing = rtl ? from : to;
            copyPoint(leading, top, out, 0);
            copyPoint(trailing, top, out, 2);
            copyPoint(trailing, bottom, out, 4);
            copyPoint(leading, bottom, out, 6);
        }
    }

    public final int imageWidth, imageHeight, space;
    public final List<Line> lines;
    final boolean adjustedText;

    private HgramOcrLayout(int imageWidth, int imageHeight, int space, List<Line> lines) {
        this(imageWidth, imageHeight, space, lines, false);
    }

    private HgramOcrLayout(int imageWidth, int imageHeight, int space, List<Line> lines,
            boolean adjustedText) {
        this.imageWidth = imageWidth;
        this.imageHeight = imageHeight;
        this.space = space == SPACE_RAW ? SPACE_RAW : SPACE_DISPLAY;
        this.lines = lines == null
                ? Collections.<Line>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(lines));
        this.adjustedText = adjustedText;
    }

    /**
     * Pixel carriers used by the engine immediately after recognition. They never escape the
     * layout factory: the resulting {@link HgramOcrLayout} contains normalized values only.
     */
    static final class PixelWord {
        final int[] box;
        final String text;
        final float confidence;
        final float[] advances;
        final List<PixelSymbol> symbols;

        PixelWord(int[] box, String text) {
            this(box, text, Float.NaN, null, Collections.emptyList());
        }

        PixelWord(int[] box, String text, float confidence, float[] advances,
                List<PixelSymbol> symbols) {
            this.box = box;
            this.text = text;
            this.confidence = confidence;
            this.advances = advances;
            this.symbols = symbols;
        }
    }

    static final class PixelSymbol {
        final int[] box;
        final String text;

        PixelSymbol(int[] box, String text) {
            this.box = box;
            this.text = text;
        }
    }

    static final class PixelLine {
        final int[] box;
        final String text;
        final List<PixelWord> words = new ArrayList<>();
        final int paragraph;

        PixelLine(int[] box, String text) {
            this(box, text, -1);
        }

        PixelLine(int[] box, String text, int paragraph) {
            this.box = box;
            this.text = text;
            this.paragraph = paragraph;
        }
    }

    /** Normalizes engine pixel boxes. Invalid/empty boxes and words are dropped. */
    static HgramOcrLayout fromPixels(int imageWidth, int imageHeight, int space,
            List<PixelLine> source) {
        if (source == null || imageWidth <= 0 || imageHeight <= 0) {
            return new HgramOcrLayout(imageWidth, imageHeight, space,
                    Collections.<Line>emptyList());
        }
        final List<Line> normalized = new ArrayList<>(Math.min(source.size(), MAX_LINES));
        final Set<Integer> splitParagraphs = new HashSet<>();
        int wordsSeen = 0;
        int nextSplitRow = 0;
        boolean filteredNoise = false;
        for (PixelLine sourceLine : source) {
            if (normalized.size() >= MAX_LINES) break;
            if (sourceLine == null) {
                continue;
            }
            float left = Float.NaN, top = Float.NaN, right = Float.NaN, bottom = Float.NaN;
            if (isValidPixelBox(sourceLine.box)) {
                left = normalize(sourceLine.box[0], imageWidth);
                top = normalize(sourceLine.box[1], imageHeight);
                right = normalize(sourceLine.box[2], imageWidth);
                bottom = normalize(sourceLine.box[3], imageHeight);
            }
            final float typicalHeight = pixelMedianHeight(sourceLine.words);
            final List<Word> words = new ArrayList<>();
            boolean lineFiltered = false;
            for (PixelWord sourceWord : sourceLine.words) {
                if (wordsSeen >= MAX_WORDS) {
                    break;
                }
                if (!isValidPixelWord(sourceWord)) {
                    continue;
                }
                if (isIsolatedNoise(sourceWord, sourceLine, source, typicalHeight)) {
                    filteredNoise = lineFiltered = true;
                    continue;
                }
                final int[] box = sourceWord.box;
                words.add(new Word(
                        normalize(box[0], imageWidth),
                        normalize(box[1], imageHeight),
                        normalize(box[2], imageWidth),
                        normalize(box[3], imageHeight),
                        sourceWord.text, sourceWord.advances,
                        normalizedSymbols(sourceWord, imageWidth, imageHeight)));
                wordsSeen++;
            }
            if (lineFiltered && words.isEmpty()) continue;
            final String text = cleanLineText(sourceLine.text);
            String[] separators = null;
            int segmentStart = 0;
            for (int i = 1; i < words.size() && normalized.size() < MAX_LINES; i++) {
                final Word before = words.get(i - 1);
                final Word after = words.get(i);
                final float gap = Math.max(after.left - before.right, before.left - after.right);
                if (sourceLine.paragraph >= 0
                        && gap * imageWidth > Math.max(3.5f * typicalHeight, imageWidth * 0.015f)) {
                    splitParagraphs.add(sourceLine.paragraph);
                    if (separators == null) separators = HgramOcrText.wordSeparators(text, words);
                    normalized.add(segment(words, separators, segmentStart, i,
                            sourceLine.paragraph, nextSplitRow));
                    segmentStart = i;
                }
            }
            if (normalized.size() < MAX_LINES) {
                if (lineFiltered || segmentStart > 0) {
                    if (separators == null) separators = HgramOcrText.wordSeparators(text, words);
                    normalized.add(segment(words, separators, segmentStart, words.size(),
                            sourceLine.paragraph, segmentStart > 0 ? nextSplitRow : -1));
                } else {
                    normalized.add(new Line(left, top, right, bottom, text, words,
                            sourceLine.paragraph, -1, 0, 0));
                }
            }
            if (segmentStart > 0) nextSplitRow++;
        }
        final HgramOcrLayout sanitized = ofNormalized(imageWidth, imageHeight, space, normalized);
        if (!filteredNoise && splitParagraphs.isEmpty()) return sanitized;
        final List<Line> ordered = splitParagraphs.isEmpty() ? sanitized.lines
                : orderColumns(sanitized.lines, splitParagraphs, imageWidth);
        return new HgramOcrLayout(imageWidth, imageHeight, space, ordered, true);
    }

    private static Line segment(List<Word> words, String[] separators, int start, int end,
            int paragraph, int splitRow) {
        final StringBuilder content = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (i > start) content.append(separators[i]);
            content.append(words.get(i).text);
        }
        return new Line(0, 0, 0, 0, content.toString(), words.subList(start, end), paragraph, splitRow, 0, 0);
    }

    private static final class Column {
        final List<Line> lines = new ArrayList<>();
        float left = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;

        void add(Line line, float start, float end) {
            lines.add(line);
            left = Math.min(left, start);
            right = Math.max(right, end);
        }
    }

    /**
     * The iterator already orders separate OCR blocks. When it merges columns into rows,
     * coalesce the split pieces only within that paragraph, leaving full-width rows in place.
     */
    private static List<Line> orderColumns(List<Line> lines, Set<Integer> splitParagraphs, int width) {
        final List<Line> ordered = new ArrayList<>(lines.size());
        final List<Column> columns = new ArrayList<>();
        int paragraph = -1;
        boolean rtl = false;
        int firstSplit = -1;
        int splitEnd = -1;
        for (int i = 0; i < lines.size(); i++) {
            final Line line = lines.get(i);
            if (line.paragraph != paragraph) {
                appendColumns(ordered, columns, rtl);
                paragraph = line.paragraph;
                rtl = line.geometry.rtl;
                firstSplit = i;
                while (firstSplit < lines.size() && lines.get(firstSplit).paragraph == paragraph
                        && lines.get(firstSplit).splitRow < 0) {
                    firstSplit++;
                }
                splitEnd = firstSplit;
                if (splitEnd < lines.size() && lines.get(splitEnd).paragraph == paragraph) {
                    final int row = lines.get(firstSplit).splitRow;
                    while (splitEnd < lines.size() && lines.get(splitEnd).splitRow == row) {
                        splitEnd++;
                    }
                }
            }
            if (!splitParagraphs.contains(paragraph) || line.words.isEmpty()) {
                appendColumns(ordered, columns, rtl);
                ordered.add(line);
                continue;
            }
            float left = Float.POSITIVE_INFINITY;
            float right = Float.NEGATIVE_INFINITY;
            for (Word word : line.words) {
                left = Math.min(left, word.left);
                right = Math.max(right, word.right);
            }
            final float margin = (line.geometry.bottom - line.geometry.top) * 0.4f / width;
            Column match = null;
            boolean spanning = spansColumns(lines, firstSplit, splitEnd, left, right);
            for (Column column : columns) {
                if (right + margin >= column.left && left - margin <= column.right) {
                    if (match != null) {
                        spanning = true;
                        break;
                    }
                    match = column;
                }
            }
            if (spanning) {
                appendColumns(ordered, columns, rtl);
                ordered.add(line);
                continue;
            }
            if (match == null) {
                match = new Column();
                columns.add(match);
            }
            match.add(line, left, right);
        }
        appendColumns(ordered, columns, rtl);
        return ordered;
    }

    private static boolean spansColumns(List<Line> lines, int start, int end, float left, float right) {
        int overlap = 0;
        for (int i = start; i < end; i++) {
            final Line seed = lines.get(i);
            if (right > seed.left && left < seed.right && ++overlap > 1) return true;
        }
        return false;
    }

    private static void appendColumns(List<Line> out, List<Column> columns, boolean rtl) {
        columns.sort((a, b) -> rtl ? Float.compare(b.right, a.right) : Float.compare(a.left, b.left));
        for (Column column : columns) out.addAll(column.lines);
        columns.clear();
    }

    private static boolean isValidPixelWord(PixelWord word) {
        return word != null && isValidPixelBox(word.box) && !isEmptyText(word.text);
    }

    private static float pixelMedianHeight(List<PixelWord> words) {
        final float[] heights = new float[words.size()];
        int count = 0;
        for (PixelWord word : words) {
            if (isValidPixelWord(word)) heights[count++] = word.box[3] - word.box[1];
        }
        return count == 0 ? 0f : median(Arrays.copyOf(heights, count));
    }

    private static boolean isIsolatedNoise(PixelWord candidate, PixelLine line,
            List<PixelLine> source, float height) {
        if (!(candidate.confidence < 60f) || candidate.text.codePointCount(0, candidate.text.length()) > 3
                || candidate.box[2] - candidate.box[0] > height * 2.4f) {
            return false;
        }
        boolean trustedNeighbor = false;
        for (PixelWord other : line.words) {
            if (other != candidate && isValidPixelWord(other)) {
                if (horizontalGap(candidate.box, other.box) < 2.8f * height) return false;
                trustedNeighbor |= other.confidence >= 70f;
            }
        }
        if (trustedNeighbor) return true;
        if (line.words.size() != 1) return false;
        // A detector may give a toolbar icon its own line. Require nearby, stronger text
        // on the same row before discarding a short singleton.
        for (PixelLine other : source) {
            if (other == null || other == line || !isValidPixelBox(other.box)) continue;
            if (candidate.box[3] <= other.box[1] || candidate.box[1] >= other.box[3]) continue;
            final int gap = horizontalGap(candidate.box, other.box);
            if (gap < 2.8f * height || gap > 12f * height) continue;
            for (PixelWord word : other.words) {
                if (isValidPixelWord(word) && word.confidence >= 70f) return true;
            }
        }
        return false;
    }

    private static int horizontalGap(int[] a, int[] b) {
        return Math.max(b[0] - a[2], a[0] - b[2]);
    }

    private static List<Symbol> normalizedSymbols(PixelWord word, int width, int height) {
        if (word.symbols.isEmpty()) return Collections.emptyList();
        final List<Symbol> result = new ArrayList<>();
        int offset = 0;
        for (PixelSymbol symbol : word.symbols) {
            if (isEmptyText(symbol.text)) continue;
            if (!word.text.startsWith(symbol.text, offset)) return Collections.emptyList();
            final int end = offset + symbol.text.length();
            if (isValidPixelBox(symbol.box)) {
                result.add(new Symbol(offset, end, symbol.box, width, height));
            }
            offset = end;
        }
        return offset == word.text.length() ? result : Collections.emptyList();
    }

    /** Sanitizes an already-normalized layout. Used by tests and by the pixel factory. */
    static HgramOcrLayout ofNormalized(int imageWidth, int imageHeight, int space,
            List<Line> source) {
        final List<Line> sanitized = new ArrayList<>();
        if (source != null) {
            int wordsSeen = 0;
            for (Line sourceLine : source) {
                if (sanitized.size() >= MAX_LINES) {
                    break;
                }
                if (sourceLine == null) {
                    continue;
                }
                final List<Word> words = new ArrayList<>();
                if (sourceLine.words != null) {
                    for (Word sourceWord : sourceLine.words) {
                        if (wordsSeen >= MAX_WORDS) {
                            break;
                        }
                        if (sourceWord == null || isEmptyText(sourceWord.text)) {
                            continue;
                        }
                        final float left = clamp(sourceWord.left);
                        final float top = clamp(sourceWord.top);
                        final float right = clamp(sourceWord.right);
                        final float bottom = clamp(sourceWord.bottom);
                        if (!isValidRect(left, top, right, bottom)) {
                            continue;
                        }
                        words.add(left == sourceWord.left && top == sourceWord.top
                                        && right == sourceWord.right && bottom == sourceWord.bottom
                                ? sourceWord : new Word(left, top, right, bottom, sourceWord.text,
                                        sourceWord.advances, sourceWord.symbols));
                        wordsSeen++;
                    }
                }
                float left = clamp(sourceLine.left);
                float top = clamp(sourceLine.top);
                float right = clamp(sourceLine.right);
                float bottom = clamp(sourceLine.bottom);
                if (!isValidRect(left, top, right, bottom)) {
                    if (words.isEmpty()) {
                        continue;
                    }
                    left = Float.MAX_VALUE;
                    top = Float.MAX_VALUE;
                    right = -Float.MAX_VALUE;
                    bottom = -Float.MAX_VALUE;
                    for (Word word : words) {
                        left = Math.min(left, word.left);
                        top = Math.min(top, word.top);
                        right = Math.max(right, word.right);
                        bottom = Math.max(bottom, word.bottom);
                    }
                }
                String text = cleanLineText(sourceLine.text);
                if (text.trim().isEmpty()) {
                    text = "";
                }
                if (text.isEmpty() && words.isEmpty()) {
                    continue;
                }
                sanitized.add(new Line(left, top, right, bottom, text, words, sourceLine.paragraph,
                        sourceLine.splitRow, imageWidth, imageHeight));
            }
        }
        return new HgramOcrLayout(imageWidth, imageHeight, space, sanitized);
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    private static float median(float[] values) {
        Arrays.sort(values);
        final int middle = values.length / 2;
        return (values[middle] + values[(values.length - 1) / 2]) * 0.5f;
    }

    /**
     * The Android Tesseract wrapper exposes axis-aligned boxes, not baselines/corner points.
     * Estimate the baseline direction from well-separated box centers in pixel space.
     */
    private static float lineAngle(Line line, int width, int height) {
        final boolean useSymbols = line.words.size() == 1;
        final List<Symbol> symbols = useSymbols ? line.words.get(0).symbols : Collections.emptyList();
        final int size = useSymbols ? symbols.size() : line.words.size();
        if (size < (useSymbols ? 3 : 2)) return 0f;
        final int count = Math.min(20, size);
        final float[] xs = new float[count];
        final float[] ys = new float[count];
        for (int i = 0; i < count; i++) {
            final int index = i * (size - 1) / (count - 1);
            if (useSymbols) {
                final Symbol symbol = symbols.get(index);
                xs[i] = (symbol.left + symbol.right) * width * 0.5f;
                ys[i] = (symbol.top + symbol.bottom) * height * 0.5f;
            } else {
                final Word word = line.words.get(index);
                xs[i] = (word.left + word.right) * width * 0.5f;
                ys[i] = (word.top + word.bottom) * height * 0.5f;
            }
        }
        final float horizontalSpan = (line.right - line.left) * width;
        final float verticalSpan = (line.bottom - line.top) * height;
        final boolean vertical = verticalSpan > horizontalSpan * 1.25f;
        final float span = vertical ? verticalSpan : horizontalSpan;
        final float minimumDistance = Math.max(2f, Math.max(span * 0.25f,
                (vertical ? horizontalSpan : verticalSpan) * (useSymbols ? 1f : 0.5f)));
        final float[] angles = new float[count * (count - 1) / 2];
        int angleCount = 0;
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                final float dx = xs[j] - xs[i];
                final float dy = ys[j] - ys[i];
                final float axis = vertical ? dy : dx;
                if (Math.abs(axis) < minimumDistance) continue;
                angles[angleCount++] = vertical ? (float) Math.atan2(dx * Math.signum(dy), Math.abs(dy))
                        : (float) Math.atan2(dy * Math.signum(dx), Math.abs(dx));
            }
        }
        if (angleCount == 0) return 0f;
        final float angle = median(Arrays.copyOf(angles, angleCount));
        if (vertical) return (float) (Math.PI / 2) - angle;
        return Math.abs(angle) < Math.toRadians(2) ? 0f : angle;
    }

    /**
     * Checks the layout aspect against the displayed bitmap aspect with a 2% tolerance.
     *
     * <p>For {@link #SPACE_RAW} the OCR frame may be unrotated, so both the direct and the
     * 90-degree swapped aspect are accepted; the consumer still has to map points once.</p>
     */
    public boolean matchesAspect(int width, int height) {
        if (width <= 0 || height <= 0 || imageWidth <= 0 || imageHeight <= 0) {
            return false;
        }
        final float layoutAspect = imageWidth / (float) imageHeight;
        final float displayAspect = width / (float) height;
        if (aspectMatches(layoutAspect, displayAspect)) {
            return true;
        }
        return space == SPACE_RAW && aspectMatches(1f / layoutAspect, displayAspect);
    }

    /** Returns the word under the point (padding is normalized), or {@code null}. */
    public Word hitWord(float nx, float ny, float padX, float padY) {
        if (Float.isNaN(nx) || Float.isNaN(ny)) {
            return null;
        }
        final float px = Math.max(0f, padX);
        final float py = Math.max(0f, padY);
        Word best = null;
        float bestArea = Float.MAX_VALUE;
        for (Line line : lines) {
            final LineGeometry geometry = line.geometry;
            final boolean rotated = geometry != null && geometry.sin != 0f;
            final float u = rotated ? geometry.along(nx, ny) : nx;
            final float v = rotated ? geometry.across(nx, ny) : ny;
            final float alongPad = rotated ? geometry.alongPad(px, py) : px;
            final float acrossPad = rotated ? geometry.acrossPad(px, py) : py;
            for (int i = 0; i < line.words.size(); i++) {
                final Word word = line.words.get(i);
                final boolean hit = rotated
                        ? contains(geometry.wordStarts[i], geometry.top, geometry.wordEnds[i],
                                geometry.bottom, u, v, alongPad, acrossPad)
                        : contains(word.left, word.top, word.right, word.bottom, nx, ny, px, py);
                if (hit) {
                    final float area = (word.right - word.left) * (word.bottom - word.top);
                    if (best == null || area < bestArea) {
                        best = word;
                        bestArea = area;
                    }
                }
            }
        }
        return best;
    }

    /** Returns the line under the point (padding is normalized), or {@code null}. */
    public Line hitLine(float nx, float ny, float padX, float padY) {
        if (Float.isNaN(nx) || Float.isNaN(ny)) {
            return null;
        }
        final float px = Math.max(0f, padX);
        final float py = Math.max(0f, padY);
        Line best = null;
        float bestArea = Float.MAX_VALUE;
        for (Line line : lines) {
            final LineGeometry geometry = line.geometry;
            final boolean hit = geometry != null && geometry.sin != 0f
                    ? contains(geometry.left, geometry.top, geometry.right, geometry.bottom,
                            geometry.along(nx, ny), geometry.across(nx, ny),
                            geometry.alongPad(px, py), geometry.acrossPad(px, py))
                    : contains(line.left, line.top, line.right, line.bottom, nx, ny, px, py);
            if (hit) {
                final float area = (line.right - line.left) * (line.bottom - line.top);
                if (best == null || area < bestArea) {
                    best = line;
                    bestArea = area;
                }
            }
        }
        return best;
    }

    /**
     * Maps a raw-space point to display space: rotate first, then mirror.
     * Orientation is normalized modulo 360; invert is 0 (none), 1 (horizontal), 2 (vertical).
     */
    public static float[] mapPoint(float x, float y, int orientation, int invert) {
        final int angle = normalizeOrientation(orientation);
        float mappedX;
        float mappedY;
        switch (angle) {
            case 90:
                mappedX = 1f - y;
                mappedY = x;
                break;
            case 180:
                mappedX = 1f - x;
                mappedY = 1f - y;
                break;
            case 270:
                mappedX = y;
                mappedY = 1f - x;
                break;
            default:
                mappedX = x;
                mappedY = y;
                break;
        }
        switch (normalizeInvert(invert)) {
            case 1:
                mappedX = 1f - mappedX;
                break;
            case 2:
                mappedY = 1f - mappedY;
                break;
            default:
                break;
        }
        return new float[]{mappedX, mappedY};
    }

    /** Inverse of {@link #mapPoint}: remove the mirror first, then rotate back. */
    public static float[] unmapPoint(float x, float y, int orientation, int invert) {
        final int angle = normalizeOrientation(orientation);
        float unmappedX = x;
        float unmappedY = y;
        switch (normalizeInvert(invert)) {
            case 1:
                unmappedX = 1f - unmappedX;
                break;
            case 2:
                unmappedY = 1f - unmappedY;
                break;
            default:
                break;
        }
        switch (angle) {
            case 90:
                return new float[]{unmappedY, 1f - unmappedX};
            case 180:
                return new float[]{1f - unmappedX, 1f - unmappedY};
            case 270:
                return new float[]{1f - unmappedY, unmappedX};
            default:
                return new float[]{unmappedX, unmappedY};
        }
    }

    private static int normalizeOrientation(int orientation) {
        int angle = orientation % 360;
        if (angle < 0) {
            angle += 360;
        }
        return angle;
    }

    private static int normalizeInvert(int invert) {
        return invert == 1 || invert == 2 ? invert : 0;
    }

    private static boolean aspectMatches(float layoutAspect, float displayAspect) {
        return Math.abs(layoutAspect / displayAspect - 1f) <= 0.02f;
    }

    private static boolean contains(float left, float top, float right, float bottom,
            float x, float y, float padX, float padY) {
        return x >= left - padX && x <= right + padX
                && y >= top - padY && y <= bottom + padY;
    }

    private static boolean isValidPixelBox(int[] box) {
        return box != null && box.length >= 4 && box[2] > box[0] && box[3] > box[1];
    }

    private static boolean isValidRect(float left, float top, float right, float bottom) {
        return right > left && bottom > top;
    }

    private static boolean isEmptyText(String text) {
        return text == null || text.trim().isEmpty();
    }

    private static float normalize(int pixel, int size) {
        return clamp(pixel / (float) size);
    }

    private static float clamp(float value) {
        if (Float.isNaN(value)) {
            return 0f;
        }
        if (value < 0f) {
            return 0f;
        }
        if (value > 1f) {
            return 1f;
        }
        return value;
    }

    /** Keeps line text verbatim except for trailing/leading line breaks. */
    private static String cleanLineText(String text) {
        if (text == null) {
            return "";
        }
        int start = 0;
        int end = text.length();
        while (start < end && (text.charAt(start) == '\n' || text.charAt(start) == '\r')) {
            start++;
        }
        while (end > start && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) {
            end--;
        }
        return text.substring(start, end);
    }
}
