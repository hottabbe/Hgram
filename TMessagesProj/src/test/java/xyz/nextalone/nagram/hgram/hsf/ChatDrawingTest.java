package xyz.nextalone.nagram.hgram.hsf;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static xyz.nextalone.nagram.hgram.hsf.ChatDrawing.*;

public class ChatDrawingTest {
    private static Stroke stroke(int tool, int... xy) {
        return new Stroke(tool, 12, tool == ERASE ? 0 : 0x11aaff, xy);
    }

    @Test public void typedRoundTripIncludesAllToolsAndPreservesOrdinaryText() {
        int[] mutable = {1, -64, 128, -191, 1024, 500};
        List<Stroke> strokes = new ArrayList<>();
        strokes.add(stroke(PEN, mutable));
        mutable[0] = 900;
        strokes.add(stroke(ARROW, 10, 12, 400, -80));
        strokes.add(stroke(MARKER, 320, -10));
        strokes.add(stroke(DOTS, 41, -20, 91, 40));
        strokes.add(stroke(NEON, 0, -MAX_Y, UNIT, MAX_Y));
        strokes.add(stroke(ERASE, 128, -3));
        Drawing drawing = new Drawing(MAX_SPACE, strokes);
        strokes.clear();
        HsfEngine.Selection selection = HsfEngine.INSTALLED.select(INSTANCE, drawing);
        String text = "  рисунок  🎨\n";
        String raw = selection.encode(text, 4096);
        assertTrue(raw.startsWith(HsfWire.PREFIX));
        HsfEngine.Frame<?> frame = HsfEngine.INSTALLED.decode(raw);
        assertEquals(text, frame.text);
        assertEquals("chat_drawing", frame.module.id);
        Drawing result = frame.drawing();
        assertEquals(MAX_SPACE, result.space);
        assertEquals(6, result.strokes.size());
        assertEquals(1, result.strokes.get(0).x(0));
        assertEquals(-191, result.strokes.get(0).y(1));
        assertEquals(500, result.strokes.get(0).y(2));
        assertThrows(UnsupportedOperationException.class, () -> result.strokes.clear());
        assertEquals(raw, HsfEngine.INSTALLED.select(INSTANCE, result).encode(text, 4096));
        assertNull(selection.encode(text, raw.length() - 1));
        assertNull(selection.encode("Я".repeat(1550), 4096));
    }

    @Test public void boundedChunksAndCanonicalRecords() throws Exception {
        int[] xy = new int[MAX_POINTS * 2];
        for (int i = 0; i < MAX_POINTS; i++) xy[2 * i] = i;
        Drawing drawing = new Drawing(SPACE, List.of(stroke(PEN, xy)));
        Map<String, Object> fields = INSTANCE.serialize(drawing);
        List<?> chunks = (List<?>) fields.get("ink");
        assertEquals(5, chunks.size());
        assertEquals(512, ((String) chunks.get(0)).length());
        assertEquals(MAX_POINTS, INSTANCE.validate(fields).strokes.get(0).size());
        String raw = HsfEngine.INSTALLED.select(INSTANCE, drawing).encode("", 4096);
        assertNotNull(HsfEngine.INSTALLED.decode(raw));
        fields.put("ink", List.of("A", "A"));
        assertNull(INSTANCE.validate(fields));
        fields.put("ink", List.of("A".repeat(513)));
        assertNull(INSTANCE.validate(fields));
        assertThrows(IllegalArgumentException.class, () -> HsfWire.encode("chat_drawing", fields, null, 4096));
        for (String invalid : List.of("", "AB==", "AA", "****", "AAAA")) {
            fields.put("ink", List.of(invalid));
            assertNull(HsfEngine.INSTALLED.decode(HsfWire.encode("chat_drawing", fields, null, 4096)));
        }
        // A 1,1 delta must use two bytes. Reject overlong absolute forms and trailing fragments.
        for (byte[] bytes : List.of(
                new byte[]{0, 6, 0, 0, 0, 0, 2, 0, 0, 0, 0, -128, 0, 1, 0, 1},
                new byte[]{0, 6, 0, 0, 0, 0, 2, 0, 0, 0, 0, 1, -128},
                new byte[]{0, 6, 0, 0, 0, 0, 1, 0, 0, 0, 0, 7},
                new byte[]{0, 6, 0, 0, 0, -1, -1, 0, 0, 0, 0},
                new byte[]{0, 6, 0, 0, 0, 0, 2, 0, 0, 0, 0, -128, 1, 0},
                new byte[]{0, 6, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0})) {
            fields.put("ink", List.of(Base64.getEncoder().encodeToString(bytes)));
            assertNull(INSTANCE.validate(fields));
        }
    }

    @Test public void rejectsBadSchemaToolGeometryAndBudgets() throws Exception {
        Map<String, Object> canonical = INSTANCE.serialize(new Drawing(0, List.of(stroke(PEN, 0, 0))));
        for (Map.Entry<String, ?> entry : Map.of("unknown", true, "ink", "data", "anchor", 7L, "space", "0").entrySet()) {
            Map<String, Object> fields = new LinkedHashMap<>(canonical);
            fields.put(entry.getKey(), entry.getValue());
            assertNull(HsfEngine.INSTALLED.decode(HsfWire.encode("chat_drawing", fields, null, 4096)));
        }
        for (long space : new long[]{-1, 1, 385, 769, Long.MAX_VALUE}) {
            canonical.put("space", space);
            assertNull(INSTANCE.validate(canonical));
        }
        for (Stroke bad : List.of(stroke(99, 0, 0), stroke(ERASE, 0, 0), stroke(ARROW, 0, 0),
                stroke(PEN, 0, 0, 0, 0), stroke(PEN, 0, MAX_Y + 1), stroke(PEN, UNIT + 1, 0),
                stroke(PEN, -1, 0), stroke(PEN, 1, 1, 1), stroke(DOTS, new int[2 * (MAX_POINTS + 1)]),
                stroke(NEON, 0, -MAX_Y, 0, MAX_Y, 0, -MAX_Y, 0, MAX_Y, 0, -MAX_Y, 1, 0),
                new Stroke(PEN, 1, 0, new int[]{0, 0}), new Stroke(MARKER, MAX_WIDTH + 1, 0, new int[]{0, 0}),
                new Stroke(PEN, 12, -1, new int[]{0, 0}))) {
            assertNull(HsfEngine.INSTALLED.select(INSTANCE, new Drawing(0, List.of(bad))));
        }
        assertFalse(valid(new Drawing(0, Collections.nCopies(MAX_STROKES + 1, stroke(PEN, 0, 0)))));
        assertFalse(valid(new Drawing(SPACE, List.of())));
    }

    @Test public void fixedAnchorUndoAndSimplificationNeverDropAnEndpoint() {
        DrawingSession edit = new DrawingSession();
        assertFalse(edit.begin(4, ERASE, 12, 0, 10, 20));
        assertTrue(edit.begin(4, NEON, 12, 0, 0, -80));
        for (int i = 1; i < 1000; i++) assertTrue(edit.add(i, -80));
        assertTrue(edit.add(1000, -260));
        assertTrue(edit.finish());
        Stroke simplified = edit.snapshot().strokes.get(0);
        assertEquals(3, simplified.size());
        assertEquals(1000, simplified.x(2));
        assertEquals(-260, simplified.y(2));
        assertFalse(edit.begin(8, PEN, 12, 0, 10, 20));
        assertFalse(edit.addSpace(8));
        assertTrue(edit.addSpace(4));
        assertTrue(edit.begin(4, ERASE, 12, 0x332211, 10, 20));
        assertTrue(edit.finish());
        assertEquals(0, edit.snapshot().strokes.get(1).rgb);
        assertTrue(edit.addSpace(4));
        assertFalse(edit.addSpace(4));
        assertEquals(MAX_SPACE, edit.space());
        edit.undo();
        assertEquals(SPACE, edit.space());
        assertEquals(2, edit.snapshot().strokes.size());
        edit.undo();
        assertEquals(1, edit.snapshot().strokes.size());
        edit.undo();
        assertEquals(0, edit.space());
        assertEquals(4, edit.anchor());
        assertTrue(edit.begin(4, ARROW, 12, 0, 10, 20));
        assertTrue(edit.add(60, 40));
        assertTrue(edit.add(80, 90));
        assertTrue(edit.finish());
        assertEquals(2, edit.snapshot().strokes.get(1).size());
        assertEquals(80, edit.snapshot().strokes.get(1).x(1));
        edit.undo();
        edit.undo();
        assertFalse(edit.canUndo());
        assertEquals(0, edit.anchor());
        assertFalse(edit.begin(3, PEN, 20, 0, Float.NaN, 0));
        assertFalse(edit.begin(3, PEN, 20, 0, 0, Float.POSITIVE_INFINITY));
        assertTrue(edit.begin(3, PEN, 20, 0, 0, 0));
        edit.cancelStroke();
        assertEquals(0, edit.anchor());
    }

    @Test public void spaceBeforeFirstStrokeRemainsProvisionalUntilTheFirstMark() {
        DrawingSession edit = new DrawingSession();
        assertTrue(edit.addSpace(20));
        assertTrue(edit.begin(13, PEN, 10, 0, 100, 100));
        edit.cancelStroke();
        assertEquals(20, edit.anchor());
        assertTrue(edit.begin(14, PEN, 10, 0, 100, 100));
        assertTrue(edit.finish());
        assertEquals(14, edit.anchor());
        assertEquals(SPACE, edit.space());
        assertFalse(edit.begin(20, PEN, 10, 0, 100, 100));
        edit.undo();
        assertEquals(20, edit.anchor());
        edit.undo();
        assertEquals(0, edit.anchor());
        assertEquals(0, edit.space());
    }
}
