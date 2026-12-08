package xyz.nextalone.nagram.hgram;

import java.text.Bidi;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure helpers for local OCR: downscale calculation and ordered text assembly. */
public final class HgramOcrText {

    public static final int MAX_LONG_SIDE = 1600;
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private HgramOcrText() {
    }

    public static int scaledLongSide(int width, int height, int maxLongSide) {
        int longest = Math.max(width, height);
        if (longest <= 0 || maxLongSide <= 0 || longest <= maxLongSide) {
            return Math.max(0, longest);
        }
        return maxLongSide;
    }

    public static int scaledShortSide(int width, int height, int maxLongSide) {
        int longest = Math.max(width, height);
        if (longest <= 0 || maxLongSide <= 0 || longest <= maxLongSide) {
            return Math.min(Math.max(0, width), Math.max(0, height));
        }
        int shortest = Math.min(width, height);
        return Math.max(1, Math.round(shortest * (maxLongSide / (float) longest)));
    }

    /**
     * Joins recognized lines in reading order. Empty lines are dropped, while the
     * original line boundaries are preserved with a single newline.
     */
    public static String joinLines(List<String> lines) {
        if (lines == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String line : lines) {
            if (line == null) {
                continue;
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(trimmed);
        }
        return out.toString();
    }

    public static String copyText(String text) {
        return text == null ? "" : text;
    }

    static int[] graphemeOffsets(String text) {
        final Matcher matcher = GRAPHEME.matcher(text);
        final List<Integer> ends = new ArrayList<>();
        while (matcher.find()) {
            ends.add(matcher.end());
        }
        final int[] offsets = new int[ends.size() + 1];
        for (int i = 0; i < ends.size(); i++) {
            offsets[i + 1] = ends.get(i);
        }
        return offsets;
    }

    /** Separators copied from the recognized line, indexed by the word that follows them. */
    static String[] wordSeparators(String text, List<HgramOcrLayout.Word> words) {
        final String[] separators = new String[words.size()];
        int end = 0;
        boolean previousFound = false;
        for (int i = 0; i < words.size(); i++) {
            final String word = words.get(i).text;
            final int start = text.indexOf(word, end);
            separators[i] = i == 0 ? "" : " ";
            if (start >= 0) {
                if (previousFound) {
                    final String gap = text.substring(end, start);
                    if (isSpacing(gap)) {
                        separators[i] = gap;
                    }
                }
                end = start + word.length();
            }
            previousFound = start >= 0;
        }
        return separators;
    }

    private static boolean isSpacing(String gap) {
        for (int i = 0; i < gap.length(); i++) {
            final char c = gap.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) return false;
        }
        return true;
    }

    static Bidi bidi(String text, boolean defaultRtl) {
        return new Bidi(text, defaultRtl ? Bidi.DIRECTION_DEFAULT_RIGHT_TO_LEFT
                : Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT);
    }
}
