package xyz.nextalone.nagram.hgram.hsf;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** HSF v1 is exactly two lines (LF only). The original Telegram string is always the fallback. */
final class HsfWire {
    static final String FALLBACK = "Please install latest Hgram to view this feature from @hgram_updates";
    static final String PREFIX = FALLBACK + "\nHSF:";
    static final int MAX_FRAME = 4096;
    static final int MAX_BYTES = 3000;
    static final int MAX_TEXT = 2800;
    private static final int MAX_DEPTH = 8, MAX_NODES = 128, MAX_KEY = 64, MAX_STRING = 512;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,31}");

    final String module;
    final Map<String, Object> fields;
    final String text;

    private HsfWire(String module, Map<String, Object> fields, String text) {
        this.module = module;
        this.fields = fields;
        this.text = text;
    }

    static boolean validId(String id) {
        return id != null && id.length() <= 32 && ID.matcher(id).matches();
    }

    static boolean candidate(String raw) {
        return raw != null && raw.length() <= MAX_FRAME && raw.startsWith(PREFIX);
    }

    static HsfWire decode(String raw) throws IOException {
        if (!candidate(raw)) return null;
        int length = raw.length() - PREFIX.length();
        if (length == 0 || length % 4 != 0 || length / 4 * 3 > MAX_BYTES) return null;
        String encoded = raw.substring(PREFIX.length());
        byte[] bytes = Base64.getDecoder().decode(encoded);
        // Also rejects nonzero unused bits in the last quartet.
        if (!Base64.getEncoder().encodeToString(bytes).equals(encoded)) return null;
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (json.startsWith("\ufeff")) return null;
        try (JsonReader in = reader(json)) {
            in.beginObject();
            String id = null, text = null;
            boolean version = false, fallback = false;
            Map<String, Object> fields = null;
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "hsf_ver":
                        if (version || in.peek() != JsonToken.NUMBER || !"1".equals(in.nextString())) return null;
                        version = true;
                        break;
                    case "fallback":
                        if (fallback || !FALLBACK.equals(readString(in, FALLBACK.length()))) return null;
                        fallback = true;
                        break;
                    case "module":
                        if (id != null || !validId(id = readString(in, 32))) return null;
                        break;
                    case "fields":
                        if (fields != null) return null;
                        fields = new Fields().readObject(in, 1);
                        break;
                    case "text":
                        if (text != null) return null;
                        text = readString(in, MAX_TEXT);
                        break;
                    default:
                        return null;
                }
            }
            in.endObject();
            if (!version || !fallback || id == null || fields == null || in.peek() != JsonToken.END_DOCUMENT) return null;
            return new HsfWire(id, fields, text);
        }
    }

    private static JsonReader reader(String json) {
        JsonReader in = new JsonReader(new StringReader(json));
        in.setStrictness(Strictness.STRICT);
        return in;
    }

    private static String readString(JsonReader in, int limit) throws IOException {
        if (in.peek() != JsonToken.STRING) throw new IllegalArgumentException();
        return checked(in.nextString(), limit);
    }

    private static String checked(String value, int limit) {
        if (value.length() > limit) throw new IllegalArgumentException();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!Character.isSurrogate(c)) continue;
            if (++i == value.length() || !Character.isSurrogatePair(c, value.charAt(i))) throw new IllegalArgumentException();
        }
        return value;
    }

    /** Snapshot the local editor result through the same bounded field schema as the receiver. */
    static Map<String, Object> snapshot(Map<String, Object> fields) throws IOException {
        StringWriter buffer = new StringWriter();
        try (JsonWriter out = new JsonWriter(buffer)) {
            new Fields().write(out, fields, 1);
        }
        if (buffer.getBuffer().length() > MAX_BYTES) throw new IllegalArgumentException();
        try (JsonReader in = reader(buffer.toString())) {
            return new Fields().readObject(in, 1);
        }
    }

    static String encode(String module, Map<String, Object> fields, String text, int maxLength) throws IOException {
        if (!validId(module) || fields == null || maxLength <= PREFIX.length()) return null;
        StringWriter buffer = new StringWriter();
        try (JsonWriter out = new JsonWriter(buffer)) {
            out.beginObject().name("hsf_ver").value(1).name("fallback").value(FALLBACK)
                    .name("module").value(module).name("fields");
            new Fields().write(out, fields, 1);
            if (text != null) out.name("text").value(checked(text, MAX_TEXT));
            out.endObject();
        }
        if (buffer.getBuffer().length() > MAX_BYTES) return null;
        byte[] bytes = buffer.toString().getBytes(StandardCharsets.UTF_8);
        int size = PREFIX.length() + (bytes.length + 2) / 3 * 4;
        if (bytes.length > MAX_BYTES || size > Math.min(MAX_FRAME, maxLength)) return null;
        return PREFIX + Base64.getEncoder().encodeToString(bytes);
    }

    /** Fields contain objects, arrays, strings, signed integers (Long) and booleans. No coercions. */
    private static final class Fields {
        private int nodes;

        private void visit(int depth) {
            if (depth > MAX_DEPTH || ++nodes > MAX_NODES) throw new IllegalArgumentException();
        }

        Map<String, Object> readObject(JsonReader in, int depth) throws IOException {
            visit(depth);
            in.beginObject();
            Map<String, Object> map = new LinkedHashMap<>();
            while (in.hasNext()) {
                String key = checked(in.nextName(), MAX_KEY);
                if (map.containsKey(key)) throw new IllegalArgumentException();
                map.put(key, read(in, depth + 1));
            }
            in.endObject();
            return Collections.unmodifiableMap(map);
        }

        private Object read(JsonReader in, int depth) throws IOException {
            if (in.peek() == JsonToken.BEGIN_OBJECT) return readObject(in, depth);
            visit(depth);
            switch (in.peek()) {
                case BEGIN_ARRAY:
                    in.beginArray();
                    List<Object> list = new ArrayList<>();
                    while (in.hasNext()) list.add(read(in, depth + 1));
                    in.endArray();
                    return Collections.unmodifiableList(list);
                case BOOLEAN: return in.nextBoolean();
                case NUMBER: return Long.valueOf(in.nextString());
                case STRING: return readString(in, MAX_STRING);
                default: throw new IllegalArgumentException();
            }
        }

        void write(JsonWriter out, Object value, int depth) throws IOException {
            visit(depth);
            if (value instanceof Map<?, ?> map) {
                out.beginObject();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.name(checked((String) entry.getKey(), MAX_KEY));
                    write(out, entry.getValue(), depth + 1);
                }
                out.endObject();
            } else if (value instanceof List<?> list) {
                out.beginArray();
                for (Object element : list) write(out, element, depth + 1);
                out.endArray();
            } else if (value instanceof String string) {
                out.value(checked(string, MAX_STRING));
            } else if (value instanceof Long number) {
                out.value(number.longValue());
            } else if (value instanceof Boolean flag) {
                out.value(flag.booleanValue());
            } else {
                throw new IllegalArgumentException();
            }
        }
    }
}
