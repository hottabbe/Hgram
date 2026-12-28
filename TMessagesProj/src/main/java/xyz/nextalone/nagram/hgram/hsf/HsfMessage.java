package xyz.nextalone.nagram.hgram.hsf;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.util.HashMap;

/** Per-MessageObject result, including negative results for marker-bearing messages. UI thread only. */
public final class HsfMessage {
    private final HsfEngine engine;
    private final String raw;
    private final int account, id, editDate;
    private final long dialog;
    final HsfEngine.Frame<?> frame;
    boolean feedCollapsed;

    public void setFeedCollapsed(boolean collapsed) {
        feedCollapsed = collapsed;
    }

    private HsfMessage(HsfEngine engine, int account, long dialog, TLRPC.Message message) {
        this.engine = engine;
        this.account = account;
        this.dialog = dialog;
        id = message.id;
        editDate = message.edit_date;
        raw = message.message;
        frame = engine.decode(raw);
    }

    public static boolean candidate(TLRPC.Message message) {
        return message != null && HsfWire.candidate(message.message);
    }

    public static HsfMessage resolve(HsfEngine engine, HsfMessage cached, int account, long dialog, TLRPC.Message message) {
        if (engine.modules.isEmpty() || !candidate(message) || !ordinary(message)) {
            return null;
        }
        if (cached != null && cached.engine == engine && cached.matches(account, dialog, message)) return cached;
        return new HsfMessage(engine, account, dialog, message);
    }

    public boolean valid() {
        return frame != null;
    }

    public boolean belongsTo(HsfEngine registry) {
        return engine == registry;
    }

    boolean canPlay() {
        return id > 0 && valid() && frame.module.hasDialogEffect;
    }

    public boolean isGift() {
        return valid() && frame.effect() == TextEffects.Effect.GIFT;
    }

    public String previewText() {
        if (!valid()) return null;
        if (isGift()) return LocaleController.getString(TextEffects.Effect.GIFT.label);
        if (frame.text != null && !frame.text.isEmpty()) return frame.text;
        TextEffects.Effect effect = frame.effect();
        return LocaleController.getString(effect == null ? frame.module.label : effect.label);
    }

    /** One per chat screen. A reloaded copy of the exact delivery stays open; edits and forwards
     * start closed. This never travels with the message or retains a cell or decoded draft. */
    public static final class Gifts {
        private final HashMap<Integer, Opened> opened = new HashMap<>();

        private static final class Opened {
            final int account, editDate;
            final long dialog;
            final String wire;

            Opened(HsfMessage source) {
                account = source.account;
                dialog = source.dialog;
                editDate = source.editDate;
                wire = source.raw;
            }
        }

        public boolean isOpen(HsfMessage source) {
            if (!source.isGift() || !source.canPlay()) return false;
            Opened saved = opened.get(source.id);
            return saved != null && saved.account == source.account && saved.dialog == source.dialog
                    && saved.editDate == source.editDate && saved.wire.equals(source.raw);
        }

        public boolean open(HsfMessage source) {
            if (!source.isGift() || !source.canPlay() || isOpen(source)) return false;
            opened.put(source.id, new Opened(source));
            return true;
        }

        public void clear() { opened.clear(); }
    }

    public boolean matches(int account, long dialog, TLRPC.Message message) {
        return message != null && this.account == account && this.dialog == dialog && id == message.id
                && editDate == message.edit_date && raw == message.message && ordinary(message);
    }

    private static boolean ordinary(TLRPC.Message m) {
        // The outbox binds the outgoing text before Telegram assigns its server ID.
        // The quick ACK can mark it sent while the ID is still negative. Keep playback off until delivery.
        boolean localSend = m.out && m.id < 0 && m.local_id == m.id
                && (m.send_state == MessageObject.MESSAGE_SEND_STATE_SENDING
                    || m.send_state == MessageObject.MESSAGE_SEND_STATE_SENT
                    || m.send_state == MessageObject.MESSAGE_SEND_STATE_SEND_ERROR);
        if (m.getClass() != TLRPC.TL_message.class || !localSend && (m.id <= 0 || m.send_state != MessageObject.MESSAGE_SEND_STATE_SENT)
                || m.action != null
                || m.media != null && !(m.media instanceof TLRPC.TL_messageMediaEmpty)
                || m.rich_message != null || m.reply_markup != null || m.grouped_id != 0 || m.from_scheduled
                || m.quick_reply_shortcut_id != 0 || m.quick_reply_shortcut != null || m.suggested_post != null
                || m.via_business_bot_id != 0 || m.via_bot_id != 0 || m.guestchat_via_from != null
                || m.ephemeralReceiverBotId != 0 || m.ephemeralAnchorMsgId != 0 || m.welcomeTemplateFirst
                || m.paid_message_stars != 0 || m.paid_suggested_post_stars || m.paid_suggested_post_ton
                || m.hide || m.effect != 0 || m.summarizedOpen
                || m.restriction_reason != null && !m.restriction_reason.isEmpty()) return false;
        // A regular forward changes attribution, not the body. Telegram may mark the fallback username.
        // No payload entities, hidden links, custom emoji, spoilers or formatting are accepted.
        if (m.entities == null || m.entities.isEmpty()) return true;
        if (m.entities.size() != 1) return false;
        TLRPC.MessageEntity entity = m.entities.get(0);
        return entity instanceof TLRPC.TL_messageEntityMention
                && entity.offset == HsfWire.FALLBACK.indexOf('@')
                && entity.length == HsfWire.FALLBACK.length() - entity.offset;
    }
}
