package xyz.nextalone.nagram.hgram.hsf;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.SendMessagesHelper.SendMessageParams;

import java.util.function.Predicate;

/** One local, in-memory picker session, scoped to a single composer and destination. */
public final class HsfDraft {
    private final int account;
    private final long dialog, thread;
    private HsfEngine.Selection selection;
    private boolean closed, dispatching;

    public HsfDraft(int account, long dialog, long thread) {
        this.account = account;
        this.dialog = dialog;
        this.thread = thread;
    }

    public boolean matches(int account, long dialog, long thread) {
        return !closed && this.account == account && this.dialog == dialog && this.thread == thread;
    }

    public boolean attach(HsfEngine.Selection choice) {
        if (closed || selection != null || choice == null) return false;
        selection = choice;
        return true;
    }

    public boolean pending() {
        return selection != null;
    }

    /** A rejected drawing remains editable. Each explicit retry snapshots the current strokes. */
    public boolean setDrawing(ChatDrawing.Drawing drawing) {
        if (closed || dispatching || drawing == null || selection != null && selection.module != ChatDrawing.INSTANCE) return false;
        HsfEngine.Selection next = HsfEngine.INSTALLED.select(ChatDrawing.INSTANCE,
                new ChatDrawing.Drawing(thread != 0, drawing.space, drawing.strokes));
        if (next == null) return false;
        selection = next;
        return true;
    }

    public void cancel() {
        selection = null;
        closed = true;
    }

    public enum Result { SENT, TOO_LONG, REJECTED }

    public Result send(int account, long dialog, long thread, MessageObject root, CharSequence text, int limit,
                       Predicate<SendMessageParams> enqueue) {
        return send(account, dialog, thread, root, null, text, limit, enqueue);
    }

    public Result send(int account, long dialog, long thread, MessageObject root, MessageObject anchor,
                       CharSequence text, int limit, Predicate<SendMessageParams> enqueue) {
        if (root == null ? thread != 0 : root.currentAccount != account || root.getDialogId() != dialog
                || root.getId() <= 0 || root.getId() != thread || root.isEphemeral()) return Result.REJECTED;
        if (selection == null || (selection.module == ChatDrawing.INSTANCE) != (anchor != null)) return Result.REJECTED;
        if (anchor != null && (anchor.currentAccount != account || anchor.getDialogId() != dialog
                || !ChatDrawingLayer.eligible(anchor)
                || !ChatDrawingLayer.inThread(anchor, thread, root != null && root.isTopicMainMessage))) return Result.REJECTED;
        return commit(account, dialog, thread, text, limit, raw -> {
            // Telegram builds the actual thread header from replyToMsg, even without a user reply.
            SendMessageParams params = SendMessageParams.of(raw, dialog, anchor == null ? root : anchor, root,
                    null, false, null, null, null, true, 0, 0, null, false);
            params.requireFree = true;
            params.canUsePangu = false;
            params.canSendGames = false;
            return enqueue.test(params);
        });
    }

    Result commit(int account, long dialog, long thread, CharSequence text, int limit, Predicate<String> enqueue) {
        if (!matches(account, dialog, thread) || selection == null || dispatching) return Result.REJECTED;
        if (text.length() > HsfWire.MAX_TEXT) return Result.TOO_LONG;
        String raw = selection.encode(text.toString(), limit);
        if (raw == null || raw.length() > limit) return Result.TOO_LONG;
        dispatching = true;
        try {
            if (!enqueue.test(raw)) return Result.REJECTED;
            cancel();
            return Result.SENT;
        } finally {
            dispatching = false;
        }
    }
}
