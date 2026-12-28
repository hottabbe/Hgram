package xyz.nextalone.nagram.hgram.hsf;

import android.content.Context;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public class HsfEngineTest {
    private static final String FALLBACK = "Please install latest Hgram to view this feature from @hgram_updates";
    private static final String PREFIX = FALLBACK + "\nHSF:";
    private static final String JSON = "{\"hsf_ver\":1,\"fallback\":\"" + FALLBACK
            + "\",\"module\":\"test_1\",\"fields\":{\"level\":2}}";
    private final TestModule module = new TestModule();
    private final HsfEngine engine = new HsfEngine(module);

    static class TestModule extends HsfModule.Attachment<Long> {
        int validations, edits, inline, overlay, dialog;
        TestModule() { this(1); }
        TestModule(int label) { super("test_1", label, true); }

        @Override public AlertDialog edit(Context context, Theme.ResourcesProvider theme, CharSequence draft, Consumer<Long> accept) {
            edits++;
            accept.accept(2L);
            return null;
        }

        @Override protected Long validate(Map<String, Object> fields) {
            validations++;
            Object level = fields.get("level");
            return level instanceof Long n && n >= 1 && n <= 3 ? n : null;
        }

        @Override protected Map<String, Object> serialize(Long level) {
            return Collections.singletonMap("level", level);
        }

        @Override protected Painter inline(Long level) {
            assertEquals(Long.valueOf(2), level);
            inline++;
            return (canvas, w, h, p) -> {};
        }

        @Override protected Painter messageOverlay(Long level) {
            assertEquals(Long.valueOf(2), level);
            overlay++;
            return (canvas, w, h, p) -> {};
        }

        @Override protected Painter dialogOverlay(Long level) {
            assertEquals(Long.valueOf(2), level);
            dialog++;
            return (canvas, w, h, p) -> {};
        }
    }

    private static String wire(String json) {
        return PREFIX + Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static TLRPC.TL_message message(String text) {
        TLRPC.TL_message m = new TLRPC.TL_message();
        m.id = 12;
        m.message = text;
        return m;
    }

    private HsfMessage bind(HsfMessage previous, TLRPC.Message m) {
        return HsfMessage.resolve(engine, previous, 0, 7, m);
    }

    @Test public void exactWireAndUnicodeIncludingWhitespaceRoundTrip() {
        HsfEngine.Selection selection = engine.select(module, 2L);
        assertEquals(wire(JSON), selection.encode(null, 4096));
        assertNull(engine.decode(wire(JSON)).text);
        for (String text : List.of("", "   ", " こんにちは 👩🏽‍🚀\nПривет!\r\n\"\\\u0000 ", "HSF:AA==")) {
            String sent = selection.encode(text, 4096);
            assertTrue(sent.startsWith(PREFIX));
            assertEquals(2, sent.split("\n", -1).length);
            assertEquals(0, (sent.length() - PREFIX.length()) % 4);
            assertEquals(text, engine.decode(sent).text);
            assertSame(module, engine.decode(sent).module);
        }
        assertEquals(0, module.edits + module.inline + module.overlay + module.dialog);
    }

    @Test public void onlyInstalledDescriptorsCanBePickedOrDispatched() {
        assertEquals(List.of(ChatDrawing.INSTANCE, TextEffects.INSTANCE), HsfEngine.INSTALLED.modules);
        assertNull(new HsfEngine().decode(wire(JSON)));
        assertNull(HsfEngine.INSTALLED.decode(wire(JSON)));
        assertNull(HsfEngine.INSTALLED.select(module, 2L));
        assertNull(engine.select(new TestModule(), 2L));
        assertNull(engine.select(module, 4L));
        assertThrows(UnsupportedOperationException.class, () -> engine.modules.clear());
        assertThrows(IllegalArgumentException.class, () -> new HsfEngine(module, new TestModule()));
        for (String id : List.of("", "Test", "1a", "a.b", "a/b", "é", "a".repeat(33))) {
            assertFalse(HsfWire.validId(id));
        }
    }

    @Test public void strictFramingPaddingAndUtf8BeforeValidation() {
        String valid = wire(JSON);
        String padded = wire(JSON + " ".repeat((4 - JSON.length() % 3) % 3));
        assertTrue(padded.endsWith("=="));
        int index = padded.length() - 3;
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        char changed = alphabet.charAt(alphabet.indexOf(padded.charAt(index)) + 1);
        String padBits = padded.substring(0, index) + changed + "==";
        assertArrayEquals(Base64.getDecoder().decode(padded.substring(PREFIX.length())),
                Base64.getDecoder().decode(padBits.substring(PREFIX.length())));
        byte[] badUtf = (JSON.substring(0, JSON.length() - 1) + ",\"text\":\"X\"}").getBytes(StandardCharsets.UTF_8);
        badUtf[badUtf.length - 3] = (byte) 0xff;
        assertNull(engine.decode(null));
        for (String bad : List.of("", JSON, "HSF:" + valid.substring(PREFIX.length()), valid.substring(PREFIX.length()),
                " " + valid, valid.replace("\n", "\r\n"), valid.replace("\n", "\n\n"), valid + "\n", valid + " ",
                valid.replace("HSF:", "HSF:HSF:"), valid.replace("HSF:", "hsf:"), valid + "\u200b",
                PREFIX, PREFIX + "A", PREFIX + "----", PREFIX + "????", PREFIX + "AA=A", padBits,
                padded.substring(0, padded.length() - 2), padded + "====", padded.replace("HSF:", "HSF:    "),
                PREFIX + Base64.getEncoder().encodeToString(badUtf), PREFIX + "A".repeat(4004),
                PREFIX + "A".repeat(100_000))) {
            assertNull(engine.decode(bad));
        }
        assertEquals(0, module.validations);
    }

    @Test public void malformedAndUnsupportedEnvelopesNeverReachModule() {
        for (String bad : List.of("[]", "true", "\ufeff" + JSON, JSON + "{}", JSON + "//comment", "/*x*/" + JSON,
                JSON.replace("\"fields\"", "fields"), JSON.replace('"', '\''), JSON.replace("1,", "1,,"),
                JSON.replace("1,", "1,\"hsf_ver\":1,"), JSON.replace("1,", "1,\"hsf_\\u0076er\":1,"),
                JSON.replace("1,", "1,\"other\":true,"), JSON.replace("\"level\":2", "\"level\":2,\"level\":2"),
                JSON.replace("1,", "2,"), JSON.replace("1,", "1e0,"), JSON.replace("1,", "1.0,"),
                JSON.replace("1,", "\"1\","), JSON.replace("1,", "true,"), JSON.replace("1,", "01,"),
                JSON.replace("\"hsf_ver\":1,", ""), JSON.replace(FALLBACK, "https://invalid.example"),
                JSON.replace("\"fallback\":\"" + FALLBACK + "\",", ""), JSON.replace("test_1", "unknown"),
                JSON.replace("\"test_1\"", "3"), JSON.replace("\"fields\":", "\"text\":true,\"fields\":"),
                JSON.replace("\"fields\":", "\"text\":null,\"fields\":"), JSON.replace("\"fields\":", "\"text\":\"\\ud800\",\"fields\":"),
                JSON.replace("\"fields\":", "\"text\":\"x\ny\",\"fields\":"), JSON.replace("\"fields\":", "\"text\":\"\\x00\",\"fields\":"),
                JSON.replace(",\"fields\":{\"level\":2}", ""), JSON.replace("{\"level\":2}", "null"),
                JSON.replace("{\"level\":2}", "[]"), JSON.replace("{\"level\":2}", "\"{}\""))) {
            assertNull(bad, engine.decode(wire(bad)));
        }
        assertEquals(0, module.validations);
    }

    @Test public void depthNodeAndStringLimitsAlsoApplyToLocalFields() throws Exception {
        for (String value : List.of("[".repeat(500) + "0" + "]".repeat(500),
                "[" + "1,".repeat(128) + "1]", "\"" + "a".repeat(513) + "\"",
                "{\"" + "k".repeat(65) + "\":1}", "99999999999999999999", "2.0", "null", "NaN")) {
            assertNull(engine.decode(wire(JSON.replace("\"level\":2", "\"level\":" + value))));
        }
        assertEquals(0, module.validations);
        List<Object> cyclic = new ArrayList<>();
        cyclic.add(cyclic);
        assertThrows(IllegalArgumentException.class, () -> HsfWire.snapshot(Map.of("a", cyclic)));
        Map<String, Object> fields = HsfWire.snapshot(Map.of("x", List.of(Map.of("k", true), "ok", 1L)));
        assertThrows(UnsupportedOperationException.class, fields::clear);
        List<?> nested = (List<?>) fields.get("x");
        assertThrows(UnsupportedOperationException.class, nested::clear);
        assertThrows(UnsupportedOperationException.class, ((Map<?, ?>) nested.get(0))::clear);
        assertNull(engine.select(module, 2L).encode("\udfff", 4096));
    }

    @Test public void invalidFieldsDoNotDispatchEvenIfValidatorIgnoresExtras() {
        HsfPlayback playback = new HsfPlayback();
        for (String fields : List.of("{}", "{\"level\":false}", "{\"level\":\"2\"}", "{\"level\":0}",
                "{\"level\":4}", "{\"level\":2,\"command\":\"anything\"}")) {
            TLRPC.TL_message m = message(wire(JSON.replace("{\"level\":2}", fields)));
            String original = m.message;
            HsfMessage cached = bind(null, m);
            assertFalse(cached.valid());
            assertSame(cached, bind(cached, m));
            assertFalse(playback.start(cached, () -> true, 0));
            assertSame(original, m.message);
        }
        assertEquals(0, module.edits + module.inline + module.overlay + module.dialog);
    }

    @Test public void captionsSpecialKindsAndHiddenEntitiesStayOrdinary() {
        TLRPC.TL_message m = message(wire(JSON));
        String original = m.message;
        m.media = new TLRPC.TL_messageMediaPhoto();
        assertNull(bind(null, m));
        m.media = new TLRPC.TL_messageMediaWebPage();
        assertNull(bind(null, m));
        m.media = null;
        m.from_scheduled = true;
        assertNull(bind(null, m));
        m.from_scheduled = false;
        m.via_business_bot_id = 1;
        assertNull(bind(null, m));
        m.via_business_bot_id = 0;
        m.paid_message_stars = 1;
        assertNull(bind(null, m));
        m.paid_message_stars = 0;
        m.guestchat_via_from = new TLRPC.TL_peerUser();
        assertNull(bind(null, m));
        m.guestchat_via_from = null;
        m.quick_reply_shortcut_id = 2;
        assertNull(bind(null, m));
        m.quick_reply_shortcut_id = 0;
        m.entities.add(new TLRPC.TL_messageEntityTextUrl());
        assertNull(bind(null, m));
        m.entities.clear();
        TLRPC.TL_messageEntityMention mention = new TLRPC.TL_messageEntityMention();
        m.entities.add(mention);
        assertNull(bind(null, m));
        TLRPC.Message secret = new TLRPC.TL_message_secret();
        secret.id = 7;
        secret.message = original;
        assertNull(bind(null, secret));
        assertEquals(0, module.validations);
        mention.offset = FALLBACK.indexOf('@');
        mention.length = FALLBACK.length() - mention.offset;
        assertTrue(bind(null, m).valid());
        m.fwd_from = new TLRPC.TL_messageFwdHeader();
        assertTrue(bind(null, m).valid());
        assertSame(original, m.message);
    }

    @Test public void editAndRebindUseTheCurrentOwnerAcrossPostsAndHistory() {
        TLRPC.TL_message m = message(wire(JSON));
        m.post = true;
        HsfMessage first = bind(null, m);
        assertSame(first, bind(first, m));
        assertEquals(1, module.validations);
        assertFalse(first.matches(1, 7, m));
        assertFalse(first.matches(0, 8, m));
        assertTrue(bind(null, message(m.message)).valid());
        m.message = wire(JSON.replace("test_1", "future"));
        assertFalse(first.matches(0, 7, m));
        HsfMessage unknown = bind(first, m);
        assertFalse(unknown.valid());
        assertSame(unknown, bind(unknown, m));
        m.message = "plain";
        assertNull(bind(unknown, m));
        m.message = wire(JSON);
        HsfMessage edited = bind(unknown, m);
        assertTrue(edited.valid());
        assertNotSame(first, edited);
        m.edit_date++;
        assertFalse(edited.matches(0, 7, m));
        HsfMessage revalidated = bind(edited, m);
        assertNotSame(edited, revalidated);
        m.media = new TLRPC.TL_messageMediaDocument();
        assertFalse(revalidated.matches(0, 7, m));
        assertNull(bind(revalidated, m));
        assertEquals(4, module.validations);
        assertEquals(0, module.dialog);
    }

    @Test public void hooksReceiveTypedValueAndChatPlaybackRequiresVisibleAction() {
        TLRPC.TL_message m = message(wire(JSON));
        HsfMessage source = bind(null, m);
        assertNotNull(source.frame.inline());
        assertNotNull(source.frame.messageOverlay());
        assertEquals(1, module.inline);
        assertEquals(1, module.overlay);
        HsfPlayback playback = new HsfPlayback();
        AtomicBoolean shown = new AtomicBoolean(false);
        assertFalse(playback.start(source, shown::get, 1));
        assertEquals(0, module.dialog);
        shown.set(true);
        assertTrue(playback.start(source, shown::get, 2));
        assertSame(playback.current(3), playback.current(4));
        assertSame(source, bind(source, m));
        assertEquals(1, module.dialog);
        shown.set(false);
        assertNull(playback.current(5));
        shown.set(true);
        assertNull(playback.current(6));
        assertTrue(playback.start(source, shown::get, 7));
        assertNull(playback.current(7 + HsfPlayback.DURATION_MS));
        assertTrue(playback.start(source, () -> source.matches(0, 7, m), 4000));
        m.message = "edited";
        assertNull(playback.current(4001));
        assertEquals(3, module.dialog);
        assertEquals(0, module.edits);
    }

    @Test public void composerOnlyCommitsOnceAfterAcceptanceAndNeverSplits() {
        HsfDraft draft = new HsfDraft(0, 7, 42);
        String text = "  draft 👋\n";
        List<String> sent = new ArrayList<>();
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 7, 42, wire(JSON), 4096, sent::add));
        module.edit(null, null, text, value -> assertTrue(draft.attach(engine.select(module, value))));
        assertEquals(1, module.edits);
        assertTrue(draft.pending());
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(1, 7, 42, text, 4096, sent::add));
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 8, 42, text, 4096, sent::add));
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 7, 0, text, 4096, sent::add));
        int exact = engine.select(module, 2L).encode(text, 4096).length();
        assertEquals(HsfDraft.Result.TOO_LONG, draft.commit(0, 7, 42, text, exact - 1, sent::add));
        assertEquals(HsfDraft.Result.TOO_LONG, draft.commit(0, 7, 42, "🙂".repeat(1000), 8192, sent::add));
        assertEquals(HsfDraft.Result.TOO_LONG, draft.commit(0, 7, 42, "a".repeat(10_000), 8192, sent::add));
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 7, 42, text, exact, raw -> false));
        assertTrue(draft.pending());
        assertTrue(sent.isEmpty());
        assertEquals(HsfDraft.Result.SENT, draft.commit(0, 7, 42, text, exact, raw -> {
            assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 7, 42, text, exact, sent::add));
            return sent.add(raw);
        }));
        assertFalse(draft.pending());
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 7, 42, text, exact, sent::add));
        assertEquals(1, sent.size());
        assertEquals(text, engine.decode(sent.get(0)).text);
    }

    @Test public void cancellationRejectsLateEditorResultAndEmptyDraftIsValid() {
        HsfDraft draft = new HsfDraft(0, 7, 0);
        HsfEngine.Selection selection = engine.select(module, 2L);
        assertTrue(draft.attach(selection));
        draft.cancel();
        assertFalse(draft.attach(selection));
        assertFalse(draft.pending());
        List<String> sent = new ArrayList<>();
        assertEquals(HsfDraft.Result.REJECTED, draft.commit(0, 7, 0, "", 4096, sent::add));
        HsfDraft next = new HsfDraft(0, 7, 0);
        assertTrue(next.attach(selection));
        assertEquals(HsfDraft.Result.SENT, next.commit(0, 7, 0, "", 4096, sent::add));
        assertEquals("", engine.decode(sent.get(0)).text);
    }
}
