package org.telegram.messenger.hgram.privacy;

import android.text.TextUtils;

import androidx.collection.LongSparseArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Per-account owner of the local privacy history.
 *
 * <p>Hooks run on the storage thread and must stay cheap: they serialize the message, open the
 * media descriptor before {@code FileLoader} can unlink the file, and hand the expensive work to
 * {@code HgramHistoryQueue}. Page reads are synchronous but are only called from background
 * threads (the messages pipeline), never from the UI.
 *
 * <p>The database and media directory are deliberately separate from {@code cache4.db} and from
 * the cache directories, so ordinary cache cleanup never removes archived data.
 *
 * <p>Async APIs deliver results on the UI thread. The two static methods at the top are the
 * contract used by the settings screen.
 */
public final class HgramHistoryManager {

    /** Preserved for one page, matching the history loader page size. */
    private static final int DELETED_PAGE_LIMIT = 50;
    /** Archive-only chunks may contain more than a normal page of consecutive ghosts. */
    private static final int ARCHIVE_PAGE_LIMIT = 500;
    /** Hard cap for one archive-only fill, so a huge gap cannot freeze a page. */
    private static final int ARCHIVE_ONLY_CAP = 2_000;
    /** Defensive UI limit for one message history. */
    private static final int MAX_EDIT_VERSIONS_FOR_UI = 200;
    /** A local deletion stays "fresh" long enough for the storage task to observe it. */
    private static final long OWN_DELETE_TTL_MS = 15_000L;
    /** Live "keep this row" hint for the chat screen; the database is the long-term source. */
    private static final long PENDING_GHOST_TTL_MS = 60_000L;

    private static final ConcurrentHashMap<Integer, HgramHistoryManager> instances = new ConcurrentHashMap<>();
    /** The history database is account-scoped by rows, so one shared helper is enough (and avoids
     *  several connections to the same file from different account managers). */
    private static final Object DB_LOCK = new Object();
    private static volatile HgramHistoryDatabase sharedDatabase;

    private final int account;
    private final DispatchQueue queue;

    /** Stable account identity this manager's caches belong to; reset when a slot is reassigned. */
    private volatile long ownerUserId;

    private final ConcurrentHashMap<Long, Set<Integer>> editIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Set<Integer>> archivedIds = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ConcurrentHashMap<Integer, String>> archivedMedia = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicLong> archiveVersions = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<ArchiveChangeListener> listeners = new CopyOnWriteArrayList<>();

    private final Object idLock = new Object();
    private final HashMap<Long, HashMap<Integer, Long>> ownDeletes = new HashMap<>();
    private final HashMap<Long, HashMap<Integer, Long>> pendingGhosts = new HashMap<>();
    /** Ids whose local removal is not a deletion (e.g. moved to scheduled messages). */
    private final HashMap<Long, HashMap<Integer, Long>> suppressed = new HashMap<>();
    /** Dialogs purged by a verified kick; late delete updates must not re-create rows. */
    private final HashMap<Long, Long> purgedDialogs = new HashMap<>();

    private HgramHistoryManager(int account) {
        this.account = account;
        this.queue = new DispatchQueue("HgramHistoryQueue" + account);
        this.ownerUserId = userId();
    }

    public static HgramHistoryManager getInstance(int account) {
        return instances.computeIfAbsent(account, HgramHistoryManager::new);
    }

    /**
     * Drops every slot-local cache when the account slot now belongs to another user. Without this
     * a screen created before a relogin could read (or clear) the new user's data.
     */
    private void ensureOwner() {
        final long current = userId();
        if (current == ownerUserId) {
            return;
        }
        synchronized (this) {
            if (current == ownerUserId) {
                return;
            }
            ownerUserId = current;
            editIds.clear();
            archivedIds.clear();
            archivedMedia.clear();
            archiveVersions.clear();
            synchronized (idLock) {
                ownDeletes.clear();
                pendingGhosts.clear();
                suppressed.clear();
                purgedDialogs.clear();
            }
        }
    }

    /** True when {@code uid} is still the owner of this slot. */
    private boolean isOwner(long uid) {
        return uid != 0 && userId() == uid;
    }

    // ------------------------------------------------------------------------------------
    // Settings-screen contract (results on the UI thread)
    // ------------------------------------------------------------------------------------

    /** Total archived bytes (database + WAL/SHM + this account's media). */
    public static void getStorageStats(int account, Consumer<Long> callback) {
        getInstance(account).getStorageStats(stats -> {
            if (callback != null) {
                callback.accept(stats.getTotalBytes());
            }
        });
    }

    /** Clears this account's archive; {@code olderThanDays == 0} clears everything. */
    public static void clearHistory(int account, int olderThanDays, Consumer<Boolean> callback) {
        getInstance(account).clearHistory(olderThanDays, result -> {
            if (callback != null) {
                callback.accept(result.success);
            }
        });
    }

    // ------------------------------------------------------------------------------------
    // UI-facing async API
    // ------------------------------------------------------------------------------------

    /** Loads every stored revision for one message; callback on the UI thread. */
    public void loadEditHistory(long dialogId, int messageId, EditHistoryCallback callback) {
        ensureOwner();
        final long owner = userId();
        if (owner == 0) {
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResult(Collections.emptyList()));
            }
            return;
        }
        queue.postRunnable(() -> {
            List<EditVersion> versions = Collections.emptyList();
            if (isOwner(owner) && messageId > 0 && dialogId != 0) {
                try {
                    List<HgramHistoryDatabase.EditRevision> revisions =
                            database().getEditRevisions(owner, dialogId, messageId);
                    versions = toUiVersions(revisions);
                    if (revisions.isEmpty()) {
                        forgetEditId(dialogId, messageId);
                    } else {
                        rememberEditId(dialogId, messageId);
                    }
                } catch (Throwable t) {
                    FileLog.e("HgramHistory: cannot load revisions", t);
                }
            }
            final List<EditVersion> result = versions;
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null && isOwner(owner)) {
                    callback.onResult(result);
                }
            });
        });
    }

    /**
     * Cheap, synchronous presence check for the message menu. Never touches SQLite; returns
     * {@code false} until a page/history prefetch has populated the cache.
     */
    public boolean hasEditHistory(long dialogId, int messageId) {
        ensureOwner();
        Set<Integer> ids = editIds.get(dialogId);
        return ids != null && ids.contains(messageId);
    }

    /**
     * Warms the edit-presence cache for the ids of one loaded page. Call from the chat loader after
     * a page is applied; {@code onDone} runs on the UI thread.
     */
    public void prefetchEditHistory(long dialogId, Collection<Integer> messageIds, Runnable onDone) {
        ensureOwner();
        if (messageIds == null || messageIds.isEmpty()) {
            if (onDone != null) {
                AndroidUtilities.runOnUIThread(onDone);
            }
            return;
        }
        final long owner = userId();
        ArrayList<Integer> copy = new ArrayList<>(messageIds);
        queue.postRunnable(() -> {
            if (owner != 0 && isOwner(owner)) {
                getEditedIdsForPage(dialogId, copy);
            }
            if (onDone != null) {
                AndroidUtilities.runOnUIThread(onDone);
            }
        });
    }

    /** Whether an open chat should keep a just-deleted row visible instead of removing it. */
    public boolean shouldKeepDeletedInUi(long dialogId, int messageId) {
        ensureOwner();
        return isArchiveEnabled(dialogId)
                && (isPendingGhost(dialogId, messageId) || isArchivedInMemory(dialogId, messageId));
    }

    /**
     * Object-aware variant for the chat worker. It runs the same TTL/secret/E2E filters as the
     * archive, so a self-destructing or secret message is never kept on screen.
     */
    public boolean shouldKeepDeletedInUi(long dialogId, MessageObject message) {
        ensureOwner();
        if (message == null || message.messageOwner == null || !isArchiveEnabled(dialogId)
                || !shouldCaptureMessage(message.messageOwner)) {
            return false;
        }
        if (isOwnDeletion(dialogId, message.getId())) {
            return !HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.IGNORE_OWN_DELETES);
        }
        return isPendingGhost(dialogId, message.getId())
                || isArchivedInMemory(dialogId, message.getId());
    }

    /** Master switch plus per-dialog-type flag; safe to call from the UI thread. */
    public boolean isArchiveEnabled(long dialogId) {
        return HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED)
                && shouldCaptureDeleted(dialogId);
    }

    public void getStorageStats(StorageStatsCallback callback) {
        ensureOwner();
        final long owner = userId();
        queue.postRunnable(() -> {
            HgramHistoryManager.StorageStats stats;
            try {
                HgramHistoryDatabase.DatabaseSize size = database().getDatabaseSize();
                long media = owner == 0 || !isOwner(owner) ? 0 : HgramHistoryMedia.directorySize(
                        HgramHistoryMedia.existingUserDirectory(owner));
                stats = new StorageStats(size.databaseBytes, size.walBytes, size.shmBytes, media);
            } catch (Throwable t) {
                FileLog.e("HgramHistory: cannot read storage stats", t);
                stats = new StorageStats(0, 0, 0, 0);
            }
            final StorageStats result = stats;
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null && isOwner(owner)) {
                    callback.onResult(result);
                }
            });
        });
    }

    public void clearHistory(int olderThanDays, ClearHistoryCallback callback) {
        ensureOwner();
        final int days = Math.max(0, olderThanDays);
        final long owner = userId();
        if (owner == 0) {
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.onResult(
                        new ClearHistoryResult(false, 0, 0, 0)));
            }
            return;
        }
        queue.postRunnable(() -> {
            boolean success = false;
            int deletedMessages = 0;
            int deletedRevisions = 0;
            long freed = 0;
            if (isOwner(owner)) {
                try {
                    long before = database().getDatabaseSize().getTotalBytes();
                    HgramHistoryDatabase.CleanupResult result = database().clearHistory(owner, days);
                    // The rows are committed here. Cache invalidation and file cleanup below must
                    // not be skipped just because VACUUM fails.
                    success = true;
                    deletedMessages = result.deletedMessageCount;
                    deletedRevisions = result.deletedRevisionCount;
                    long mediaFreed = HgramHistoryMedia.deleteFiles(result.mediaLocalPaths);
                    if (days == 0) {
                        mediaFreed += HgramHistoryMedia.deleteUserMedia(owner);
                    }
                    try {
                        if (days == 0) {
                            database().vacuum();
                        }
                    } catch (Throwable t) {
                        FileLog.e("HgramHistory: VACUUM failed", t);
                    }
                    long after = database().getDatabaseSize().getTotalBytes();
                    freed = mediaFreed + Math.max(0, before - after);
                    HgramHistoryMedia.pruneEmptyDirectories(owner);
                } catch (Throwable t) {
                    FileLog.e("HgramHistory: cleanup failed", t);
                } finally {
                    if (success && days == 0) {
                        // Only a full, committed clear invalidates every visible ghost. A retention
                        // cleanup (days > 0) may not include the ids of the visible rows, so keep
                        // the caches and let the next page load reconcile.
                        editIds.clear();
                        archivedIds.clear();
                        archivedMedia.clear();
                    }
                    if (success) {
                        notifyArchiveChanged(0);
                    }
                }
            }
            final ClearHistoryResult result = new ClearHistoryResult(
                    success, deletedMessages, deletedRevisions, freed);
            AndroidUtilities.runOnUIThread(() -> {
                if (callback != null && isOwner(owner)) {
                    callback.onResult(result);
                }
            });
        });
    }

    // ------------------------------------------------------------------------------------
    // Archive invalidation for an open chat
    // ------------------------------------------------------------------------------------

    public interface ArchiveChangeListener {
        /** {@code dialogId == 0} means "everything changed". Called on the UI thread. */
        void onArchiveChanged(long dialogId);
    }

    public void addArchiveChangeListener(ArchiveChangeListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeArchiveChangeListener(ArchiveChangeListener listener) {
        listeners.remove(listener);
    }

    /** Monotonic per-dialog version; compare on resume to refresh a visible ghost list. */
    public long getArchiveVersion(long dialogId) {
        ensureOwner();
        AtomicLong version = archiveVersions.get(dialogId);
        return version == null ? 0 : version.get();
    }

    /** In-memory membership check for a visible ghost; no SQL on the UI thread. */
    public boolean isArchivedInMemory(long dialogId, int messageId) {
        ensureOwner();
        Set<Integer> ids = archivedIds.get(dialogId);
        return ids != null && ids.contains(messageId);
    }

    /** Archived media path for a visible ghost, or {@code null}. O(1), UI-thread safe. */
    public String getArchivedMediaPath(long dialogId, int messageId) {
        ensureOwner();
        ConcurrentHashMap<Integer, String> paths = archivedMedia.get(dialogId);
        return paths == null ? null : paths.get(messageId);
    }

    // ------------------------------------------------------------------------------------
    // Hooks: storage thread
    // ------------------------------------------------------------------------------------

    /**
     * Called from {@code MessagesStorage.markMessagesAsDeletedInternal} before rows and files are
     * removed. Must stay on the storage thread: descriptors are opened here so the later copy
     * cannot race {@code FileLoader.deleteFiles}.
     */
    public void onMessagesDeleted(ArrayList<DeletedCandidate> candidates) {
        onMessagesDeleted(candidates, userId());
    }

    /**
     * Owner-explicit overload for the storage thread: {@code ownerUserId} is the account identity
     * captured before the delete was enqueued, so a slot reassignment cannot archive old rows into
     * the new user's history.
     */
    public void onMessagesDeleted(ArrayList<DeletedCandidate> candidates, long ownerUserId) {
        ensureOwner();
        if (candidates == null || candidates.isEmpty() || ownerUserId == 0
                || !isOwner(ownerUserId)
                || !HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED)) {
            return;
        }
        long uid = ownerUserId;
        if (uid == 0) {
            return;
        }
        boolean saveMedia = HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_MEDIA);
        boolean ignoreOwn = HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.IGNORE_OWN_DELETES);
        // Do not hold an unbounded number of file descriptors for a very large deletion batch.
        int mediaBudget = 64;
        ArrayList<PreparedDeleted> prepared = new ArrayList<>(candidates.size());
        for (DeletedCandidate candidate : candidates) {
            if (candidate == null || candidate.message == null) {
                continue;
            }
            if (!shouldCaptureDeleted(candidate.dialogId) || !shouldCaptureMessage(candidate.message)) {
                continue;
            }
            if (isSuppressed(candidate.dialogId, candidate.message.id)
                    || isPurged(candidate.dialogId)) {
                continue;
            }
            if (ignoreOwn && isOwnDeletion(candidate.dialogId, candidate.message.id)) {
                continue;
            }
            byte[] blob = HgramHistoryCodec.serializeMessage(candidate.message);
            if (blob == null) {
                continue;
            }
            HgramHistoryMedia.PendingCopy media = null;
            if (saveMedia && mediaBudget > 0) {
                media = HgramHistoryMedia.open(account, candidate.message);
                if (media != null) {
                    mediaBudget--;
                }
            }
            prepared.add(new PreparedDeleted(uid, candidate.dialogId, candidate.topicId,
                    candidate.message, blob, media));
        }
        if (prepared.isEmpty()) {
            return;
        }
        try {
            markPendingDeletedInternal(prepared);
            if (!queue.postRunnable(() -> saveDeleted(prepared))) {
                closeAll(prepared);
            }
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot enqueue deleted batch", t);
            closeAll(prepared);
        }
    }

    /**
     * Captures the pre-edit snapshot. Called on the storage thread inside {@code putMessages(-2)}
     * before the old media can be deleted. Returns {@code null} when there is nothing to store.
     */
    public PreparedEdits prepareEdits(long dialogId, ArrayList<EditCandidate> candidates) {
        ensureOwner();
        if (candidates == null || candidates.isEmpty()
                || !HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_EDITS)
                || DialogObject.isEncryptedDialog(dialogId) || isPurged(dialogId)) {
            return null;
        }
        long uid = userId();
        if (uid == 0) {
            return null;
        }
        boolean saveMedia = HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_MEDIA);
        ArrayList<PreparedRevision> prepared = new ArrayList<>(candidates.size());
        try {
            for (EditCandidate candidate : candidates) {
                if (candidate == null || candidate.oldMessage == null || candidate.newMessage == null) {
                    continue;
                }
                if (candidate.oldMessage.id <= 0 || candidate.oldMessage.id != candidate.newMessage.id) {
                    continue;
                }
                if (!shouldCaptureMessage(candidate.oldMessage)
                        || HgramHistoryCodec.sameContent(candidate.oldMessage, candidate.newMessage)) {
                    continue;
                }
                String text = candidate.oldMessage.message;
                byte[] entities = HgramHistoryCodec.serializeEntities(candidate.oldMessage.entities);
                String fingerprint = HgramHistoryDatabase.buildContentFingerprint(
                        text, entities, HgramHistoryCodec.mediaIdentity(candidate.oldMessage));
                HgramHistoryMedia.PendingCopy media = saveMedia && candidate.mediaChanged
                        ? HgramHistoryMedia.open(account, candidate.oldMessage) : null;
                long editDate = candidate.oldMessage.edit_date > 0
                        ? candidate.oldMessage.edit_date : candidate.oldMessage.date;
                prepared.add(new PreparedRevision(uid, dialogId, candidate.oldMessage.id,
                        text, entities, fingerprint, editDate, candidate.oldMessage.date, media));
            }
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot prepare edit batch", t);
            closeRevisions(prepared);
            return null;
        }
        return prepared.isEmpty() ? null : new PreparedEdits(uid, dialogId, prepared);
    }

    /** Commits prepared revisions after the cache4 transaction succeeded. */
    public void commitEdits(PreparedEdits edits) {
        if (edits == null || edits.revisions.isEmpty()) {
            return;
        }
        synchronized (edits) {
            if (edits.released) {
                return;
            }
        }
        if (!queue.postRunnable(() -> saveEdits(edits))) {
            releasePreparedEdits(edits);
        }
    }

    /**
     * Releases media descriptors held by a prepared edit batch that will never be committed.
     * Must be called by the storage transaction if it fails between capture and commit.
     */
    public void releasePreparedEdits(PreparedEdits edits) {
        if (edits == null) {
            return;
        }
        synchronized (edits) {
            if (edits.released) {
                return;
            }
            edits.released = true;
        }
        closeRevisions(edits.revisions);
    }

    /** Registers a local deletion performed by this user (TTL set, no database access). */
    public void markOwnDeleted(long dialogId, Collection<Integer> messageIds) {
        ensureOwner();
        putIds(ownDeletes, dialogId, messageIds, OWN_DELETE_TTL_MS);
    }

    /** Registers ids that the storage layer is about to archive (live-chat hint). */
    public void markPendingDeleted(long dialogId, Collection<Integer> messageIds) {
        ensureOwner();
        putIds(pendingGhosts, dialogId, messageIds, PENDING_GHOST_TTL_MS);
    }

    /**
     * Registers a local removal that is not a deletion (for example a message moved to scheduled
     * messages). The archive must not keep it and the live-chat worker must not keep it visible.
     */
    public void suppressCapture(long dialogId, Collection<Integer> messageIds) {
        ensureOwner();
        putIds(suppressed, dialogId, messageIds, OWN_DELETE_TTL_MS);
    }

    /**
     * A verified kick/ban. Preserves existing archive when the option is enabled; otherwise purges
     * only this dialog's rows (never the whole account).
     */
    public void onVerifiedKick(long dialogId) {
        ensureOwner();
        if (HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.KEEP_AFTER_KICK)) {
            return;
        }
        if (dialogId == 0) {
            return;
        }
        markPurged(dialogId);
        final long owner = userId();
        queue.postRunnable(() -> {
            if (owner == 0 || !isOwner(owner)) {
                return;
            }
            try {
                HgramHistoryDatabase.CleanupResult result = database().clearDialog(owner, dialogId);
                HgramHistoryMedia.deleteFiles(result.mediaLocalPaths);
                HgramHistoryMedia.pruneEmptyDirectories(owner);
            } catch (Throwable t) {
                FileLog.e("HgramHistory: kick purge failed", t);
            } finally {
                editIds.remove(dialogId);
                forgetArchived(dialogId);
                forgetPending(dialogId);
                notifyArchiveChanged(dialogId);
            }
        });
    }

    // ------------------------------------------------------------------------------------
    // Page load (background threads only)
    // ------------------------------------------------------------------------------------

    /**
     * Merges archived rows into an already persisted page of presentation objects. Called from
     * {@code MessagesController.processLoadedMessages} after {@code putMessages} and after the
     * server hash/unread calculations, so archived rows never enter {@code cache4.db} and never
     * affect counters.
     *
     * <p>Only {@code MODE_DEFAULT} and {@code MODE_SAVED} are supported. A forum root
     * ({@code threadMessageId == 0}) is rejected instead of falling back to an all-topics query.
     */
    public void mergeArchivedMessages(long dialogId, long threadMessageId, int maxId, int loadType,
                                      int count, ArrayList<MessageObject> objects,
                                      LongSparseArray<TLRPC.User> users,
                                      LongSparseArray<TLRPC.Chat> chats,
                                      boolean savedMessages, boolean isEnd) {
        ensureOwner();
        if (objects == null || DialogObject.isEncryptedDialog(dialogId)) {
            return;
        }
        if (isPurged(dialogId)) {
            annotateEditHistory(dialogId, objects);
            return;
        }
        if (!HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED)
                || !shouldCaptureDeleted(dialogId)) {
            // Edit history is an independent switch; still annotate the page.
            annotateEditHistory(dialogId, objects);
            return;
        }

        final long topicId;
        if (savedMessages) {
            topicId = threadMessageId;
            if (topicId == 0) {
                annotateEditHistory(dialogId, objects);
                return;
            }
        } else if (threadMessageId != 0) {
            topicId = threadMessageId;
        } else {
            TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            if (ChatObject.isForum(chat) || ChatObject.isMonoForum(chat)) {
                // Never use a wildcard for a forum root; that would leak other topics' ghosts.
                annotateEditHistory(dialogId, objects);
                return;
            }
            topicId = 0;
        }

        long uid = userId();
        if (uid == 0) {
            annotateEditHistory(dialogId, objects);
            return;
        }

        final int realCount = objects.size();
        final boolean shortPage = count > 0 && realCount < count;
        int pageMin = Integer.MAX_VALUE;
        int pageMax = Integer.MIN_VALUE;
        for (int i = 0; i < objects.size(); i++) {
            int id = objects.get(i).getId();
            if (id > 0) {
                pageMin = Math.min(pageMin, id);
                pageMax = Math.max(pageMax, id);
            }
        }
        final boolean archiveOnly = objects.isEmpty();
        final boolean forward = loadType == MessagesController.LOAD_FORWARD;
        final boolean around = loadType == MessagesController.LOAD_AROUND_MESSAGE
                || loadType == MessagesController.LOAD_AROUND_DATE;

        final int min;
        final int max;
        final boolean fillAll;
        final boolean forwardFill;
        if (forward) {
            if (archiveOnly && !isEnd) {
                // The next real page may still carry this span; an empty final response will
                // arrive with isEnd == true and deliver the archive-only chunk then.
                annotateEditHistory(dialogId, objects);
                return;
            }
            min = Math.max(0, maxId);
            max = (isEnd || shortPage || pageMax == Integer.MIN_VALUE) ? Integer.MAX_VALUE : pageMax;
            fillAll = isEnd || shortPage;
            forwardFill = fillAll;
        } else if (around) {
            if (archiveOnly) {
                // Around-date/message with no real anchor: never pull arbitrary archive ids.
                annotateEditHistory(dialogId, objects);
                return;
            }
            min = pageMin == Integer.MAX_VALUE ? 0 : pageMin;
            max = pageMax == Integer.MIN_VALUE
                    ? (maxId > 0 ? maxId : Integer.MAX_VALUE)
                    : (maxId > 0 ? Math.max(maxId, pageMax) : pageMax);
            fillAll = false;
            forwardFill = false;
        } else {
            // Backward loading (and the initial "from unread" page): include archived rows newer
            // than every surviving message when the request had no upper bound.
            min = isEnd ? 0 : (pageMin == Integer.MAX_VALUE ? 0 : pageMin);
            max = maxId <= 0
                    ? Integer.MAX_VALUE
                    : (pageMax == Integer.MIN_VALUE ? maxId : Math.max(maxId, pageMax));
            fillAll = isEnd || archiveOnly || shortPage;
            forwardFill = false;
        }
        if (min >= max) {
            annotateEditHistory(dialogId, objects);
            return;
        }

        HashSet<Integer> existing = new HashSet<>(objects.size());
        for (int i = 0; i < objects.size(); i++) {
            existing.add(objects.get(i).getId());
        }

        int cursorMin = min;
        int cursorMax = max;
        int inserted = 0;
        while (true) {
            List<HgramHistoryDatabase.DeletedMessage> rows;
            try {
                rows = forwardFill
                        ? database().getDeletedMessagesForTopicAsc(uid, dialogId, topicId,
                                cursorMin, cursorMax, ARCHIVE_PAGE_LIMIT)
                        : database().getDeletedMessagesForTopic(uid, dialogId, topicId,
                                cursorMin, cursorMax, ARCHIVE_PAGE_LIMIT);
            } catch (Throwable t) {
                FileLog.e("HgramHistory: cannot load deleted page", t);
                annotateEditHistory(dialogId, objects);
                return;
            }
            if (rows.isEmpty()) {
                break;
            }
            for (HgramHistoryDatabase.DeletedMessage row : rows) {
                if (!existing.add(row.messageId)) {
                    continue;
                }
                TLRPC.Message message = HgramHistoryCodec.deserializeMessage(row.messageBlob, uid);
                if (!isRestorable(message, row)) {
                    continue;
                }
                rememberArchived(dialogId, row.messageId, row.mediaLocalPath);
                message.dialog_id = dialogId;
                message.send_state = 0;
                message.unread = false;
                message.media_unread = false;
                message.mentioned = false;
                if (!TextUtils.isEmpty(row.mediaLocalPath)) {
                    File media = new File(row.mediaLocalPath);
                    if (media.isFile()) {
                        message.attachPath = row.mediaLocalPath;
                        // Documents resolve through Document.localPath in FileLoader; this makes
                        // the archived copy visible in the chat bubble without touching FileLoader.
                        TLRPC.Document document = MessageObject.getDocument(message);
                        if (document != null) {
                            document.localPath = row.mediaLocalPath;
                        }
                    }
                }
                MessageObject object = new MessageObject(account, message, users, chats, true, false, savedMessages);
                object.isHgramDeleted = true;
                if (!TextUtils.isEmpty(row.mediaLocalPath) && new File(row.mediaLocalPath).isFile()) {
                    object.hgramMediaPath = row.mediaLocalPath;
                }
                insertGhostInOrder(objects, object);
                inserted++;
            }
            if (!fillAll || inserted >= ARCHIVE_ONLY_CAP || rows.size() < ARCHIVE_PAGE_LIMIT) {
                break;
            }
            if (forwardFill) {
                int newest = rows.get(rows.size() - 1).messageId;
                if (newest <= cursorMin) {
                    break;
                }
                cursorMin = newest;
            } else {
                int oldest = rows.get(rows.size() - 1).messageId;
                if (oldest <= cursorMin) {
                    break;
                }
                cursorMax = oldest - 1;
            }
        }
        annotateEditHistory(dialogId, objects);
    }

    /**
     * Synchronous background loader used by future archive screens/tests.
     * Call only from a background thread.
     */
    public ArrayList<TLRPC.Message> loadDeletedMessagesForPage(long dialogId, long topicId,
                                                               int minExclusive, int maxInclusive, int limit) {
        ensureOwner();
        ArrayList<TLRPC.Message> result = new ArrayList<>();
        long uid = userId();
        if (uid == 0 || !HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED)
                || DialogObject.isEncryptedDialog(dialogId) || isPurged(dialogId)) {
            return result;
        }
        if (topicId == 0) {
            // Topic 0 is a real non-forum scope, never a wildcard. Refuse a forum root here too.
            TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
            if (ChatObject.isForum(chat) || ChatObject.isMonoForum(chat)) {
                return result;
            }
        }
        try {
            List<HgramHistoryDatabase.DeletedMessage> rows =
                    database().getDeletedMessagesForTopic(uid, dialogId, topicId, minExclusive, maxInclusive, limit);
            for (HgramHistoryDatabase.DeletedMessage row : rows) {
                TLRPC.Message message = HgramHistoryCodec.deserializeMessage(row.messageBlob, uid);
                if (!isRestorable(message, row)) {
                    continue;
                }
                message.dialog_id = dialogId;
                message.send_state = 0;
                message.unread = false;
                message.media_unread = false;
                message.mentioned = false;
                if (!TextUtils.isEmpty(row.mediaLocalPath) && new File(row.mediaLocalPath).isFile()) {
                    message.attachPath = row.mediaLocalPath;
                    TLRPC.Document document = MessageObject.getDocument(message);
                    if (document != null) {
                        document.localPath = row.mediaLocalPath;
                    }
                }
                result.add(message);
                rememberArchived(dialogId, row.messageId, row.mediaLocalPath);
            }
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot load deleted messages", t);
        }
        return result;
    }

    /** Background-thread query used to annotate a page with edit-history presence. */
    public Set<Integer> getEditedIdsForPage(long dialogId, Collection<Integer> messageIds) {
        ensureOwner();
        long uid = userId();
        if (uid == 0 || dialogId == 0 || messageIds == null || messageIds.isEmpty()) {
            return Collections.emptySet();
        }
        try {
            Set<Integer> edited = database().getEditedMessageIds(uid, dialogId, messageIds);
            if (!edited.isEmpty()) {
                Set<Integer> cache = editIds.computeIfAbsent(dialogId,
                        key -> Collections.newSetFromMap(new ConcurrentHashMap<Integer, Boolean>()));
                cache.addAll(edited);
            }
            return edited;
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot query edit ids", t);
            return Collections.emptySet();
        }
    }

    // ------------------------------------------------------------------------------------
    // Internal work (HgramHistoryQueue)
    // ------------------------------------------------------------------------------------

    private void saveDeleted(ArrayList<PreparedDeleted> prepared) {
        long uid = userId();
        if (uid == 0 || !HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED)) {
            closeAll(prepared);
            return;
        }
        HashSet<Long> changedDialogs = new HashSet<>();
        HashSet<Long> failedDialogs = new HashSet<>();
        boolean insertedAny = false;
        for (PreparedDeleted item : prepared) {
            String mediaPath = null;
            try {
                if (item.userId != uid || !shouldCaptureDeleted(item.dialogId)
                        || isPurged(item.dialogId)) {
                    close(item.media);
                    continue;
                }
                if (item.media != null) {
                    File destination = HgramHistoryMedia.createDestination(
                            uid, item.dialogId, item.messageId, item.media.extension);
                    if (destination != null && HgramHistoryMedia.copy(item.media, destination)) {
                        mediaPath = destination.getPath();
                    }
                    close(item.media);
                }
                HgramHistoryDatabase.DeletedMessage row = new HgramHistoryDatabase.DeletedMessage(
                        uid, item.dialogId, item.topicId, item.messageId, item.date,
                        System.currentTimeMillis() / 1000L, item.groupedId, item.fromId,
                        item.blob, mediaPath);
                boolean inserted = database().insertDeletedMessage(row);
                if (inserted) {
                    insertedAny = true;
                    changedDialogs.add(item.dialogId);
                    rememberArchived(item.dialogId, item.messageId, mediaPath);
                } else if (mediaPath != null) {
                    // The first snapshot is kept; fill its missing media path instead of leaving
                    // an orphan copy behind. If it already has media, drop the new copy.
                    if (!database().updateDeletedMediaPath(uid, item.dialogId, item.messageId, mediaPath)) {
                        HgramHistoryMedia.deleteFiles(Collections.singletonList(mediaPath));
                        rememberArchived(item.dialogId, item.messageId, null);
                    } else {
                        rememberArchived(item.dialogId, item.messageId, mediaPath);
                    }
                } else if (!inserted) {
                    rememberArchived(item.dialogId, item.messageId, null);
                }
            } catch (Throwable t) {
                FileLog.e("HgramHistory: cannot save deleted message", t);
                close(item.media);
                if (mediaPath != null) {
                    HgramHistoryMedia.deleteFiles(Collections.singletonList(mediaPath));
                }
                failedDialogs.add(item.dialogId);
            }
        }
        if (insertedAny) {
            for (Long dialogId : changedDialogs) {
                notifyArchiveChanged(dialogId);
            }
        }
        for (Long dialogId : failedDialogs) {
            if (!changedDialogs.contains(dialogId)) {
                // The live row was kept optimistically; make the chat drop it instead of showing
                // a ghost that has no database row.
                notifyArchiveChanged(dialogId);
            }
        }
    }

    private void saveEdits(PreparedEdits edits) {
        synchronized (edits) {
            edits.released = true;
        }
        try {
            long uid = userId();
            if (uid == 0 || uid != edits.userId
                    || isPurged(edits.dialogId)
                    || !HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_EDITS)) {
                return;
            }
            boolean inserted = false;
            for (PreparedRevision revision : edits.revisions) {
                String mediaPath = null;
                try {
                    if (revision.media != null) {
                        File destination = HgramHistoryMedia.createDestination(
                                uid, revision.dialogId, revision.messageId, revision.media.extension);
                        if (destination != null && HgramHistoryMedia.copy(revision.media, destination)) {
                            mediaPath = destination.getPath();
                        }
                        close(revision.media);
                    }
                    HgramHistoryDatabase.EditRevision row = new HgramHistoryDatabase.EditRevision(
                            uid, revision.dialogId, revision.messageId, revision.editDate,
                            revision.text, revision.entitiesBlob, mediaPath, false, revision.fingerprint);
                    row.originalDate = revision.originalDate;
                    HgramHistoryDatabase.EditAppendResult result = database().appendEditRevision(row);
                    if (result == HgramHistoryDatabase.EditAppendResult.INSERTED) {
                        inserted = true;
                        rememberEditId(revision.dialogId, revision.messageId);
                    } else if (mediaPath != null) {
                        HgramHistoryMedia.deleteFiles(Collections.singletonList(mediaPath));
                    }
                } catch (Throwable t) {
                    FileLog.e("HgramHistory: cannot save edit revision", t);
                    close(revision.media);
                    if (mediaPath != null) {
                        HgramHistoryMedia.deleteFiles(Collections.singletonList(mediaPath));
                    }
                }
            }
            if (inserted) {
                notifyArchiveChanged(edits.dialogId);
            }
        } finally {
            // Double close is safe; guarantees release even if an unexpected error skipped a branch.
            closeRevisions(edits.revisions);
        }
    }

    private void annotateEditHistory(long dialogId, ArrayList<MessageObject> objects) {
        ArrayList<Integer> ids = null;
        for (int i = 0; i < objects.size(); i++) {
            int id = objects.get(i).getId();
            if (id > 0) {
                if (ids == null) {
                    ids = new ArrayList<>(objects.size());
                }
                ids.add(id);
            }
        }
        if (ids == null) {
            return;
        }
        Set<Integer> edited = getEditedIdsForPage(dialogId, ids);
        if (edited.isEmpty()) {
            return;
        }
        for (int i = 0; i < objects.size(); i++) {
            MessageObject object = objects.get(i);
            if (edited.contains(object.getId())) {
                object.hasHgramEditHistory = true;
            }
        }
    }

    // ------------------------------------------------------------------------------------
    // Gates
    // ------------------------------------------------------------------------------------

    /** Per-dialog-type filter. Returns {@code false} when the chat is unknown (fail closed). */
    public boolean shouldCaptureDeleted(long dialogId) {
        ensureOwner();
        if (!HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED)
                || dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
            return false;
        }
        if (DialogObject.isUserDialog(dialogId)) {
            return HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_PRIVATE);
        }
        if (!DialogObject.isChatDialog(dialogId)) {
            return false;
        }
        TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
        if (chat == null) {
            // Unknown type: saving into the wrong bucket would be a privacy leak, so fail closed.
            return false;
        }
        return ChatObject.isChannelAndNotMegaGroup(chat)
                ? HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_CHANNELS)
                : HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_GROUPS);
    }

    /** TTL, secret and E2E content is never archived through the general history. */
    private boolean shouldCaptureMessage(TLRPC.Message message) {
        if (message == null || message.id <= 0 || message instanceof TLRPC.TL_messageEmpty) {
            return false;
        }
        if (message instanceof TLRPC.TL_message_secret) {
            return false;
        }
        if (MessageObject.isEphemeral(message) || MessageObject.isEphemeralMessageId(message.id)) {
            return false;
        }
        if (message.ttl > 0 || message.ttl_period > 0 || message.destroyTime > 0) {
            return false;
        }
        if (message.media != null && message.media.ttl_seconds > 0) {
            return false;
        }
        return !MessageObject.isSecretMedia(message);
    }

    // ------------------------------------------------------------------------------------
    // Small helpers
    // ------------------------------------------------------------------------------------

    private long userId() {
        try {
            return UserConfig.getInstance(account).getClientUserId();
        } catch (Throwable t) {
            return 0;
        }
    }

    private HgramHistoryDatabase database() {
        HgramHistoryDatabase db = sharedDatabase;
        if (db == null) {
            synchronized (DB_LOCK) {
                db = sharedDatabase;
                if (db == null) {
                    db = new HgramHistoryDatabase(ApplicationLoader.applicationContext);
                    sharedDatabase = db;
                }
            }
        }
        return db;
    }

    private List<EditVersion> toUiVersions(List<HgramHistoryDatabase.EditRevision> revisions) {
        if (revisions == null || revisions.isEmpty()) {
            return Collections.emptyList();
        }
        ArrayList<EditVersion> versions = new ArrayList<>(revisions.size());
        for (HgramHistoryDatabase.EditRevision revision : revisions) {
            versions.add(new EditVersion(revision.editDate, revision.isOriginal, revision.text,
                    HgramHistoryCodec.deserializeEntities(revision.entitiesBlob),
                    revision.mediaLocalPath));
        }
        if (versions.size() > MAX_EDIT_VERSIONS_FOR_UI) {
            ArrayList<EditVersion> capped = new ArrayList<>(MAX_EDIT_VERSIONS_FOR_UI);
            capped.add(versions.get(0));
            for (int i = versions.size() - (MAX_EDIT_VERSIONS_FOR_UI - 1); i < versions.size(); i++) {
                capped.add(versions.get(i));
            }
            return capped;
        }
        return versions;
    }

    /** Restore-time validation: id must match the row, TTL/secret content never resurrects. */
    private static boolean isRestorable(TLRPC.Message message, HgramHistoryDatabase.DeletedMessage row) {
        if (message == null || row == null || message.id <= 0 || message.id != row.messageId) {
            return false;
        }
        if (message.ttl > 0 || message.ttl_period > 0 || message.destroyTime > 0) {
            return false;
        }
        if (message.media != null && message.media.ttl_seconds > 0) {
            return false;
        }
        if (message instanceof TLRPC.TL_message_secret || MessageObject.isSecretMedia(message)) {
            return false;
        }
        return true;
    }

    /**
     * Inserts one archived object into an existing page without reordering the page. Only the
     * positive-id prefix is ordered by id; trailing local/pending rows (negative ids) keep their
     * intentional position.
     */
    private static void insertGhostInOrder(ArrayList<MessageObject> objects, MessageObject ghost) {
        int positiveEnd = objects.size();
        while (positiveEnd > 0 && objects.get(positiveEnd - 1).getId() <= 0) {
            positiveEnd--;
        }
        int index = positiveEnd;
        for (int i = 0; i < positiveEnd; i++) {
            int id = objects.get(i).getId();
            if (id > 0 && id < ghost.getId()) {
                index = i;
                break;
            }
        }
        objects.add(index, ghost);
    }

    private void rememberEditId(long dialogId, int messageId) {
        Set<Integer> cache = editIds.computeIfAbsent(dialogId,
                key -> Collections.newSetFromMap(new ConcurrentHashMap<Integer, Boolean>()));
        cache.add(messageId);
    }

    private void rememberArchived(long dialogId, int messageId, String mediaPath) {
        Set<Integer> ids = archivedIds.computeIfAbsent(dialogId,
                key -> Collections.newSetFromMap(new ConcurrentHashMap<Integer, Boolean>()));
        ids.add(messageId);
        if (!TextUtils.isEmpty(mediaPath)) {
            ConcurrentHashMap<Integer, String> paths = archivedMedia.computeIfAbsent(
                    dialogId, key -> new ConcurrentHashMap<>());
            paths.put(messageId, mediaPath);
        }
    }

    private void forgetArchived(long dialogId) {
        archivedIds.remove(dialogId);
        archivedMedia.remove(dialogId);
    }

    private void forgetEditId(long dialogId, int messageId) {
        Set<Integer> cache = editIds.get(dialogId);
        if (cache != null) {
            cache.remove(messageId);
        }
    }

    private void notifyArchiveChanged(long dialogId) {
        archiveVersions.computeIfAbsent(dialogId, key -> new AtomicLong()).incrementAndGet();
        archiveVersions.computeIfAbsent(0L, key -> new AtomicLong()).incrementAndGet();
        if (listeners.isEmpty()) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            for (ArchiveChangeListener listener : listeners) {
                try {
                    listener.onArchiveChanged(dialogId);
                } catch (Throwable t) {
                    FileLog.e("HgramHistory: archive listener failed", t);
                }
            }
        });
    }

    private void markPendingDeletedInternal(ArrayList<PreparedDeleted> prepared) {
        HashMap<Long, ArrayList<Integer>> byDialog = new HashMap<>();
        for (PreparedDeleted item : prepared) {
            ArrayList<Integer> ids = byDialog.get(item.dialogId);
            if (ids == null) {
                ids = new ArrayList<>();
                byDialog.put(item.dialogId, ids);
            }
            ids.add(item.messageId);
        }
        for (HashMap.Entry<Long, ArrayList<Integer>> entry : byDialog.entrySet()) {
            putIds(pendingGhosts, entry.getKey(), entry.getValue(), PENDING_GHOST_TTL_MS);
        }
    }

    private boolean isOwnDeletion(long dialogId, int messageId) {
        return contains(ownDeletes, dialogId, messageId);
    }

    private boolean isPendingGhost(long dialogId, int messageId) {
        return contains(pendingGhosts, dialogId, messageId);
    }

    private boolean isSuppressed(long dialogId, int messageId) {
        return contains(suppressed, dialogId, messageId);
    }

    private boolean isPurged(long dialogId) {
        synchronized (idLock) {
            Long until = purgedDialogs.get(dialogId);
            if (until == null) {
                return false;
            }
            if (until < System.currentTimeMillis()) {
                purgedDialogs.remove(dialogId);
                return false;
            }
            return true;
        }
    }

    private void markPurged(long dialogId) {
        synchronized (idLock) {
            purgedDialogs.put(dialogId, System.currentTimeMillis() + PENDING_GHOST_TTL_MS);
        }
    }

    private void putIds(HashMap<Long, HashMap<Integer, Long>> target, long dialogId,
                        Collection<Integer> messageIds, long ttl) {
        if (messageIds == null || messageIds.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (idLock) {
            HashMap<Integer, Long> ids = target.get(dialogId);
            if (ids == null) {
                ids = new HashMap<>();
                target.put(dialogId, ids);
            }
            prune(ids, now);
            for (Integer messageId : messageIds) {
                if (messageId != null && messageId > 0) {
                    ids.put(messageId, now + ttl);
                }
            }
        }
    }

    private boolean contains(HashMap<Long, HashMap<Integer, Long>> source, long dialogId, int messageId) {
        if (messageId <= 0) {
            return false;
        }
        long now = System.currentTimeMillis();
        boolean allowGlobal = !isChannelDialog(dialogId);
        synchronized (idLock) {
            if (containsInternal(source.get(dialogId), messageId, now)) {
                return true;
            }
            return allowGlobal && containsInternal(source.get(0L), messageId, now);
        }
    }

    private static boolean containsInternal(HashMap<Integer, Long> ids, int messageId, long now) {
        if (ids == null) {
            return false;
        }
        prune(ids, now);
        return ids.containsKey(messageId);
    }

    private static void prune(HashMap<Integer, Long> ids, long now) {
        if (ids.isEmpty()) {
            return;
        }
        ids.entrySet().removeIf(entry -> entry.getValue() < now);
    }

    private boolean isChannelDialog(long dialogId) {
        if (!DialogObject.isChatDialog(dialogId)) {
            return false;
        }
        TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-dialogId);
        // Unknown chat: assume channel so a global id set is not reused across id spaces.
        return chat == null || ChatObject.isChannel(chat);
    }

    private void forgetPending(long dialogId) {
        synchronized (idLock) {
            pendingGhosts.remove(dialogId);
            ownDeletes.remove(dialogId);
            suppressed.remove(dialogId);
        }
    }

    private static void close(HgramHistoryMedia.PendingCopy media) {
        HgramHistoryMedia.close(media);
    }

    private static void closeAll(ArrayList<PreparedDeleted> prepared) {
        for (PreparedDeleted item : prepared) {
            close(item.media);
        }
    }

    private static void closeRevisions(ArrayList<PreparedRevision> revisions) {
        for (PreparedRevision revision : revisions) {
            close(revision.media);
        }
    }

    // ------------------------------------------------------------------------------------
    // Types
    // ------------------------------------------------------------------------------------

    public interface EditHistoryCallback {
        void onResult(List<EditVersion> versions);
    }

    public interface StorageStatsCallback {
        void onResult(StorageStats stats);
    }

    public interface ClearHistoryCallback {
        void onResult(ClearHistoryResult result);
    }

    public static final class EditVersion {
        public final long date;
        public final boolean original;
        public final String text;
        public final ArrayList<TLRPC.MessageEntity> entities;
        public final String mediaLocalPath;

        EditVersion(long date, boolean original, String text,
                    ArrayList<TLRPC.MessageEntity> entities, String mediaLocalPath) {
            this.date = date;
            this.original = original;
            this.text = text;
            this.entities = entities;
            this.mediaLocalPath = mediaLocalPath;
        }
    }

    public static final class StorageStats {
        public final long databaseBytes;
        public final long walBytes;
        public final long shmBytes;
        public final long mediaBytes;

        StorageStats(long databaseBytes, long walBytes, long shmBytes, long mediaBytes) {
            this.databaseBytes = databaseBytes;
            this.walBytes = walBytes;
            this.shmBytes = shmBytes;
            this.mediaBytes = mediaBytes;
        }

        public long getTotalBytes() {
            return databaseBytes + walBytes + shmBytes + mediaBytes;
        }
    }

    public static final class ClearHistoryResult {
        public final boolean success;
        public final int deletedMessages;
        public final int deletedRevisions;
        public final long freedBytes;

        ClearHistoryResult(boolean success, int deletedMessages, int deletedRevisions, long freedBytes) {
            this.success = success;
            this.deletedMessages = deletedMessages;
            this.deletedRevisions = deletedRevisions;
            this.freedBytes = freedBytes;
        }
    }

    /** One row loaded before deletion; built on the storage thread. */
    public static final class DeletedCandidate {
        public final TLRPC.Message message;
        public final long dialogId;
        public final long topicId;

        public DeletedCandidate(TLRPC.Message message, long dialogId, long topicId) {
            this.message = message;
            this.dialogId = dialogId;
            this.topicId = topicId;
        }
    }

    /** One pre-edit snapshot candidate; built on the storage thread. */
    public static final class EditCandidate {
        public final TLRPC.Message oldMessage;
        public final TLRPC.Message newMessage;
        public final long dialogId;
        public final boolean mediaChanged;

        public EditCandidate(TLRPC.Message oldMessage, TLRPC.Message newMessage,
                             long dialogId, boolean mediaChanged) {
            this.oldMessage = oldMessage;
            this.newMessage = newMessage;
            this.dialogId = dialogId;
            this.mediaChanged = mediaChanged;
        }
    }

    public static final class PreparedEdits {
        final long userId;
        final long dialogId;
        final ArrayList<PreparedRevision> revisions;
        /** Guarded by {@code this}; prevents a second close from a failed commit path. */
        boolean released;

        PreparedEdits(long userId, long dialogId, ArrayList<PreparedRevision> revisions) {
            this.userId = userId;
            this.dialogId = dialogId;
            this.revisions = revisions;
        }
    }

    private static final class PreparedDeleted {
        final long userId;
        final long dialogId;
        final long topicId;
        final int messageId;
        final int date;
        final long groupedId;
        final long fromId;
        final byte[] blob;
        final HgramHistoryMedia.PendingCopy media;

        PreparedDeleted(long userId, long dialogId, long topicId, TLRPC.Message message,
                        byte[] blob, HgramHistoryMedia.PendingCopy media) {
            this.userId = userId;
            this.dialogId = dialogId;
            this.topicId = topicId;
            this.messageId = message.id;
            this.date = message.date;
            this.groupedId = message.grouped_id;
            this.fromId = DialogObject.getPeerDialogId(message.from_id);
            this.blob = blob;
            this.media = media;
        }
    }

    private static final class PreparedRevision {
        final long userId;
        final long dialogId;
        final int messageId;
        final String text;
        final byte[] entitiesBlob;
        final String fingerprint;
        final long editDate;
        final long originalDate;
        final HgramHistoryMedia.PendingCopy media;

        PreparedRevision(long userId, long dialogId, int messageId, String text,
                         byte[] entitiesBlob, String fingerprint, long editDate, long originalDate,
                         HgramHistoryMedia.PendingCopy media) {
            this.userId = userId;
            this.dialogId = dialogId;
            this.messageId = messageId;
            this.text = text;
            this.entitiesBlob = entitiesBlob;
            this.fingerprint = fingerprint;
            this.editDate = editDate;
            this.originalDate = originalDate;
            this.media = media;
        }
    }
}
