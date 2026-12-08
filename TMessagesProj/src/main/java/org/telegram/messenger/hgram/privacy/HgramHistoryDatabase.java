package org.telegram.messenger.hgram.privacy;

import android.content.Context;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseCorruptException;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Isolated SQLite storage for Hgram privacy history.
 *
 * <p>The database lives in its own file ({@code hgram_history.db}) and never touches Telegram's
 * {@code cache4.db}. WAL is enabled before the first open, so readers are not blocked by the
 * background writer. All public methods are synchronous: the caller owns threading, serialization
 * of {@code TLRPC.Message}/{@code MessageEntity}, media file copying/removal and error logging.
 *
 * <p>Every history row is scoped by a stable account user id (not the 0..3 account slot), and
 * message rows are scoped by the full {@code (userId, dialogId, messageId)} key because message
 * ids are local to a channel/supergroup. The database only stores the serialized message blob and
 * media path; it never deserializes TL data and never deletes media files itself. The paths returned
 * by {@link #clearHistory(long, int)} are the caller's signal to remove the corresponding files
 * only after the cleanup transaction has committed.
 *
 * <p>All methods throw {@link android.database.SQLException} and its subclasses on database errors;
 * the caller is expected to catch them on its background queue.
 */
public final class HgramHistoryDatabase extends SQLiteOpenHelper {

    public static final String DATABASE_NAME = "hgram_history.db";
    public static final int DATABASE_VERSION = 1;

    /** Matches the 50-row page used by the history loader; kept explicit for callers. */
    public static final int DEFAULT_DELETED_PAGE_LIMIT = 50;
    /** Upper bound for one deleted-message page; prevents an accidental unbounded cursor. */
    public static final int MAX_DELETED_PAGE_LIMIT = 500;
    /**
     * SQLite on Android is commonly built with a 999-variable limit. Batched edit-presence
     * lookups are split into chunks smaller than that limit.
     */
    public static final int MAX_SQL_VARIABLES = 900;
    /**
     * Maximum number of edited message ids returned for a whole dialog. The cache used by an open
     * chat is expected to be smaller than this; specific ids can always be checked with the
     * requested-ids overload.
     */
    public static final int MAX_DIALOG_EDIT_IDS = 100_000;

    private static final String TABLE_DELETED = "deleted_messages";
    private static final String TABLE_EDITED = "edited_messages";

    private static final String SQL_CREATE_DELETED =
            "CREATE TABLE deleted_messages (" +
                    "user_id INTEGER NOT NULL, " +
                    "dialog_id INTEGER NOT NULL, " +
                    "topic_id INTEGER NOT NULL DEFAULT 0, " +
                    "message_id INTEGER NOT NULL, " +
                    "date INTEGER NOT NULL, " +
                    "delete_date INTEGER NOT NULL, " +
                    "grouped_id INTEGER NOT NULL DEFAULT 0, " +
                    "from_id INTEGER NOT NULL DEFAULT 0, " +
                    "message_blob BLOB NOT NULL, " +
                    "media_local_path TEXT, " +
                    "PRIMARY KEY (user_id, dialog_id, message_id)" +
                    ")";

    private static final String SQL_CREATE_INDEX_DEL_DIALOG_MSG =
            "CREATE INDEX idx_del_dialog_msg ON deleted_messages (user_id, dialog_id, message_id DESC)";
    private static final String SQL_CREATE_INDEX_DEL_DIALOG_TOPIC =
            "CREATE INDEX idx_del_dialog_topic ON deleted_messages (user_id, dialog_id, topic_id, message_id DESC)";
    private static final String SQL_CREATE_INDEX_DEL_DATE =
            "CREATE INDEX idx_del_date ON deleted_messages (user_id, delete_date)";

    private static final String SQL_CREATE_EDITED =
            "CREATE TABLE edited_messages (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "user_id INTEGER NOT NULL, " +
                    "dialog_id INTEGER NOT NULL, " +
                    "message_id INTEGER NOT NULL, " +
                    "edit_date INTEGER NOT NULL, " +
                    "text TEXT, " +
                    "entities_blob BLOB, " +
                    "media_local_path TEXT, " +
                    "is_original INTEGER NOT NULL DEFAULT 0, " +
                    // Added fields: identity of the stored content for atomic de-duplication,
                    // and the local save time used by retention cleanup.
                    "content_fingerprint TEXT NOT NULL DEFAULT '', " +
                    "saved_at INTEGER NOT NULL DEFAULT 0" +
                    ")";

    private static final String SQL_CREATE_INDEX_EDIT_LOOKUP =
            "CREATE INDEX idx_edit_lookup ON edited_messages (user_id, dialog_id, message_id, edit_date ASC)";
    // A message can have exactly one original snapshot. This also makes a duplicate original
    // insert harmless if a caller retries after a crash.
    private static final String SQL_CREATE_INDEX_EDIT_ORIGINAL =
            "CREATE UNIQUE INDEX idx_edit_original_unique ON edited_messages (user_id, dialog_id, message_id) WHERE is_original = 1";
    private static final String SQL_CREATE_INDEX_EDIT_SAVED =
            "CREATE INDEX idx_edit_saved_at ON edited_messages (user_id, saved_at)";

    private static final String SQL_INSERT_DELETED =
            "INSERT OR IGNORE INTO deleted_messages (" +
                    "user_id, dialog_id, topic_id, message_id, date, delete_date, grouped_id, from_id, message_blob, media_local_path" +
                    ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String SQL_SELECT_DELETED_ONE =
            "SELECT user_id, dialog_id, topic_id, message_id, date, delete_date, grouped_id, from_id, message_blob, media_local_path " +
                    "FROM deleted_messages WHERE user_id = ? AND dialog_id = ? AND message_id = ? LIMIT 1";

    /**
     * Page query with an exact topic scope. There is deliberately no "all topics" statement here:
     * topic id 0 is a real scope (non-forum dialogs and the root of a saved/mono-forum dialog), and
     * a wildcard statement is how deleted messages leak between forum topics. Callers that cannot
     * name the exact topic must not load a page at all.
     */
    private static final String SQL_SELECT_DELETED_PAGE_TOPIC =
            "SELECT user_id, dialog_id, topic_id, message_id, date, delete_date, grouped_id, from_id, message_blob, media_local_path " +
                    "FROM deleted_messages WHERE user_id = ? AND dialog_id = ? AND topic_id = ? AND message_id > ? AND message_id <= ? " +
                    "ORDER BY message_id DESC LIMIT ?";

    /** Forward archive paging: nearest rows above the cursor first, so a gap cannot hide them. */
    private static final String SQL_SELECT_DELETED_PAGE_TOPIC_ASC =
            "SELECT user_id, dialog_id, topic_id, message_id, date, delete_date, grouped_id, from_id, message_blob, media_local_path " +
                    "FROM deleted_messages WHERE user_id = ? AND dialog_id = ? AND topic_id = ? AND message_id > ? AND message_id <= ? " +
                    "ORDER BY message_id ASC LIMIT ?";

    private static final String SQL_INSERT_EDITED =
            "INSERT INTO edited_messages (" +
                    "user_id, dialog_id, message_id, edit_date, text, entities_blob, media_local_path, is_original, content_fingerprint, saved_at" +
                    ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String SQL_INSERT_EDITED_OR_IGNORE =
            "INSERT OR IGNORE INTO edited_messages (" +
                    "user_id, dialog_id, message_id, edit_date, text, entities_blob, media_local_path, is_original, content_fingerprint, saved_at" +
                    ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String SQL_SELECT_EDITS =
            "SELECT id, user_id, dialog_id, message_id, edit_date, text, entities_blob, media_local_path, " +
                    "is_original, content_fingerprint, saved_at FROM edited_messages " +
                    "WHERE user_id = ? AND dialog_id = ? AND message_id = ? " +
                    "ORDER BY is_original DESC, edit_date ASC, id ASC";

    private static final String SQL_HAS_EDIT =
            "SELECT 1 FROM edited_messages WHERE user_id = ? AND dialog_id = ? AND message_id = ? LIMIT 1";
    private static final String SQL_HAS_ORIGINAL =
            "SELECT 1 FROM edited_messages WHERE user_id = ? AND dialog_id = ? AND message_id = ? AND is_original = 1 LIMIT 1";
    private static final String SQL_LAST_EDIT =
            "SELECT content_fingerprint, text, entities_blob, media_local_path FROM edited_messages " +
                    "WHERE user_id = ? AND dialog_id = ? AND message_id = ? ORDER BY id DESC LIMIT 1";

    private static final String SQL_EDIT_IDS_IN_DIALOG =
            "SELECT DISTINCT message_id FROM edited_messages WHERE user_id = ? AND dialog_id = ? " +
                    "ORDER BY message_id DESC LIMIT ?";

    private static final String SQL_COLLECT_DELETED_MEDIA_ALL =
            "SELECT media_local_path FROM deleted_messages WHERE user_id = ?";
    private static final String SQL_COLLECT_DELETED_MEDIA_OLD =
            "SELECT media_local_path FROM deleted_messages WHERE user_id = ? AND delete_date <= ?";
    private static final String SQL_COLLECT_DELETED_MEDIA_DIALOG =
            "SELECT media_local_path FROM deleted_messages WHERE user_id = ? AND dialog_id = ?";
    private static final String SQL_COLLECT_EDITED_MEDIA_ALL =
            "SELECT media_local_path FROM edited_messages WHERE user_id = ?";
    private static final String SQL_COLLECT_EDITED_MEDIA_OLD =
            "SELECT media_local_path FROM edited_messages WHERE user_id = ? AND saved_at <= ?";
    private static final String SQL_COLLECT_EDITED_MEDIA_DIALOG =
            "SELECT media_local_path FROM edited_messages WHERE user_id = ? AND dialog_id = ?";

    private static final long SECONDS_PER_DAY = 86_400L;

    private final File databaseFile;

    public HgramHistoryDatabase(Context context) {
        super(applicationContext(context), DATABASE_NAME, null, DATABASE_VERSION);
        this.databaseFile = applicationContext(context).getDatabasePath(DATABASE_NAME);
        // Must be called before the first getWritableDatabase()/getReadableDatabase() call.
        setWriteAheadLoggingEnabled(true);
    }

    private static Context applicationContext(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("context == null");
        }
        Context applicationContext = context.getApplicationContext();
        return applicationContext != null ? applicationContext : context;
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        try {
            db.execSQL("PRAGMA synchronous=NORMAL");
        } catch (SQLiteDatabaseCorruptException e) {
            throw e;
        } catch (SQLiteException ignored) {
            // NORMAL is a performance/durability tuning hint. A device that rejects it must still
            // be able to open the history database with the platform's default sync mode.
        }
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(SQL_CREATE_DELETED);
        db.execSQL(SQL_CREATE_INDEX_DEL_DIALOG_MSG);
        db.execSQL(SQL_CREATE_INDEX_DEL_DIALOG_TOPIC);
        db.execSQL(SQL_CREATE_INDEX_DEL_DATE);

        db.execSQL(SQL_CREATE_EDITED);
        db.execSQL(SQL_CREATE_INDEX_EDIT_LOOKUP);
        db.execSQL(SQL_CREATE_INDEX_EDIT_ORIGINAL);
        db.execSQL(SQL_CREATE_INDEX_EDIT_SAVED);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Version 1 is the initial schema. Future versions must add explicit, additive migrations
        // here; this database is isolated from cache4.db and must not be recreated silently.
    }

    /**
     * Stores the first snapshot of a deleted message. Re-inserting the same
     * {@code (userId, dialogId, messageId)} is ignored, including a newer {@code mediaLocalPath},
     * so an update/delete race can never overwrite the copy that was actually saved. A snapshot
     * captured before its media was available can be completed with
     * {@link #updateDeletedMediaPath(long, long, int, String)}.
     *
     * @return {@code true} if a new row was inserted, {@code false} if the snapshot already exists.
     */
    public boolean insertDeletedMessage(DeletedMessage message) {
        if (message == null) {
            throw new IllegalArgumentException("message == null");
        }
        if (message.messageBlob == null) {
            throw new IllegalArgumentException("message.messageBlob == null");
        }
        SQLiteDatabase db = getWritableDatabase();
        SQLiteStatement statement = db.compileStatement(SQL_INSERT_DELETED);
        try {
            statement.bindLong(1, message.userId);
            statement.bindLong(2, message.dialogId);
            statement.bindLong(3, message.topicId);
            statement.bindLong(4, message.messageId);
            statement.bindLong(5, message.date);
            statement.bindLong(6, message.deleteDate > 0 ? message.deleteDate : nowSeconds());
            statement.bindLong(7, message.groupedId);
            statement.bindLong(8, message.fromId);
            statement.bindBlob(9, message.messageBlob);
            bindNullableMediaPath(statement, 10, message.mediaLocalPath);
            // executeUpdateDelete returns sqlite3_changes(): 0 when OR IGNORE kept the old row.
            return statement.executeUpdateDelete() > 0;
        } finally {
            statement.close();
        }
    }

    /** Returns one saved deleted message, or {@code null} if it was never captured. */
    public DeletedMessage getDeletedMessage(long userId, long dialogId, int messageId) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(SQL_SELECT_DELETED_ONE, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)
        })) {
            return cursor.moveToFirst() ? readDeletedMessage(cursor) : null;
        }
    }

    /**
     * Fills a media path on an existing snapshot that was captured before the file was available.
     * Never overwrites an existing path.
     *
     * @return {@code true} when a row was updated
     */
    public boolean updateDeletedMediaPath(long userId, long dialogId, int messageId, String mediaLocalPath) {
        if (mediaLocalPath == null || mediaLocalPath.isEmpty()) {
            return false;
        }
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues(1);
        values.put("media_local_path", mediaLocalPath);
        return db.update(TABLE_DELETED, values,
                "user_id = ? AND dialog_id = ? AND message_id = ? AND (media_local_path IS NULL OR media_local_path = '')",
                new String[]{Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)}) > 0;
    }

    /**
     * Loads one page of deleted messages for an exact topic scope.
     *
     * <p>{@code topicId} is compared exactly. It is never treated as a wildcard: pass the real
     * topic id for a forum topic, the saved-dialog peer id for Saved Messages / mono-forum, and
     * {@code 0} only for a dialog that is genuinely not a forum. A forum root must not call this
     * method at all (see {@link org.telegram.messenger.hgram.privacy.HgramHistoryManager}).
     *
     * @param minMessageIdExclusive  lower bound, exclusive; matches the history loader's min id.
     * @param maxMessageIdInclusive  upper bound, inclusive. A value {@code <= 0} is treated as
     *                               {@link Integer#MAX_VALUE}; this is required when loading the
     *                               bottom of a dialog where the newest message was deleted.
     * @param limit                  requested page size; {@code <= 0} uses
     *                               {@link #DEFAULT_DELETED_PAGE_LIMIT}, and values above
     *                               {@link #MAX_DELETED_PAGE_LIMIT} are capped to that maximum.
     * @return messages ordered by {@code message_id DESC}.
     */
    public List<DeletedMessage> getDeletedMessagesForTopic(long userId, long dialogId, long topicId,
                                                           int minMessageIdExclusive, int maxMessageIdInclusive,
                                                           int limit) {
        int safeLimit = limit <= 0 ? DEFAULT_DELETED_PAGE_LIMIT : Math.min(limit, MAX_DELETED_PAGE_LIMIT);
        int safeMin = Math.max(0, minMessageIdExclusive);
        int safeMax = maxMessageIdInclusive > 0 ? maxMessageIdInclusive : Integer.MAX_VALUE;
        if (safeMin >= safeMax) {
            return Collections.emptyList();
        }

        String[] args = new String[]{
                Long.toString(userId), Long.toString(dialogId), Long.toString(topicId),
                Integer.toString(safeMin), Integer.toString(safeMax), Integer.toString(safeLimit)
        };

        return queryDeletedPage(SQL_SELECT_DELETED_PAGE_TOPIC, args, safeLimit);
    }

    /**
     * Forward page: rows ordered by {@code message_id ASC}, i.e. the nearest archived rows above
     * {@code minMessageIdExclusive}. Used when an empty forward response must still deliver an
     * archive-only chunk without skipping a gap larger than one page.
     */
    public List<DeletedMessage> getDeletedMessagesForTopicAsc(long userId, long dialogId, long topicId,
                                                              int minMessageIdExclusive, int maxMessageIdInclusive,
                                                              int limit) {
        int safeLimit = limit <= 0 ? DEFAULT_DELETED_PAGE_LIMIT : Math.min(limit, MAX_DELETED_PAGE_LIMIT);
        int safeMin = Math.max(0, minMessageIdExclusive);
        int safeMax = maxMessageIdInclusive > 0 ? maxMessageIdInclusive : Integer.MAX_VALUE;
        if (safeMin >= safeMax) {
            return Collections.emptyList();
        }
        String[] args = new String[]{
                Long.toString(userId), Long.toString(dialogId), Long.toString(topicId),
                Integer.toString(safeMin), Integer.toString(safeMax), Integer.toString(safeLimit)
        };
        return queryDeletedPage(SQL_SELECT_DELETED_PAGE_TOPIC_ASC, args, safeLimit);
    }

    private List<DeletedMessage> queryDeletedPage(String sql, String[] args, int safeLimit) {
        List<DeletedMessage> result = new ArrayList<>(Math.min(safeLimit, 64));
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                result.add(readDeletedMessage(cursor));
            }
        }
        return result;
    }

    /**
     * Appends one revision atomically. The caller serializes the old message and computes a stable
     * content fingerprint; if {@link EditRevision#contentFingerprint} is empty, a fingerprint over
     * text + entities + media path is generated here. Media identity (photo/document id) should be
     * included by the caller in the fingerprint when available.
     *
     * <p>Rules:
     * <ul>
     *     <li>Only one original snapshot can exist for a scope; duplicate originals are ignored.</li>
     *     <li>The first inserted revision is promoted to original if the caller passed
     *     {@code isOriginal == false} and the scope has no rows yet.</li>
     *     <li>A non-original revision is skipped when its fingerprint equals the last stored
     *     revision's fingerprint. This is the second line of defence for repeated edit/reaction
     *     updates.</li>
     * </ul>
     *
     * @return the outcome; the row is committed before this method returns.
     */
    public EditAppendResult appendEditRevision(EditRevision revision) {
        if (revision == null) {
            throw new IllegalArgumentException("revision == null");
        }
        String fingerprint = revision.contentFingerprint;
        if (fingerprint == null || fingerprint.isEmpty()) {
            fingerprint = buildContentFingerprint(revision.text, revision.entitiesBlob, revision.mediaLocalPath);
        }
        long now = nowSeconds();
        long editDate = revision.editDate > 0 ? revision.editDate : now;

        SQLiteDatabase db = getWritableDatabase();
        EditAppendResult result;
        db.beginTransactionNonExclusive();
        try {
            if (revision.isOriginal && hasOriginal(db, revision.userId, revision.dialogId, revision.messageId)) {
                result = EditAppendResult.ORIGINAL_ALREADY_EXISTS;
            } else if (!revision.isOriginal && !hasAnyRevision(db, revision.userId, revision.dialogId, revision.messageId)) {
                // The first captured revision is the earliest snapshot this installation has.
                // Marking it original keeps the UI chronology usable even if the caller did not
                // know that this was the first capture.
                result = insertEditRevision(db, revision, editDate, now, true, fingerprint)
                        ? EditAppendResult.INSERTED : EditAppendResult.ORIGINAL_ALREADY_EXISTS;
            } else if (!revision.isOriginal) {
                String lastFingerprint = getLastFingerprint(db, revision.userId, revision.dialogId, revision.messageId);
                if (fingerprint.equals(lastFingerprint)) {
                    result = EditAppendResult.DUPLICATE_CONTENT;
                } else {
                    insertEditRevision(db, revision, editDate, now, false, fingerprint);
                    result = EditAppendResult.INSERTED;
                }
            } else {
                result = insertEditRevision(db, revision, editDate, now, true, fingerprint)
                        ? EditAppendResult.INSERTED : EditAppendResult.ORIGINAL_ALREADY_EXISTS;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return result;
    }

    /**
     * Returns all stored revisions for one message. The original snapshot (if present) is first,
     * followed by revisions in edit-date/id order. The caller owns any UI-side limit.
     */
    public List<EditRevision> getEditRevisions(long userId, long dialogId, int messageId) {
        List<EditRevision> result = new ArrayList<>(4);
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(SQL_SELECT_EDITS, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)
        })) {
            while (cursor.moveToNext()) {
                result.add(readEditRevision(cursor));
            }
        }
        return result;
    }

    /** Fast presence check for the context menu; does not load the revisions themselves. */
    public boolean hasEditHistory(long userId, long dialogId, int messageId) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(SQL_HAS_EDIT, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)
        })) {
            return cursor.moveToFirst();
        }
    }

    /**
     * Returns the subset of {@code messageIds} that has edit history in the dialog. Ids are checked
     * in chunks to stay below Android's SQLite variable limit; the result is a fresh mutable set.
     */
    public Set<Integer> getEditedMessageIds(long userId, long dialogId, Collection<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return new HashSet<>();
        }
        LinkedHashSet<Integer> uniqueIds = new LinkedHashSet<>();
        for (Integer messageId : messageIds) {
            if (messageId != null && messageId > 0) {
                uniqueIds.add(messageId);
            }
        }
        if (uniqueIds.isEmpty()) {
            return new HashSet<>();
        }

        List<Integer> ids = new ArrayList<>(uniqueIds);
        Set<Integer> result = new HashSet<>();
        SQLiteDatabase db = getReadableDatabase();
        for (int offset = 0; offset < ids.size(); offset += MAX_SQL_VARIABLES) {
            int end = Math.min(offset + MAX_SQL_VARIABLES, ids.size());
            int count = end - offset;
            StringBuilder sql = new StringBuilder(
                    "SELECT DISTINCT message_id FROM edited_messages WHERE user_id = ? AND dialog_id = ? AND message_id IN (");
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    sql.append(',');
                }
                sql.append('?');
            }
            sql.append(')');

            String[] args = new String[2 + count];
            args[0] = Long.toString(userId);
            args[1] = Long.toString(dialogId);
            for (int i = 0; i < count; i++) {
                args[2 + i] = Integer.toString(ids.get(offset + i));
            }

            try (Cursor cursor = db.rawQuery(sql.toString(), args)) {
                while (cursor.moveToNext()) {
                    result.add(cursor.getInt(0));
                }
            }
        }
        return result;
    }

    /**
     * Loads edited message ids for a whole dialog, newest first, capped at
     * {@link #MAX_DIALOG_EDIT_IDS}. Use the requested-ids overload for a strict answer about ids
     * that may fall outside the cap.
     */
    public Set<Integer> getEditedMessageIds(long userId, long dialogId) {
        Set<Integer> result = new HashSet<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.rawQuery(SQL_EDIT_IDS_IN_DIALOG, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(MAX_DIALOG_EDIT_IDS)
        })) {
            while (cursor.moveToNext()) {
                result.add(cursor.getInt(0));
            }
        }
        return result;
    }

    /**
     * Deletes history for one stable account user id. {@code olderThanDays == 0} removes all rows
     * for the account; a positive value removes rows saved before the cutoff. The transaction is
     * committed before the result is returned. The returned media paths are only hints for the
     * caller to delete files; no file operation happens here. VACUUM is intentionally separate and
     * must be invoked by the caller outside of any transaction.
     */
    public CleanupResult clearHistory(long userId, int olderThanDays) {
        if (olderThanDays < 0) {
            throw new IllegalArgumentException("olderThanDays < 0");
        }
        long cutoff = olderThanDays == 0 ? 0 : nowSeconds() - olderThanDays * SECONDS_PER_DAY;
        SQLiteDatabase db = getWritableDatabase();
        LinkedHashSet<String> mediaPaths = new LinkedHashSet<>();
        int deletedMessageCount = 0;
        int deletedRevisionCount = 0;

        db.beginTransactionNonExclusive();
        try {
            if (olderThanDays == 0) {
                collectMediaPaths(db, SQL_COLLECT_DELETED_MEDIA_ALL, new String[]{Long.toString(userId)}, mediaPaths);
                collectMediaPaths(db, SQL_COLLECT_EDITED_MEDIA_ALL, new String[]{Long.toString(userId)}, mediaPaths);
                deletedMessageCount = db.delete(TABLE_DELETED, "user_id = ?", new String[]{Long.toString(userId)});
                deletedRevisionCount = db.delete(TABLE_EDITED, "user_id = ?", new String[]{Long.toString(userId)});
            } else {
                String[] args = {Long.toString(userId), Long.toString(cutoff)};
                collectMediaPaths(db, SQL_COLLECT_DELETED_MEDIA_OLD, args, mediaPaths);
                collectMediaPaths(db, SQL_COLLECT_EDITED_MEDIA_OLD, args, mediaPaths);
                deletedMessageCount = db.delete(TABLE_DELETED, "user_id = ? AND delete_date <= ?", args);
                deletedRevisionCount = db.delete(TABLE_EDITED, "user_id = ? AND saved_at <= ?", args);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return new CleanupResult(deletedMessageCount, deletedRevisionCount, new ArrayList<>(mediaPaths));
    }

    /**
     * Removes every archived row for one dialog scope. Used for an explicit per-dialog purge
     * (verified kick/ban with the "keep after kick" option disabled). Media paths are returned
     * after the transaction commits; the caller deletes the files.
     *
     * <p>Both tables are handled in one transaction so a crash cannot leave deleted-message rows
     * without their edit revisions (or vice versa).
     */
    public CleanupResult clearDialog(long userId, long dialogId) {
        SQLiteDatabase db = getWritableDatabase();
        LinkedHashSet<String> mediaPaths = new LinkedHashSet<>();
        String[] args = {Long.toString(userId), Long.toString(dialogId)};
        int deletedMessageCount = 0;
        int deletedRevisionCount = 0;

        db.beginTransactionNonExclusive();
        try {
            collectMediaPaths(db, SQL_COLLECT_DELETED_MEDIA_DIALOG, args, mediaPaths);
            collectMediaPaths(db, SQL_COLLECT_EDITED_MEDIA_DIALOG, args, mediaPaths);
            deletedMessageCount = db.delete(TABLE_DELETED, "user_id = ? AND dialog_id = ?", args);
            deletedRevisionCount = db.delete(TABLE_EDITED, "user_id = ? AND dialog_id = ?", args);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return new CleanupResult(deletedMessageCount, deletedRevisionCount, new ArrayList<>(mediaPaths));
    }

    /**
     * Returns the size of the database file plus its WAL and SHM sidecars. Media directory size is
     * intentionally not included; the manager owns media storage accounting.
     */
    public DatabaseSize getDatabaseSize() {
        long databaseBytes = databaseFile.length();
        long walBytes = new File(databaseFile.getPath() + "-wal").length();
        long shmBytes = new File(databaseFile.getPath() + "-shm").length();
        return new DatabaseSize(databaseBytes, walBytes, shmBytes);
    }

    /**
     * Runs VACUUM synchronously. The caller must invoke this only after
     * {@link #clearHistory(long, int)} has committed and outside any transaction; SQLite cannot
     * run VACUUM inside a transaction. Do not call this on the UI thread.
     */
    public void vacuum() {
        SQLiteDatabase db = getWritableDatabase();
        if (db.inTransaction()) {
            throw new IllegalStateException("VACUUM must run outside a transaction");
        }
        db.execSQL("VACUUM");
    }

    private boolean hasOriginal(SQLiteDatabase db, long userId, long dialogId, int messageId) {
        try (Cursor cursor = db.rawQuery(SQL_HAS_ORIGINAL, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)
        })) {
            return cursor.moveToFirst();
        }
    }

    private boolean hasAnyRevision(SQLiteDatabase db, long userId, long dialogId, int messageId) {
        try (Cursor cursor = db.rawQuery(SQL_HAS_EDIT, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)
        })) {
            return cursor.moveToFirst();
        }
    }

    private String getLastFingerprint(SQLiteDatabase db, long userId, long dialogId, int messageId) {
        try (Cursor cursor = db.rawQuery(SQL_LAST_EDIT, new String[]{
                Long.toString(userId), Long.toString(dialogId), Integer.toString(messageId)
        })) {
            if (!cursor.moveToFirst()) {
                return null;
            }
            String stored = cursor.isNull(0) ? null : cursor.getString(0);
            if (stored != null && !stored.isEmpty()) {
                return stored;
            }
            // Defensive fallback for rows written by an older schema/beta without a fingerprint.
            String text = cursor.isNull(1) ? null : cursor.getString(1);
            byte[] entitiesBlob = cursor.isNull(2) ? null : cursor.getBlob(2);
            String mediaPath = cursor.isNull(3) ? null : cursor.getString(3);
            return buildContentFingerprint(text, entitiesBlob, mediaPath);
        }
    }

    private boolean insertEditRevision(SQLiteDatabase db, EditRevision revision, long editDate, long savedAt,
                                       boolean isOriginal, String fingerprint) {
        SQLiteStatement statement = db.compileStatement(
                isOriginal ? SQL_INSERT_EDITED_OR_IGNORE : SQL_INSERT_EDITED);
        try {
            statement.bindLong(1, revision.userId);
            statement.bindLong(2, revision.dialogId);
            statement.bindLong(3, revision.messageId);
            // An auto-promoted original is the message state before the edit, so its date is the
            // message creation date, not the edit date. Explicit originals keep their own date.
            statement.bindLong(4, isOriginal && revision.originalDate > 0 ? revision.originalDate : editDate);
            bindNullableText(statement, 5, revision.text);
            bindNullableBlob(statement, 6, revision.entitiesBlob);
            bindNullableMediaPath(statement, 7, revision.mediaLocalPath);
            statement.bindLong(8, isOriginal ? 1 : 0);
            statement.bindString(9, fingerprint);
            statement.bindLong(10, savedAt);
            if (isOriginal) {
                // The partial unique index keeps exactly one original even if another writer
                // inserted it after our presence check.
                return statement.executeUpdateDelete() > 0;
            }
            if (statement.executeInsert() == -1) {
                throw new SQLiteException("Failed to insert edit revision");
            }
            return true;
        } finally {
            statement.close();
        }
    }

    private static void collectMediaPaths(SQLiteDatabase db, String sql, String[] args, Set<String> out) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                if (!cursor.isNull(0)) {
                    String path = cursor.getString(0);
                    if (path != null && !path.isEmpty()) {
                        out.add(path);
                    }
                }
            }
        }
    }

    private static DeletedMessage readDeletedMessage(Cursor cursor) {
        DeletedMessage message = new DeletedMessage();
        message.userId = cursor.getLong(0);
        message.dialogId = cursor.getLong(1);
        message.topicId = cursor.getLong(2);
        message.messageId = cursor.getInt(3);
        message.date = cursor.getLong(4);
        message.deleteDate = cursor.getLong(5);
        message.groupedId = cursor.getLong(6);
        message.fromId = cursor.getLong(7);
        message.messageBlob = cursor.getBlob(8);
        message.mediaLocalPath = cursor.isNull(9) ? null : cursor.getString(9);
        return message;
    }

    private static EditRevision readEditRevision(Cursor cursor) {
        EditRevision revision = new EditRevision();
        revision.id = cursor.getLong(0);
        revision.userId = cursor.getLong(1);
        revision.dialogId = cursor.getLong(2);
        revision.messageId = cursor.getInt(3);
        revision.editDate = cursor.getLong(4);
        revision.text = cursor.isNull(5) ? null : cursor.getString(5);
        revision.entitiesBlob = cursor.isNull(6) ? null : cursor.getBlob(6);
        revision.mediaLocalPath = cursor.isNull(7) ? null : cursor.getString(7);
        revision.isOriginal = cursor.getInt(8) != 0;
        revision.contentFingerprint = cursor.isNull(9) ? null : cursor.getString(9);
        revision.savedAt = cursor.getLong(10);
        return revision;
    }

    private static void bindNullableText(SQLiteStatement statement, int index, String value) {
        if (value == null) {
            statement.bindNull(index);
        } else {
            statement.bindString(index, value);
        }
    }

    private static void bindNullableBlob(SQLiteStatement statement, int index, byte[] value) {
        if (value == null) {
            statement.bindNull(index);
        } else {
            statement.bindBlob(index, value);
        }
    }

    private static void bindNullableMediaPath(SQLiteStatement statement, int index, String value) {
        if (value == null || value.isEmpty()) {
            statement.bindNull(index);
        } else {
            statement.bindString(index, value);
        }
    }

    private static long nowSeconds() {
        return System.currentTimeMillis() / 1000L;
    }

    /**
     * Builds a stable SHA-256 fingerprint over message text, serialized entities and an optional
     * media identity. Callers that have a photo/document id should pass it as {@code mediaIdentity}
     * instead of (or in addition to) the local path, so a copied file with a new path does not look
     * like a new revision.
     */
    public static String buildContentFingerprint(String text, byte[] entitiesBlob, String mediaIdentity) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String normalizedText = text == null || text.isEmpty() ? null : text;
            updateDigestPart(digest, normalizedText == null ? null : normalizedText.getBytes(StandardCharsets.UTF_8));
            byte[] normalizedEntities = entitiesBlob == null || entitiesBlob.length == 0 ? null : entitiesBlob;
            updateDigestPart(digest, normalizedEntities);
            String normalizedMedia = mediaIdentity == null || mediaIdentity.isEmpty() ? null : mediaIdentity;
            updateDigestPart(digest, normalizedMedia == null ? null : normalizedMedia.getBytes(StandardCharsets.UTF_8));
            return toHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static void updateDigestPart(MessageDigest digest, byte[] value) {
        if (value == null) {
            digest.update((byte) 0);
            return;
        }
        digest.update((byte) 1);
        int length = value.length;
        digest.update((byte) (length >>> 24));
        digest.update((byte) (length >>> 16));
        digest.update((byte) (length >>> 8));
        digest.update((byte) length);
        digest.update(value);
    }

    private static String toHex(byte[] bytes) {
        final char[] hex = "0123456789abcdef".toCharArray();
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xFF;
            result[i * 2] = hex[value >>> 4];
            result[i * 2 + 1] = hex[value & 0x0F];
        }
        return new String(result);
    }

    /** Outcome of {@link #appendEditRevision(EditRevision)}. */
    public enum EditAppendResult {
        /** A new revision row was committed. */
        INSERTED,
        /** The fingerprint matches the last stored revision; nothing was written. */
        DUPLICATE_CONTENT,
        /** The requested original already exists; the first original is preserved. */
        ORIGINAL_ALREADY_EXISTS
    }

    /** Snapshot of a deleted message. */
    public static final class DeletedMessage {
        public long userId;
        public long dialogId;
        /**
         * Exact scope: forum topic id, saved-dialog peer id (Saved Messages / mono-forum) or 0 for
         * a non-forum dialog. Never a wildcard.
         */
        public long topicId;
        public int messageId;
        public long date;
        public long deleteDate;
        public long groupedId;
        public long fromId;
        public byte[] messageBlob;
        public String mediaLocalPath;

        public DeletedMessage() {
        }

        public DeletedMessage(long userId, long dialogId, long topicId, int messageId, long date,
                              long deleteDate, long groupedId, long fromId, byte[] messageBlob,
                              String mediaLocalPath) {
            this.userId = userId;
            this.dialogId = dialogId;
            this.topicId = topicId;
            this.messageId = messageId;
            this.date = date;
            this.deleteDate = deleteDate;
            this.groupedId = groupedId;
            this.fromId = fromId;
            this.messageBlob = messageBlob;
            this.mediaLocalPath = mediaLocalPath;
        }
    }

    /** One stored edit revision, including the original snapshot. */
    public static final class EditRevision {
        /** Database row id; {@code 0} for an input object that has not been inserted yet. */
        public long id;
        public long userId;
        public long dialogId;
        public int messageId;
        public long editDate;
        public String text;
        public byte[] entitiesBlob;
        public String mediaLocalPath;
        public boolean isOriginal;
        /** Stable content identity used for de-duplication. */
        public String contentFingerprint;
        /**
         * Date to show for an auto-promoted original (normally the message creation date). Ignored
         * for non-original revisions and for explicitly inserted originals that already carry
         * {@link #editDate}. Not read back from the database.
         */
        public long originalDate;
        /** Local save time in seconds; ignored on insert and filled on read. */
        public long savedAt;

        public EditRevision() {
        }

        public EditRevision(long userId, long dialogId, int messageId, long editDate, String text,
                            byte[] entitiesBlob, String mediaLocalPath, boolean isOriginal,
                            String contentFingerprint) {
            this.userId = userId;
            this.dialogId = dialogId;
            this.messageId = messageId;
            this.editDate = editDate;
            this.text = text;
            this.entitiesBlob = entitiesBlob;
            this.mediaLocalPath = mediaLocalPath;
            this.isOriginal = isOriginal;
            this.contentFingerprint = contentFingerprint;
        }
    }

    /** Result of a committed cleanup. */
    public static final class CleanupResult {
        public final int deletedMessageCount;
        public final int deletedRevisionCount;
        /** Distinct, non-empty media paths belonging to the rows that were removed. */
        public final List<String> mediaLocalPaths;

        private CleanupResult(int deletedMessageCount, int deletedRevisionCount, List<String> mediaLocalPaths) {
            this.deletedMessageCount = deletedMessageCount;
            this.deletedRevisionCount = deletedRevisionCount;
            this.mediaLocalPaths = Collections.unmodifiableList(mediaLocalPaths);
        }
    }

    /** Size of the database file and its WAL/SHM sidecars, in bytes. */
    public static final class DatabaseSize {
        public final long databaseBytes;
        public final long walBytes;
        public final long shmBytes;

        private DatabaseSize(long databaseBytes, long walBytes, long shmBytes) {
            this.databaseBytes = databaseBytes;
            this.walBytes = walBytes;
            this.shmBytes = shmBytes;
        }

        public long getTotalBytes() {
            return databaseBytes + walBytes + shmBytes;
        }
    }
}
