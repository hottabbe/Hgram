package xyz.nextalone.nagram.hgram.hsf;

import android.graphics.Canvas;
import android.util.SparseArray;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Cells.ChatMessageCell;

import java.util.List;
import java.util.function.Predicate;

import xyz.nextalone.nagram.hgram.HgramAntiPeek;

/** Owned by one ChatActivity/list. Only adapter data and currently attached cells are consulted.
 * The carrier need not be visible. No message loads, persisted view coordinates or synthetic rows. */
public final class ChatDrawingLayer {
    public interface Scope {
        boolean active(int account, long dialog, long thread);
    }

    private static final class Target {
        final MessageObject message;
        // Assigned from an attached, currently bound row in each draw pass. Never retain a cell.
        float bottom = Float.NaN;

        Target(MessageObject message) {
            this.message = message;
        }
    }

    private static final class Link {
        final MessageObject carrier;
        final HsfMessage frame;
        final int anchor;
        DrawingPainter painter;
        final int space;
        Target target;

        Link(MessageObject carrier, HsfMessage frame, int anchor, ChatDrawing.Drawing ink) {
            this.carrier = carrier;
            this.frame = frame;
            this.anchor = anchor;
            space = ink.space;
        }
    }

    final RecyclerView list;
    private final Scope scope;
    private final Predicate<MessageObject> hidden;
    private final SparseArray<Link> links = new SparseArray<>();
    private final SparseArray<Target> targets = new SparseArray<>();
    private int account;
    private long dialog, thread;
    private boolean forum, hadSpace, pendingLayout;
    private ChatDrawingEditor editor;
    private int viewportTop, viewportBottom;

    public ChatDrawingLayer(RecyclerView list, Scope scope, Predicate<MessageObject> hidden) {
        this.list = list;
        this.scope = scope;
        this.hidden = hidden;
    }

    boolean active() {
        return dialog != 0 && !HgramAntiPeek.isActive() && scope.active(account, dialog, thread);
    }

    static boolean inThread(MessageObject message, long thread, boolean forum) {
        TLRPC.MessageReplyHeader reply = message.messageOwner.reply_to;
        if (thread == 0) return !forum && (reply == null || !reply.forum_topic);
        if (message.getId() == thread) return true;
        if (forum && thread == 1) return reply == null || !reply.forum_topic || message.getReplyAnyMsgId() == 1;
        return reply != null && forum == reply.forum_topic && message.getReplyAnyMsgId() == thread;
    }

    private boolean sameChat(MessageObject message) {
        return message != null && message.messageOwner != null && message.currentAccount == account
                && message.getDialogId() == dialog && inThread(message, thread, forum);
    }

    static int replyAnchor(TLRPC.Message carrier) {
        // A forwarded label is fine; its original relationship is not portable. Also reject
        // quoted/foreign-peer replies, story replies, scheduled sends and failed outbox entries.
        if (carrier.fwd_from != null || (carrier.flags & TLRPC.MESSAGE_FLAG_FWD) != 0
                || !(carrier.reply_to instanceof TLRPC.TL_messageReplyHeader reply)
                || reply.reply_to_peer_id != null || reply.reply_from != null || reply.quote
                || carrier.send_state == MessageObject.MESSAGE_SEND_STATE_SEND_ERROR
                || reply.reply_to_msg_id <= 0 || carrier.id > 0 && reply.reply_to_msg_id >= carrier.id) return 0;
        return reply.reply_to_msg_id;
    }

    private static boolean available(MessageObject m) {
        if (m == null || !(m.messageOwner instanceof TLRPC.TL_message raw) || raw.id <= 0
                || raw.action != null || raw.hide || raw.send_state != MessageObject.MESSAGE_SEND_STATE_SENT
                || raw.grouped_id != 0 || raw.restriction_reason != null && !raw.restriction_reason.isEmpty()
                || m.isDateObject || m.localType != 0 || m.deleted || m.isHgramDeleted || m.isRestrictedMessage
                || m.preview || m.previewForward || m.isRepostPreview || m.sendPreview || m.isBotPendingDraft
                || m.scheduled || m.eventId != 0 || m.isSponsored() || m.isEphemeral() || m.isSensitive()
                || m.isSecretMedia() || raw.media != null && raw.media.ttl_seconds != 0 || m.isPaid()) return false;
        return true;
    }

    static boolean eligible(MessageObject m) {
        return available(m) && (!HsfMessage.candidate(m.messageOwner) || m.resolveHsf(HsfEngine.INSTALLED) == null);
    }

    /** Reconcile loaded pages and edits outside dispatchDraw. Reuse unchanged paths on row updates. */
    public void sync(int account, long dialog, long thread, boolean forum, List<MessageObject> rows) {
        this.account = account;
        this.dialog = dialog;
        this.thread = thread;
        this.forum = forum;
        boolean changed = links.size() != 0;
        targets.clear();
        SparseArray<Link> next = null;
        if (rows != null && active()) {
            for (int i = 0; i < rows.size(); i++) {
                MessageObject m = rows.get(i);
                if (m == null || !HsfMessage.candidate(m.messageOwner) || !sameChat(m)) continue;
                int id = replyAnchor(m.messageOwner);
                if (id == 0) continue;
                HsfMessage frame = m.resolveHsf(HsfEngine.INSTALLED);
                if (frame == null || frame.frame.drawing() == null
                        || frame.frame.drawing().threaded != (thread != 0) || hidden.test(m)) continue;
                Link link = links.get(m.getId());
                if (link == null || link.frame != frame || link.anchor != id) {
                    link = new Link(m, frame, id, frame.frame.drawing());
                }
                if (next == null) next = new SparseArray<>();
                next.put(m.getId(), link);
                targets.put(id, null);
            }
        }
        links.clear();
        boolean space = false;
        if (next != null) {
            for (int i = 0; i < rows.size(); i++) {
                MessageObject m = rows.get(i);
                if (m != null && m.messageOwner != null && targets.indexOfKey(m.getId()) >= 0
                        && sameChat(m) && eligible(m) && !hidden.test(m)) targets.put(m.getId(), new Target(m));
            }
            for (int i = 0; i < next.size(); i++) {
                Link link = next.valueAt(i);
                link.target = targets.get(link.anchor);
                if (link.target == null) continue;
                if (link.painter == null) link.painter = new DrawingPainter(link.frame.frame.drawing());
                links.append(next.keyAt(i), link);
                space |= link.space > 0;
            }
        }
        if (hadSpace || space || editor != null && editor.session.space() != 0) invalidateSpace();
        hadSpace = space;
        if (changed || links.size() != 0 || editor != null) list.invalidate();
    }

    public void widthChanged() {
        if (hadSpace || editor != null && editor.session.space() != 0) invalidateSpace();
        if (editor != null) editor.interruptStroke();
    }

    private final Runnable remeasure = this::remeasure;

    private void remeasure() {
        pendingLayout = false;
        if (list.isComputingLayout()) invalidateSpace();
        else list.invalidateItemDecorations();
    }

    void invalidateSpace() {
        if (pendingLayout) return;
        pendingLayout = true;
        list.post(remeasure);
    }

    void edit(ChatDrawingEditor next) {
        if (editor != null && editor.session.space() != 0) invalidateSpace();
        editor = next;
        list.invalidate();
    }

    private boolean current(Link link) {
        return link.carrier.isCurrentHsf(link.frame) && !link.frame.feedCollapsed
                && sameChat(link.carrier) && replyAnchor(link.carrier.messageOwner) == link.anchor
                && link.target.message.getId() == link.anchor && sameChat(link.target.message)
                && available(link.target.message);
    }

    public int spaceBelow(ChatMessageCell cell) {
        if ((!hadSpace && (editor == null || editor.session.space() == 0)) || !active()
                || !cell.allowsDrawingAnchor()) return 0;
        MessageObject target = cell.getMessageObject();
        if (!sameChat(target) || !available(target)) return 0;
        int units = editor != null && editor.session.anchor() == target.getId() ? editor.session.space() : 0;
        // Several drawings on the same row share one bounded gap.
        for (int i = 0; i < links.size(); i++) {
            Link link = links.valueAt(i);
            if (link.target.message == target && link.space > units && current(link)) units = link.space;
        }
        return Math.round((float) list.getMeasuredWidth() * units / ChatDrawing.UNIT);
    }

    private boolean attached(ChatMessageCell cell) {
        return cell.getVisibility() == View.VISIBLE && cell.getAlpha() > 0 && cell.getHeight() > 0
                && cell.allowsDrawingAnchor() && list.getChildAdapterPosition(cell) != RecyclerView.NO_POSITION;
    }

    /** Hit test in list coordinates. Prefer the closest bounds, then center, then lower server ID. */
    ChatMessageCell nearest(float y) {
        if (!active()) return null;
        ChatMessageCell best = null;
        float distance = Float.MAX_VALUE, center = Float.MAX_VALUE;
        for (int i = 0; i < list.getChildCount(); i++) {
            if (!(list.getChildAt(i) instanceof ChatMessageCell cell) || !attached(cell)) continue;
            float top = cell.getY(), bottom = top + cell.getHeight() + spaceBelow(cell);
            if (top >= viewportBottom || bottom <= viewportTop) continue;
            MessageObject m = cell.getMessageObject();
            if (!sameChat(m) || !eligible(m) || hidden.test(m)) continue;
            float d = Math.max(0, Math.max(top - y, y - bottom)), c = Math.abs((top + bottom) / 2 - y);
            if (d < distance || d == distance && (c < center || c == center && m.getId() < best.getMessageObject().getId())) {
                best = cell;
                distance = d;
                center = c;
            }
        }
        return best;
    }

    private ChatMessageCell cellFor(int id) {
        for (int i = 0; i < list.getChildCount(); i++) {
            if (list.getChildAt(i) instanceof ChatMessageCell cell && cell.getMessageObject() != null
                    && cell.getMessageObject().getId() == id && attached(cell) && sameChat(cell.getMessageObject())) return cell;
        }
        return null;
    }

    ChatMessageCell editorTarget(int id) {
        ChatMessageCell cell = active() ? cellFor(id) : null;
        if (cell == null || !eligible(cell.getMessageObject()) || hidden.test(cell.getMessageObject())) return null;
        return cell;
    }

    boolean contains(float x, float y) {
        return x >= 0 && x <= list.getWidth() && y >= viewportTop && y < viewportBottom;
    }

    public void draw(Canvas canvas, int top, int bottom) {
        viewportTop = top;
        viewportBottom = bottom;
        if (links.size() == 0 && editor == null || !active() || top >= bottom) return;
        for (int i = 0; i < targets.size(); i++) {
            Target target = targets.valueAt(i);
            if (target != null) target.bottom = Float.NaN;
        }
        for (int i = 0; i < list.getChildCount(); i++) {
            if (!(list.getChildAt(i) instanceof ChatMessageCell cell) || cell.getMessageObject() == null) continue;
            Target target = targets.get(cell.getMessageObject().getId());
            if (target == null || cell.getMessageObject() != target.message) continue;
            if (attached(cell)) target.bottom = cell.getY() + cell.getHeight();
            // A feed filter can collapse during cell drawing, after decoration insets were cached.
            if (hadSpace && list.getItemDecorationCount() > 0 && list.getLayoutManager() != null
                    && list.getLayoutManager().getBottomDecorationHeight(cell) != spaceBelow(cell)) invalidateSpace();
        }
        // SparseArray keys are ordered. Paint delivered IDs oldest first, then local outbox IDs.
        int firstServer = 0;
        while (firstServer < links.size() && links.keyAt(firstServer) < 0) firstServer++;
        for (int i = firstServer; i < links.size(); i++) drawLink(canvas, links.valueAt(i));
        for (int i = firstServer - 1; i >= 0; i--) drawLink(canvas, links.valueAt(i));
        if (editor != null && editor.session.anchor() != 0) {
            ChatMessageCell cell = cellFor(editor.session.anchor());
            if (cell != null && available(cell.getMessageObject())) {
                editor.painter.draw(canvas, 0, cell.getY() + cell.getHeight(), list.getWidth(), top, bottom);
            }
        }
    }

    private void drawLink(Canvas canvas, Link link) {
        if (!Float.isNaN(link.target.bottom) && current(link)) {
            link.painter.draw(canvas, 0, link.target.bottom, list.getWidth(), viewportTop, viewportBottom);
        }
    }
}
