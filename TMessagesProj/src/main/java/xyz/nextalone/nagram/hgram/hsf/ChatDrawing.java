package xyz.nextalone.nagram.hgram.hsf;

import org.telegram.messenger.R;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * chat_drawing v1 fields: {"anchor":"reply"|"thread_reply","space":0|384|768,"ink":["..."]}.
 * Only Telegram's local, same-peer reply header identifies a target. Private chats can have
 * different message IDs at each end. No account, peer, sender ID or list position is transmitted.
 *
 * ink = canonical padded Base64 in 512-character chunks (last may be shorter). Concatenated
 * stroke records, big endian: tool:u8 (0 pen, 1 arrow, 2 marker, 3 dots, 4 clear, 5 neon),
 * width:u8, RGB:u24, count:u16, first x:u16 y:i16, then dx:i8 dy:i8. For a delta outside
 * [-127,127] use 0x80 followed by absolute x:u16 y:i16. No padding or trailing records.
 * One unit is 1/1024 of the chat width on both axes. Origin = left edge, bottom of target row,
 * before its optional space. The same transform is used for preview, history and the outbox.
 */
public final class ChatDrawing extends HsfModule<ChatDrawing.Drawing> {
    public static final ChatDrawing INSTANCE = new ChatDrawing();
    static final int PEN = 0, ARROW = 1, MARKER = 2, DOTS = 3, ERASE = 4, NEON = 5;
    static final int UNIT = 1024, MAX_Y = 4096, SPACE = 384, MAX_SPACE = 2 * SPACE;
    static final int MAX_STROKES = 64, MAX_POINTS = 900, MIN_WIDTH = 2, MAX_WIDTH = 80;
    static final int MAX_LENGTH = 32 * UNIT;
    private static final int MAX_BYTES = 2048, CHUNK = 512;

    private ChatDrawing() {
        super("chat_drawing", R.string.HsfDrawing, false);
    }

    public static final class Drawing {
        final boolean threaded;
        final int space;
        final List<Stroke> strokes;

        Drawing(int space, List<Stroke> strokes) {
            this(false, space, strokes);
        }

        Drawing(boolean threaded, int space, List<Stroke> strokes) {
            this.threaded = threaded;
            this.space = space;
            this.strokes = Collections.unmodifiableList(new ArrayList<>(strokes));
        }
    }

    static final class Stroke {
        final int tool, width, rgb;
        private final int[] xy;

        Stroke(int tool, int width, int rgb, int[] xy) {
            this.tool = tool;
            this.width = width;
            this.rgb = rgb;
            this.xy = xy.clone();
        }

        int size() { return xy.length / 2; }
        int x(int i) { return xy[2 * i]; }
        int y(int i) { return xy[2 * i + 1]; }
    }

    static boolean valid(Drawing drawing) {
        if (drawing.space < 0 || drawing.space > MAX_SPACE || drawing.space % SPACE != 0
                || drawing.strokes.isEmpty() || drawing.strokes.size() > MAX_STROKES
                || drawing.strokes.get(0).tool == ERASE) return false;
        int points = 0;
        double length = 0;
        for (Stroke s : drawing.strokes) {
            if (s.tool < PEN || s.tool > NEON || s.width < MIN_WIDTH || s.width > MAX_WIDTH
                    || (s.rgb & 0xff000000) != 0 || s.tool == ERASE && s.rgb != 0
                    || s.xy.length % 2 != 0 || s.size() < 1 || (points += s.size()) > MAX_POINTS
                    || s.tool == ARROW && s.size() != 2) return false;
            for (int i = 0; i < s.size(); i++) {
                if (s.x(i) < 0 || s.x(i) > UNIT || s.y(i) < -MAX_Y || s.y(i) > MAX_Y) return false;
                if (i > 0) {
                    int dx = s.x(i) - s.x(i - 1), dy = s.y(i) - s.y(i - 1);
                    if (dx == 0 && dy == 0 || (length += Math.hypot(dx, dy)) > MAX_LENGTH) return false;
                }
            }
        }
        return true;
    }

    @Override protected Drawing validate(Map<String, Object> fields) {
        boolean threaded = "thread_reply".equals(fields.get("anchor"));
        if (fields.size() != 3 || !threaded && !"reply".equals(fields.get("anchor"))
                || !(fields.get("space") instanceof Long space) || space < 0 || space > MAX_SPACE
                || !(fields.get("ink") instanceof List<?> parts) || parts.isEmpty() || parts.size() > 6) return null;
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (!(parts.get(i) instanceof String part) || part.isEmpty() || part.length() > CHUNK
                    || i + 1 < parts.size() && part.length() != CHUNK) return null;
            joined.append(part);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(joined.toString());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
        if (bytes.length > MAX_BYTES || !Base64.getEncoder().encodeToString(bytes).contentEquals(joined)) return null;
        ByteBuffer in = ByteBuffer.wrap(bytes);
        ArrayList<Stroke> strokes = new ArrayList<>();
        int points = 0;
        while (in.hasRemaining()) {
            if (strokes.size() >= MAX_STROKES || in.remaining() < 11) return null;
            int tool = in.get() & 255, width = in.get() & 255;
            int rgb = (in.get() & 255) << 16 | (in.getShort() & 65535);
            int count = in.getShort() & 65535;
            if (count < 1 || (points += count) > MAX_POINTS || in.remaining() < count * 2 + 2) return null;
            int[] xy = new int[2 * count];
            for (int i = 0; i < xy.length; i += 2) {
                if (in.remaining() < 2) return null;
                int dx = i == 0 ? -128 : in.get();
                if (dx == -128) {
                    if (in.remaining() < 4) return null;
                    xy[i] = in.getShort() & 65535;
                    xy[i + 1] = in.getShort();
                    if (i > 0 && small(xy[i] - xy[i - 2], xy[i + 1] - xy[i - 1])) return null;
                } else {
                    int dy = in.get();
                    if (dy == -128) return null;
                    xy[i] = xy[i - 2] + dx;
                    xy[i + 1] = xy[i - 1] + dy;
                }
            }
            strokes.add(new Stroke(tool, width, rgb, xy));
        }
        Drawing drawing = new Drawing(threaded, space.intValue(), strokes);
        return valid(drawing) ? drawing : null;
    }

    private static boolean small(int dx, int dy) {
        return Math.abs(dx) <= 127 && Math.abs(dy) <= 127;
    }

    @Override protected Map<String, Object> serialize(Drawing value) {
        if (!valid(value)) throw new IllegalArgumentException();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Stroke s : value.strokes) {
            out.write(s.tool);
            out.write(s.width);
            out.write(s.rgb >>> 16);
            word(out, s.rgb);
            word(out, s.size());
            for (int i = 0; i < s.size(); i++) {
                if (i != 0) {
                    int dx = s.x(i) - s.x(i - 1), dy = s.y(i) - s.y(i - 1);
                    if (small(dx, dy)) {
                        out.write(dx);
                        out.write(dy);
                        continue;
                    }
                    out.write(0x80);
                }
                word(out, s.x(i));
                word(out, s.y(i));
            }
        }
        if (out.size() > MAX_BYTES) throw new IllegalArgumentException();
        String data = Base64.getEncoder().encodeToString(out.toByteArray());
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < data.length(); i += CHUNK) {
            parts.add(data.substring(i, Math.min(i + CHUNK, data.length())));
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("anchor", value.threaded ? "thread_reply" : "reply");
        fields.put("space", (long) value.space);
        fields.put("ink", parts);
        return fields;
    }

    private static void word(ByteArrayOutputStream out, int n) {
        out.write(n >>> 8);
        out.write(n);
    }
}
