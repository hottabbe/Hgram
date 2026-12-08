package xyz.nextalone.nagram.hgram;

import android.graphics.Matrix;
import android.graphics.Path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A logical text range with grapheme endpoints and normalized image geometry. */
public final class HgramOcrSelection {

    public static final class WordRef {
        public final int index;
        public final int lineIndex;
        public final int wordIndex;
        public final HgramOcrLayout.Line line;
        public final HgramOcrLayout.Word word;
        final String separator;

        WordRef(int index, int lineIndex, int wordIndex,
                HgramOcrLayout.Line line, HgramOcrLayout.Word word, String separator) {
            this.index = index;
            this.lineIndex = lineIndex;
            this.wordIndex = wordIndex;
            this.line = line;
            this.word = word;
            this.separator = separator;
        }
    }

    private final List<WordRef> words = new ArrayList<>();
    private final HgramOcrLayout layout;
    private final int[] lineStarts;
    private final float[] screenQuad = new float[8];
    private int anchor = -1;
    private int focus = -1;
    private int anchorGlyph;
    private int focusGlyph;
    private boolean anchorLeadsOnTie = true;

    public HgramOcrSelection(HgramOcrLayout layout) {
        this.layout = layout;
        lineStarts = new int[layout == null ? 1 : layout.lines.size() + 1];
        if (layout != null) {
            for (int lineIndex = 0; lineIndex < layout.lines.size(); lineIndex++) {
                final HgramOcrLayout.Line line = layout.lines.get(lineIndex);
                lineStarts[lineIndex] = words.size();
                final String[] separators = HgramOcrText.wordSeparators(line.text, line.words);
                for (int wordIndex = 0; wordIndex < line.words.size(); wordIndex++) {
                    words.add(new WordRef(words.size(), lineIndex, wordIndex, line,
                            line.words.get(wordIndex), separators[wordIndex]));
                }
            }
            lineStarts[layout.lines.size()] = words.size();
        }
    }

    public int wordCount() {
        return words.size();
    }

    public boolean hasSelection() {
        return anchor >= 0 && focus >= 0 && !words.isEmpty();
    }

    public int startIndex() {
        return hasSelection() ? Math.min(anchor, focus) : -1;
    }

    public int endIndex() {
        return hasSelection() ? Math.max(anchor, focus) : -1;
    }

    public int anchor() {
        return anchor;
    }

    public int focus() {
        return focus;
    }

    public WordRef wordAt(int index) {
        return index >= 0 && index < words.size() ? words.get(index) : null;
    }

    public WordRef startWord() {
        final int start = startIndex();
        return start < 0 ? null : words.get(start);
    }

    public WordRef endWord() {
        final int end = endIndex();
        return end < 0 ? null : words.get(end);
    }

    public List<WordRef> selectedWords() {
        if (!hasSelection()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(words.subList(startIndex(), endIndex() + 1)));
    }

    public int indexOf(HgramOcrLayout.Word word) {
        if (word == null) return -1;
        for (WordRef ref : words) {
            if (ref.word == word) return ref.index;
        }
        return -1;
    }

    public int firstIndexOfLine(HgramOcrLayout.Line line) {
        if (line == null) return -1;
        for (WordRef ref : words) {
            if (ref.line == line) return ref.index;
        }
        return -1;
    }

    public int lastIndexOfLine(HgramOcrLayout.Line line) {
        if (line == null) return -1;
        int last = -1;
        for (WordRef ref : words) {
            if (ref.line == line) last = ref.index;
        }
        return last;
    }

    public void selectWord(HgramOcrLayout.Word word) {
        final int index = indexOf(word);
        if (index >= 0) {
            selectWordRange(index, index);
        }
    }

    public void selectLine(HgramOcrLayout.Line line) {
        final int first = firstIndexOfLine(line);
        final int last = lastIndexOfLine(line);
        if (first >= 0 && last >= 0) {
            selectWordRange(first, last);
        }
    }

    public void selectAll() {
        if (!words.isEmpty()) selectWordRange(0, words.size() - 1);
    }

    public void selectBlock(HgramOcrLayout.Line line) {
        final int firstWord = firstIndexOfLine(line);
        if (firstWord < 0) return;
        final int lineIndex = words.get(firstWord).lineIndex;
        int first = lineIndex;
        int last = lineIndex;
        while (first > 0 && sameBlock(layout.lines.get(first - 1), layout.lines.get(first))) {
            first--;
        }
        while (last + 1 < layout.lines.size()
                && sameBlock(layout.lines.get(last), layout.lines.get(last + 1))) {
            last++;
        }
        selectWordRange(lineStarts[first], lineStarts[last + 1] - 1);
    }

    private static boolean sameBlock(HgramOcrLayout.Line a, HgramOcrLayout.Line b) {
        if (a.paragraph != b.paragraph || a.words.isEmpty() || b.words.isEmpty()
                || !sameLane(a.geometry, b.geometry)) return false;
        return a.paragraph >= 0 || b.top - a.bottom <= 1.5f * Math.max(a.bottom - a.top, b.bottom - b.top);
    }

    private void selectWordRange(int first, int last) {
        anchor = first;
        focus = last;
        anchorGlyph = first <= last ? 0 : lastGlyph(first);
        focusGlyph = first <= last ? lastGlyph(last) : 0;
        anchorLeadsOnTie = true;
    }

    private int lastGlyph(int wordIndex) {
        return words.get(wordIndex).word.offsets.length - 2;
    }

    public void extendTo(HgramOcrLayout.Word word) {
        final int index = indexOf(word);
        if (index >= 0) selectWordRange(anchor, index);
    }

    public void extendToLine(HgramOcrLayout.Line line) {
        if (!hasSelection()) return;
        final int first = firstIndexOfLine(line);
        final int last = lastIndexOfLine(line);
        if (first < 0 || last < 0) return;
        // Keep the anchor side; dragging through a line chooses its near edge.
        final int current = focus;
        if (current <= first) {
            selectWordRange(anchor, first);
        } else if (current >= last) {
            selectWordRange(anchor, last);
        }
    }

    public void extendToNearest(HgramOcrLayout.Line line, float nx) {
        final int index = nearestWordIndex(line, nx);
        if (index >= 0) selectWordRange(anchor, index);
    }

    public void extendAnchorToNearest(HgramOcrLayout.Line line, float nx) {
        final int index = nearestWordIndex(line, nx);
        if (index >= 0) selectWordRange(index, focus);
    }

    private int nearestWordIndex(HgramOcrLayout.Line line, float nx) {
        int best = -1;
        float bestDistance = Float.MAX_VALUE;
        for (WordRef ref : words) {
            if (ref.line != line) continue;
            final float center = (ref.word.left + ref.word.right) * 0.5f;
            final float distance = Math.abs(center - nx);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = ref.index;
            }
        }
        return best;
    }

    public void extendAnchorTo(HgramOcrLayout.Word word) {
        final int index = indexOf(word);
        if (index >= 0) selectWordRange(index, focus);
    }

    public void extendAnchorToLine(HgramOcrLayout.Line line) {
        if (!hasSelection()) return;
        final int first = firstIndexOfLine(line);
        final int last = lastIndexOfLine(line);
        if (first < 0 || last < 0) return;
        if (anchor <= first) {
            selectWordRange(first, focus);
        } else if (anchor >= last) {
            selectWordRange(last, focus);
        }
    }

    private boolean anchorLeads() {
        return anchor < focus || (anchor == focus && (anchorGlyph < focusGlyph
                || (anchorGlyph == focusGlyph && anchorLeadsOnTie)));
    }

    public boolean isAnchorFirst() {
        return hasSelection() && anchorLeads();
    }

    private int firstGlyph() {
        return anchorLeads() ? anchorGlyph : focusGlyph;
    }

    private int endGlyph() {
        return anchorLeads() ? focusGlyph : anchorGlyph;
    }

    /** Writes one continuous band for the selected part of the specified layout line. */
    public boolean copyHighlightQuad(int lineIndex, float[] out) {
        if (!hasSelection() || lineIndex < 0 || lineIndex >= lineStarts.length - 1
                || out == null || out.length < 8) return false;
        final int start = startIndex();
        final int end = endIndex();
        final int first = Math.max(start, lineStarts[lineIndex]);
        final int last = Math.min(end, lineStarts[lineIndex + 1] - 1);
        if (first > last) return false;
        final HgramOcrLayout.Line line = layout.lines.get(lineIndex);
        final HgramOcrLayout.LineGeometry geometry = line.geometry;
        if (geometry == null) return false;
        if (first == lineStarts[lineIndex] && last == lineStarts[lineIndex + 1] - 1
                && (first != start || firstGlyph() == 0)
                && (last != end || endGlyph() == lastGlyph(last))) {
            return line.copyHighlightQuad(out);
        }
        float left = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;
        for (int i = first; i <= last; i++) {
            final int wordIndex = words.get(i).wordIndex;
            final HgramOcrLayout.Glyph[] glyphs = geometry.words[wordIndex];
            final int from = i == start ? firstGlyph() : 0;
            final int to = i == end ? endGlyph() : glyphs.length - 1;
            if (from == 0 && to == glyphs.length - 1) {
                left = Math.min(left, geometry.wordStarts[wordIndex]);
                right = Math.max(right, geometry.wordEnds[wordIndex]);
                continue;
            }
            for (int j = from; j <= to; j++) {
                left = Math.min(left, glyphs[j].left);
                right = Math.max(right, glyphs[j].right);
            }
        }
        geometry.copyQuad(left, right, out);
        return true;
    }

    /** Writes the normalized top and bottom points of the moving text edge. */
    public boolean copyHandle(boolean anchorHandle, float[] out) {
        if (!hasSelection() || out == null || out.length < 4) return false;
        final WordRef word = words.get(anchorHandle ? anchor : focus);
        final HgramOcrLayout.LineGeometry geometry = word.line.geometry;
        if (geometry == null) return false;
        final HgramOcrLayout.Glyph glyph = geometry.words[word.wordIndex][anchorHandle ? anchorGlyph : focusGlyph];
        final float edge = glyph.edge(anchorHandle == anchorLeads());
        geometry.copyPoint(edge, geometry.top, out, 0);
        geometry.copyPoint(edge, geometry.bottom, out, 2);
        return true;
    }

    /**
     * Rewrites the screen-space highlight path and maps the handle stems with the same matrix.
     * Each stem contains its top and bottom points, and may be {@code null} if not needed.
     */
    public boolean writeSelectionPath(Path screenPath, Matrix normalizedToScreen, float cornerRadiusPx,
            float[] anchorStem, float[] focusStem) {
        screenPath.rewind();
        if (!hasSelection()) return false;
        final int firstLine = startWord().lineIndex;
        final int lastLine = endWord().lineIndex;
        boolean hasPath = false;
        for (int i = firstLine; i <= lastLine; i++) {
            if (copyHighlightQuad(i, screenQuad)) {
                normalizedToScreen.mapPoints(screenQuad);
                HgramOcrSelectionGeometry.addRoundedQuad(screenPath, screenQuad, cornerRadiusPx);
                hasPath = true;
            }
        }
        if (copyHandle(true, anchorStem)) normalizedToScreen.mapPoints(anchorStem, 0, anchorStem, 0, 2);
        if (copyHandle(false, focusStem)) normalizedToScreen.mapPoints(focusStem, 0, focusStem, 0, 2);
        return hasPath;
    }

    public boolean extendCharacter(float normalizedX, float normalizedY, boolean anchorSide,
            float padX, float padY) {
        return moveHandle(anchorSide, normalizedX, normalizedY, padX, padY);
    }

    /**
     * Moves one handle to the nearest grapheme edge, keeping the other endpoint fixed.
     * Keep passing the same handle identity after crossing the fixed endpoint.
     */
    public boolean moveHandle(boolean anchorHandle, float nx, float ny, float padX, float padY) {
        if (!hasSelection() || Float.isNaN(nx) || Float.isNaN(ny)
                || Float.isInfinite(nx) || Float.isInfinite(ny)) return false;
        final int previousWord = anchorHandle ? anchor : focus;
        final int previousGlyph = anchorHandle ? anchorGlyph : focusGlyph;
        final WordRef previous = words.get(previousWord);
        final int targetLine = dragLine(previous, nx, ny, Math.max(0f, padX), Math.max(0f, padY));
        if (targetLine < 0) return false;
        final HgramOcrLayout.LineGeometry geometry = layout.lines.get(targetLine).geometry;
        final float along = geometry.along(nx, ny);
        final int fixedWord = anchorHandle ? focus : anchor;
        final int fixedGlyph = anchorHandle ? focusGlyph : anchorGlyph;
        final boolean wasLeading = anchorHandle == anchorLeads();
        int bestWord = previousWord;
        int bestGlyph = previousGlyph;
        float bestDistance = Float.POSITIVE_INFINITY;
        for (int i = lineStarts[targetLine]; i < lineStarts[targetLine + 1]; i++) {
            final HgramOcrLayout.Glyph[] glyphs = geometry.words[words.get(i).wordIndex];
            for (int j = 0; j < glyphs.length; j++) {
                final boolean leading = i < fixedWord || (i == fixedWord
                        && (j < fixedGlyph || (j == fixedGlyph && wasLeading)));
                final float distance = Math.abs(glyphs[j].edge(leading) - along);
                if (distance < bestDistance || (distance == bestDistance && i == previousWord && j == previousGlyph)) {
                    bestDistance = distance;
                    bestWord = i;
                    bestGlyph = j;
                }
            }
        }
        if (bestWord == previousWord && bestGlyph == previousGlyph) return false;
        anchorLeadsOnTie = anchorLeads();
        if (anchorHandle) {
            anchor = bestWord;
            anchorGlyph = bestGlyph;
        } else {
            focus = bestWord;
            focusGlyph = bestGlyph;
        }
        return true;
    }

    private int dragLine(WordRef current, float x, float y, float px, float py) {
        final HgramOcrLayout.LineGeometry active = current.line.geometry;
        if (active == null) return -1;
        int best = -1;
        float bestScore = Float.POSITIVE_INFINITY;
        for (int i = 0; i < layout.lines.size(); i++) {
            final HgramOcrLayout.LineGeometry candidate = layout.lines.get(i).geometry;
            if (candidate == null || lineStarts[i] == lineStarts[i + 1]) continue;
            final float cross = candidate.across(x, y);
            final float tolerance = candidate.acrossPad(px, py);
            if (cross < candidate.top - tolerance || cross > candidate.bottom + tolerance) continue;
            final float along = candidate.along(x, y);
            final float outside = Math.max(0f, Math.max(candidate.left - along, along - candidate.right));
            if (i != current.lineIndex && !sameLane(active, candidate)
                    && outside > Math.min(candidate.alongPad(px, py), (candidate.bottom - candidate.top) * 0.2f)) {
                continue;
            }
            final float score = Math.abs(cross - (candidate.top + candidate.bottom) * 0.5f) + outside;
            if (score < bestScore || (score == bestScore && i == current.lineIndex)) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private static boolean sameLane(HgramOcrLayout.LineGeometry a, HgramOcrLayout.LineGeometry b) {
        if (a == null || b == null) return false;
        // Project b's inline span onto a's axis. Parallel skewed lines have different
        // baselines but can still share a column.
        final float dot = a.cos * b.cos + a.sin * b.sin;
        final float offset = (a.sin * b.cos - a.cos * b.sin) * (b.top + b.bottom) * 0.5f;
        final float first = b.left * dot + offset;
        final float last = b.right * dot + offset;
        final float margin = Math.min(a.bottom - a.top, b.bottom - b.top) * 0.4f;
        return a.right + margin > Math.min(first, last) && a.left - margin < Math.max(first, last);
    }

    public void clear() {
        anchor = focus = -1;
    }

    /** Exact selected graphemes, preserving recognized word spacing and line breaks. */
    public String text() {
        if (!hasSelection()) return "";
        final StringBuilder out = new StringBuilder();
        int previousLine = -1;
        final int start = startIndex();
        final int end = endIndex();
        for (int i = start; i <= end; i++) {
            final WordRef ref = words.get(i);
            if (out.length() > 0) {
                if (ref.lineIndex == previousLine) {
                    out.append(ref.separator);
                } else {
                    out.append('\n');
                }
            }
            final int startOffset = i == start ? ref.word.offsets[firstGlyph()] : 0;
            final int endOffset = i == end ? ref.word.offsets[endGlyph() + 1] : ref.word.text.length();
            out.append(ref.word.text, startOffset, endOffset);
            previousLine = ref.lineIndex;
        }
        return out.toString();
    }
}
