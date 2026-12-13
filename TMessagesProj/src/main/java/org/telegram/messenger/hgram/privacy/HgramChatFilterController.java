package org.telegram.messenger.hgram.privacy;

import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import xyz.nextalone.nagram.NaConfig;
import tw.nekomimi.nekogram.helpers.AyuFilter;

/**
 * Chat-side bridge for the existing NekoX/Nagram regex filters.
 *
 * <p>The original {@link AyuFilter} rule store and editor remain the single source of truth: the
 * same rules still drive the dialog list, downloads and chat filtering. This class only adds the
 * new presentation used by the Hgram privacy screen: a tappable collapsed stub or a zero-height
 * row, with per-message reveal state.</p>
 *
 * <p>Text extraction and message identity snapshots happen on the UI thread. Rule matching runs
 * on one daemon worker with a bounded latest-request map; a request is coalesced by
 * (account, dialog, message/group) and evaluated against the current
 * {@link AyuFilter#getRevision()}; stale results are discarded. Decisions carry the rule revision
 * and a cheap text identity, so edits/caption changes automatically invalidate them.</p>
 */
public final class HgramChatFilterController {

    private static final HgramChatFilterController INSTANCE = new HgramChatFilterController();

    public enum DisplayMode {
        /** Replace a filtered message with a tappable collapsed stub. */
        COLLAPSE,
        /** Keep the row, but make it zero-height. */
        HIDE
    }

    public interface UiListener {
        /** Rule set or enabled flag changed: rebind visible rows without a full reload. */
        void onFilterRulesChanged();

        /** Decisions for these message ids in this account/dialog are now cached. */
        void onFilterDecisionsChanged(int account, long dialogId, Set<Integer> messageIds);

        /** Only the collapse/hide presentation changed. */
        void onFilterDisplayModeChanged();
    }

    private static final String PREFERENCES = "hgram_chat_filter";
    private static final String KEY_DISPLAY_MODE = "display_mode";
    private static final int MAX_PENDING_REQUESTS = 512;
    private static final int MAX_BATCH = 96;
    private static final int MAX_BATCHES_PER_DRAIN = 8;
    private static final int MAX_DECISIONS = 4096;
    private static final int MAX_REVEALED = 4096;
    private static final int MAX_TEXT_CHARS = 16 * 1024;

    private final Object stateLock = new Object();
    private final LinkedHashMap<RequestKey, Request> pending =
            new LinkedHashMap<>(16, 0.75f, true);
    private final ConcurrentHashMap<MessageKey, Decision> decisions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<GroupKey, Decision> groupDecisions = new ConcurrentHashMap<>();
    private final Set<MessageKey> revealedMessages =
            Collections.synchronizedSet(new HashSet<MessageKey>());
    private final Set<GroupKey> revealedGroups =
            Collections.synchronizedSet(new HashSet<GroupKey>());
    private final CopyOnWriteArrayList<UiListener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "HgramChatFilter");
        thread.setDaemon(true);
        return thread;
    });
    private final Runnable drainRunnable = this::drain;

    private volatile boolean workerScheduled;
    private volatile boolean loaded;
    private volatile boolean warmUpScheduled;
    private volatile boolean enabled;
    private volatile boolean inChatsEnabled = true;
    private volatile int lastRevision = -1;
    private volatile DisplayMode displayMode = DisplayMode.COLLAPSE;
    private volatile boolean displayModeExplicit;

    private HgramChatFilterController() {
    }

    /** Process-wide controller used by ChatActivity and the settings screen. */
    public static HgramChatFilterController getInstance() {
        return INSTANCE;
    }

    /** Registers a UI listener; callbacks always arrive on the main thread. */
    public void addUiListener(UiListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    /** Removes a UI listener; safe to call more than once. */
    public void removeUiListener(UiListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    /** Current global presentation mode. */
    public DisplayMode getDisplayMode() {
        return displayMode;
    }

    /**
     * Persists the global presentation mode in the helper preferences and notifies open chats.
     *
     * @param mode {@link DisplayMode#COLLAPSE} for a tappable stub, {@link DisplayMode#HIDE} for a
     *             zero-height row; {@code null} is treated as collapse.
     */
    public void setDisplayMode(DisplayMode mode) {
        final DisplayMode next = mode == null ? DisplayMode.COLLAPSE : mode;
        if (displayMode == next && displayModeExplicit) {
            return;
        }
        displayMode = next;
        displayModeExplicit = true;
        try {
            worker.execute(() -> {
                try {
                    if (ApplicationLoader.applicationContext != null) {
                        ApplicationLoader.applicationContext
                                .getSharedPreferences(PREFERENCES,
                                        android.content.Context.MODE_PRIVATE)
                                .edit().putString(KEY_DISPLAY_MODE, next.name()).apply();
                    }
                } catch (Throwable ignored) {
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
        postDisplayModeChanged();
    }

    /** Starts the one-time rule-cache warm-up without touching the UI thread. */
    public void warmUpAsync() {
        synchronized (stateLock) {
            if (loaded || warmUpScheduled) {
                return;
            }
            warmUpScheduled = true;
        }
        try {
            worker.execute(() -> {
                try {
                    AyuFilter.rebuildCache();
                } catch (Throwable ignored) {
                }
                synchronized (stateLock) {
                    loaded = true;
                    warmUpScheduled = false;
                    enabled = NaConfig.INSTANCE.getRegexFiltersEnabled().Bool();
                    inChatsEnabled = NaConfig.INSTANCE.getRegexFiltersEnableInChats().Bool();
                    lastRevision = AyuFilter.getRevision();
                    readDisplayMode();
                    clearCachedStateLocked();
                }
                postRulesChanged();
            });
        } catch (RejectedExecutionException ignored) {
            synchronized (stateLock) {
                warmUpScheduled = false;
            }
        }
    }

    /**
     * Cached decision used by the adapter. A missing/stale entry schedules background work and
     * returns {@code false} (fail open).
     *
     * @param allowFolder    pass {@code true} for the ordinary folder; archived callers pass
     *                       {@code true} only when filtering archived content is intentional
     * @param allowChatMode  pass {@code true} only for the normal chat mode
     * @return {@code true} only when a current cached decision says the message is filtered
     */
    public boolean shouldFilter(MessageObject message, MessageObject.GroupedMessages group,
                                long dialogId, boolean allowFolder, boolean allowChatMode) {
        try {
            return shouldFilterInternal(message, group, dialogId, allowFolder, allowChatMode);
        } catch (RuntimeException ignored) {
            // A filter cache problem must never break chat rendering.
            return false;
        }
    }

    private boolean shouldFilterInternal(MessageObject message, MessageObject.GroupedMessages group,
                                         long dialogId, boolean allowFolder,
                                         boolean allowChatMode) {
        refreshIfNeeded();
        if (!loaded || !enabled || !allowFolder || !allowChatMode
                || !chatScopeAllows(message, dialogId)
                || !AyuFilter.hasEnabledRules(dialogId)) {
            return false;
        }
        if (!isEligible(message, group, dialogId) || isRevealed(dialogId, message, group)) {
            return false;
        }

        final int account = message.currentAccount;
        final int revision = AyuFilter.getRevision();
        final long identity = identity(message, group);
        final Decision decision = findDecision(account, dialogId, message, group);
        if (decision != null && decision.revision == revision && decision.identity == identity) {
            return decision.filtered;
        }
        // Extract text and ids on the UI thread; the worker only sees immutable snapshots. This
        // avoids racing MessageObject/GroupedMessages layout state from a background thread.
        enqueue(new Request(account, dialogId, group != null ? group.groupId : 0, message.getId(),
                messageIds(message, group), extractText(message, group), revision, identity));
        return false;
    }

    /**
     * Cached-only variant. Contains no enqueue and is safe for short-merge/selection scans.
     *
     * @return {@code true} only for a fresh cached filtered decision
     */
    public boolean isFilteredCached(MessageObject message, MessageObject.GroupedMessages group,
                                    long dialogId, boolean allowFolder, boolean allowChatMode) {
        try {
            return isFilteredCachedInternal(message, group, dialogId, allowFolder, allowChatMode);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private boolean isFilteredCachedInternal(MessageObject message,
                                             MessageObject.GroupedMessages group,
                                             long dialogId, boolean allowFolder,
                                             boolean allowChatMode) {
        refreshIfNeeded();
        if (!loaded || !enabled || !allowFolder || !allowChatMode
                || !chatScopeAllows(message, dialogId)
                || !AyuFilter.hasEnabledRules(dialogId)) {
            return false;
        }
        if (!isEligible(message, group, dialogId) || isRevealed(dialogId, message, group)) {
            return false;
        }
        final Decision decision = findDecision(message.currentAccount, dialogId, message, group);
        return decision != null
                && decision.revision == AyuFilter.getRevision()
                && decision.identity == identity(message, group)
                && decision.filtered;
    }

    /** Called by ChatActivity.onResume; picks up settings changes made while the chat was paused. */
    public void onChatResumed() {
        try {
            refreshIfNeeded();
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Reveals one filtered row, or the whole album when {@code group} is non-null. State is kept
     * per account/dialog until the rule set changes or the process exits.
     */
    public void reveal(long dialogId, MessageObject message, MessageObject.GroupedMessages group) {
        try {
            revealInternal(dialogId, message, group);
        } catch (RuntimeException ignored) {
        }
    }

    private void revealInternal(long dialogId, MessageObject message,
                                MessageObject.GroupedMessages group) {
        if (message == null) {
            return;
        }
        final int account = message.currentAccount;
        if (group != null && group.groupId != 0) {
            final GroupKey groupKey = new GroupKey(account, dialogId, group.groupId);
            revealedGroups.add(groupKey);
            groupDecisions.remove(groupKey);
            if (group.messages != null) {
                for (MessageObject member : group.messages) {
                    if (member != null) {
                        decisions.remove(new MessageKey(account, dialogId, member.getId()));
                    }
                }
            }
            trimRevealed();
            removePending(account, dialogId, group.groupId, 0);
            final Set<Integer> groupIds = idsForGroup(group);
            if (groupIds.isEmpty()) {
                groupIds.add(message.getId());
            }
            postDecisions(account, dialogId, groupIds);
        } else {
            final MessageKey key = new MessageKey(account, dialogId, message.getId());
            revealedMessages.add(key);
            decisions.remove(key);
            trimRevealed();
            removePending(account, dialogId, 0, message.getId());
            postDecisions(account, dialogId, Collections.singleton(message.getId()));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Configuration/loading
    // ---------------------------------------------------------------------------------------------

    private void refreshIfNeeded() {
        if (!loaded) {
            warmUpAsync();
        }
        final boolean configEnabled = NaConfig.INSTANCE.getRegexFiltersEnabled().Bool();
        final boolean configInChats = NaConfig.INSTANCE.getRegexFiltersEnableInChats().Bool();
        final int revision = AyuFilter.getRevision();
        boolean changed = false;
        if (configEnabled != enabled) {
            enabled = configEnabled;
            changed = true;
        }
        if (configInChats != inChatsEnabled) {
            inChatsEnabled = configInChats;
            changed = true;
        }
        if (revision != lastRevision) {
            lastRevision = revision;
            changed = true;
        }
        if (changed) {
            clearCachedState();
            postRulesChanged();
        }
    }

    private void readDisplayMode() {
        if (displayModeExplicit) {
            return;
        }
        try {
            if (ApplicationLoader.applicationContext != null) {
                final String mode = ApplicationLoader.applicationContext
                        .getSharedPreferences(PREFERENCES,
                                android.content.Context.MODE_PRIVATE)
                        .getString(KEY_DISPLAY_MODE, DisplayMode.COLLAPSE.name());
                displayMode = DisplayMode.HIDE.name().equals(mode)
                        ? DisplayMode.HIDE : DisplayMode.COLLAPSE;
            }
        } catch (Throwable ignored) {
        }
    }

    private void clearCachedState() {
        synchronized (stateLock) {
            clearCachedStateLocked();
        }
    }

    private void clearCachedStateLocked() {
        decisions.clear();
        groupDecisions.clear();
        pending.clear();
        revealedMessages.clear();
        revealedGroups.clear();
    }

    // ---------------------------------------------------------------------------------------------
    // Request queue
    // ---------------------------------------------------------------------------------------------

    private void enqueue(Request request) {
        final RequestKey key = request.groupId != 0
                ? RequestKey.group(request.account, request.dialogId, request.groupId)
                : RequestKey.message(request.account, request.dialogId, request.messageId);
        synchronized (stateLock) {
            pending.put(key, request);
            while (pending.size() > MAX_PENDING_REQUESTS) {
                final Iterator<Map.Entry<RequestKey, Request>> iterator = pending.entrySet().iterator();
                if (!iterator.hasNext()) {
                    break;
                }
                iterator.next();
                iterator.remove();
            }
            if (!workerScheduled) {
                workerScheduled = true;
                try {
                    worker.execute(drainRunnable);
                } catch (RejectedExecutionException ignored) {
                    workerScheduled = false;
                }
            }
        }
    }

    private void drain() {
        int batches = 0;
        while (batches++ < MAX_BATCHES_PER_DRAIN) {
            final ArrayList<Request> batch;
            synchronized (stateLock) {
                if (pending.isEmpty()) {
                    workerScheduled = false;
                    return;
                }
                batch = new ArrayList<>(Math.min(MAX_BATCH, pending.size()));
                final Iterator<Request> iterator = pending.values().iterator();
                while (iterator.hasNext() && batch.size() < MAX_BATCH) {
                    batch.add(iterator.next());
                    iterator.remove();
                }
            }
            try {
                processBatch(batch);
            } catch (Throwable ignored) {
            }
        }
        synchronized (stateLock) {
            if (pending.isEmpty()) {
                workerScheduled = false;
                return;
            }
        }
        try {
            worker.execute(drainRunnable);
        } catch (RejectedExecutionException ignored) {
            workerScheduled = false;
        }
    }

    private void processBatch(List<Request> batch) {
        if (!loaded || !enabled) {
            return;
        }
        final int revision = AyuFilter.getRevision();
        final Map<DialogKey, Set<Integer>> changed = new HashMap<>();
        for (Request request : batch) {
            if (request.revision != revision || AyuFilter.getRevision() != revision) {
                continue;
            }
            try {
                final Decision decision = evaluate(request);
                if (decision == null || AyuFilter.getRevision() != revision) {
                    continue;
                }
                final Set<Integer> ids = cacheDecision(request, decision);
                if (!ids.isEmpty()) {
                    final DialogKey dialogKey = new DialogKey(request.account, request.dialogId);
                    Set<Integer> destination = changed.get(dialogKey);
                    if (destination == null) {
                        destination = new LinkedHashSet<>();
                        changed.put(dialogKey, destination);
                    }
                    destination.addAll(ids);
                }
            } catch (Throwable ignored) {
                // One bad message must not stop the batch.
            }
        }
        for (Map.Entry<DialogKey, Set<Integer>> entry : changed.entrySet()) {
            postDecisions(entry.getKey().account, entry.getKey().dialogId, entry.getValue());
        }
    }

    private Decision evaluate(Request request) {
        boolean filtered = false;
        final String text = request.text;
        if (text != null && text.length() > 0 && text.length() <= MAX_TEXT_CHARS) {
            try {
                final Boolean match = AyuFilter.isFilteredOrUnknown(text, request.dialogId);
                if (match == null) {
                    return null;
                }
                filtered = match;
            } catch (RuntimeException ignored) {
                // Invalid user regexes are skipped by AyuFilter's cache rebuild; fail open here.
                filtered = false;
            }
        }
        return new Decision(request.revision, request.identity, filtered);
    }

    private Set<Integer> cacheDecision(Request request, Decision decision) {
        final Set<Integer> ids = new LinkedHashSet<>();
        if (decisions.size() >= MAX_DECISIONS / 2) {
            decisions.clear();
            groupDecisions.clear();
        }
        if (request.groupId != 0) {
            groupDecisions.put(new GroupKey(request.account, request.dialogId, request.groupId), decision);
        }
        for (int messageId : request.messageIds) {
            decisions.put(new MessageKey(request.account, request.dialogId, messageId), decision);
            ids.add(messageId);
        }
        return ids;
    }

    private Decision findDecision(int account, long dialogId, MessageObject message,
                                  MessageObject.GroupedMessages group) {
        if (group != null && group.groupId != 0) {
            final Decision groupDecision = groupDecisions.get(
                    new GroupKey(account, dialogId, group.groupId));
            if (groupDecision != null) {
                return groupDecision;
            }
        }
        if (message == null) {
            return null;
        }
        return decisions.get(new MessageKey(account, dialogId, message.getId()));
    }

    // ---------------------------------------------------------------------------------------------
    // Eligibility, text, identity, presentation
    // ---------------------------------------------------------------------------------------------

    private boolean chatScopeAllows(MessageObject message, long dialogId) {
        if (inChatsEnabled) {
            return true;
        }
        // Original Nagram rule: channels are always filtered, basic groups only when the
        // "enable in chats" option is on.
        final int account = message != null ? message.currentAccount : 0;
        final TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
        return chat != null && ChatObject.isChannel(chat);
    }

    private static boolean isEligible(MessageObject message, MessageObject.GroupedMessages group,
                                      long dialogId) {
        if (message == null || message.messageOwner == null) {
            return false;
        }
        if (message.getDialogId() != dialogId) {
            return false;
        }
        if (message.getId() <= 0 || message.isDateObject || message.isSponsored()
                || message.isRestrictedMessage) {
            return false;
        }
        if (message.messageOwner.action != null) {
            return false;
        }
        final int type = message.type;
        if (type == MessageObject.TYPE_DATE || type == MessageObject.TYPE_STICKER
                || type == MessageObject.TYPE_ANIMATED_STICKER || type == MessageObject.TYPE_EMOJIS) {
            return false;
        }
        if (group != null) {
            return group.messages != null && !group.messages.isEmpty()
                    && group.findCaptionMessageObject() != null;
        }
        return !TextUtils.isEmpty(message.messageOwner.message)
                || !TextUtils.isEmpty(message.caption)
                || message.isPoll();
    }

    private static String extractText(MessageObject message, MessageObject.GroupedMessages group) {
        if (message == null || message.messageOwner == null) {
            return null;
        }
        try {
            // Reuse the original AyuFilter text extraction (captions, polls, transcription and
            // translation rules) instead of maintaining a second implementation.
            final CharSequence value = AyuFilter.getMessageText(message, group);
            if (TextUtils.isEmpty(value)) {
                return null;
            }
            final String text = value.toString();
            return text.length() <= MAX_TEXT_CHARS ? text : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static long identity(MessageObject message, MessageObject.GroupedMessages group) {
        long hash = 0x9E3779B97F4A7C15L;
        if (group != null) {
            hash = mix(hash, group.groupId);
            if (group.messages != null) {
                for (MessageObject member : group.messages) {
                    if (member == null || member.messageOwner == null) {
                        continue;
                    }
                    hash = mix(hash, member.getId());
                    hash = mix(hash, member.messageOwner.edit_date);
                    hash = mix(hash, stringHash(member.messageOwner.message));
                    if (TextUtils.isEmpty(member.messageOwner.message)
                            && !TextUtils.isEmpty(member.caption)) {
                        hash = mix(hash, member.caption.toString().hashCode());
                    }
                }
            }
        } else if (message != null) {
            hash = mix(hash, message.getId());
            if (message.messageOwner != null) {
                hash = mix(hash, message.messageOwner.edit_date);
                hash = mix(hash, stringHash(message.messageOwner.message));
                if (TextUtils.isEmpty(message.messageOwner.message)
                        && !TextUtils.isEmpty(message.caption)) {
                    hash = mix(hash, message.caption.toString().hashCode());
                }
            }
            if (message.isPoll()) {
                hash = mix(hash, message.getPollId());
            }
        }
        return hash;
    }

    private static long mix(long hash, long value) {
        hash ^= value;
        hash *= 0x9E3779B97F4A7C15L;
        return hash;
    }

    private static int stringHash(String value) {
        return value == null ? 0 : value.hashCode();
    }

    private boolean isRevealed(long dialogId, MessageObject message,
                               MessageObject.GroupedMessages group) {
        final int account = message != null ? message.currentAccount : 0;
        if (group != null && group.groupId != 0) {
            return revealedGroups.contains(new GroupKey(account, dialogId, group.groupId));
        }
        return message != null
                && revealedMessages.contains(new MessageKey(account, dialogId, message.getId()));
    }

    private void trimRevealed() {
        if (revealedMessages.size() + revealedGroups.size() > MAX_REVEALED) {
            revealedMessages.clear();
            revealedGroups.clear();
        }
    }

    private void removePending(int account, long dialogId, long groupId, int messageId) {
        synchronized (stateLock) {
            if (groupId != 0) {
                pending.remove(RequestKey.group(account, dialogId, groupId));
            }
            if (messageId != 0) {
                pending.remove(RequestKey.message(account, dialogId, messageId));
            }
        }
    }

    private static int[] messageIds(MessageObject message, MessageObject.GroupedMessages group) {
        if (group != null && group.messages != null && !group.messages.isEmpty()) {
            final int[] ids = new int[group.messages.size()];
            int count = 0;
            for (MessageObject member : group.messages) {
                if (member != null) {
                    ids[count++] = member.getId();
                }
            }
            if (count > 0) {
                return count == ids.length ? ids : java.util.Arrays.copyOf(ids, count);
            }
        }
        return new int[]{message.getId()};
    }

    private static Set<Integer> idsForGroup(MessageObject.GroupedMessages group) {
        final Set<Integer> ids = new LinkedHashSet<>();
        if (group != null && group.messages != null) {
            for (MessageObject member : group.messages) {
                if (member != null) {
                    ids.add(member.getId());
                }
            }
        }
        return ids;
    }

    private void postRulesChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            for (UiListener listener : listeners) {
                try {
                    listener.onFilterRulesChanged();
                } catch (RuntimeException ignored) {
                }
            }
        });
    }

    private void postDisplayModeChanged() {
        AndroidUtilities.runOnUIThread(() -> {
            for (UiListener listener : listeners) {
                try {
                    listener.onFilterDisplayModeChanged();
                } catch (RuntimeException ignored) {
                }
            }
        });
    }

    private void postDecisions(int account, long dialogId, Set<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        final Set<Integer> copy = Collections.unmodifiableSet(new HashSet<>(ids));
        AndroidUtilities.runOnUIThread(() -> {
            for (UiListener listener : listeners) {
                try {
                    listener.onFilterDecisionsChanged(account, dialogId, copy);
                } catch (RuntimeException ignored) {
                }
            }
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Request keys and immutable values
    // ---------------------------------------------------------------------------------------------

    private static final class Request {
        final int account;
        final long dialogId;
        final long groupId;
        final int messageId;
        final int[] messageIds;
        final String text;
        final int revision;
        final long identity;

        Request(int account, long dialogId, long groupId, int messageId, int[] messageIds,
                String text, int revision, long identity) {
            this.account = account;
            this.dialogId = dialogId;
            this.groupId = groupId;
            this.messageId = messageId;
            this.messageIds = messageIds;
            this.text = text;
            this.revision = revision;
            this.identity = identity;
        }
    }

    private static final class RequestKey {
        final int account;
        final long dialogId;
        final long groupId;
        final int messageId;

        private RequestKey(int account, long dialogId, long groupId, int messageId) {
            this.account = account;
            this.dialogId = dialogId;
            this.groupId = groupId;
            this.messageId = messageId;
        }

        static RequestKey group(int account, long dialogId, long groupId) {
            return new RequestKey(account, dialogId, groupId, 0);
        }

        static RequestKey message(int account, long dialogId, int messageId) {
            return new RequestKey(account, dialogId, 0, messageId);
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof RequestKey)) {
                return false;
            }
            RequestKey other = (RequestKey) object;
            return account == other.account && dialogId == other.dialogId
                    && groupId == other.groupId && messageId == other.messageId;
        }

        @Override
        public int hashCode() {
            int result = account;
            result = 31 * result + (int) (dialogId ^ (dialogId >>> 32));
            result = 31 * result + (int) (groupId ^ (groupId >>> 32));
            result = 31 * result + messageId;
            return result;
        }
    }

    private static final class DialogKey {
        final int account;
        final long dialogId;

        DialogKey(int account, long dialogId) {
            this.account = account;
            this.dialogId = dialogId;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof DialogKey)) {
                return false;
            }
            DialogKey other = (DialogKey) object;
            return account == other.account && dialogId == other.dialogId;
        }

        @Override
        public int hashCode() {
            return 31 * account + (int) (dialogId ^ (dialogId >>> 32));
        }
    }

    private static final class MessageKey {
        final int account;
        final long dialogId;
        final int messageId;

        MessageKey(int account, long dialogId, int messageId) {
            this.account = account;
            this.dialogId = dialogId;
            this.messageId = messageId;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof MessageKey)) {
                return false;
            }
            MessageKey other = (MessageKey) object;
            return account == other.account && dialogId == other.dialogId
                    && messageId == other.messageId;
        }

        @Override
        public int hashCode() {
            int result = account;
            result = 31 * result + (int) (dialogId ^ (dialogId >>> 32));
            result = 31 * result + messageId;
            return result;
        }
    }

    private static final class GroupKey {
        final int account;
        final long dialogId;
        final long groupId;

        GroupKey(int account, long dialogId, long groupId) {
            this.account = account;
            this.dialogId = dialogId;
            this.groupId = groupId;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof GroupKey)) {
                return false;
            }
            GroupKey other = (GroupKey) object;
            return account == other.account && dialogId == other.dialogId
                    && groupId == other.groupId;
        }

        @Override
        public int hashCode() {
            int result = account;
            result = 31 * result + (int) (dialogId ^ (dialogId >>> 32));
            result = 31 * result + (int) (groupId ^ (groupId >>> 32));
            return result;
        }
    }

    private static final class Decision {
        final int revision;
        final long identity;
        final boolean filtered;

        Decision(int revision, long identity, boolean filtered) {
            this.revision = revision;
            this.identity = identity;
            this.filtered = filtered;
        }
    }
}
