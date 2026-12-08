package org.telegram.messenger.hgram.privacy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * Focused regression coverage for the isolated history database. These are real Robolectric
 * SQLite tests, not mocks: schema creation, WAL configuration, content de-duplication and cleanup
 * SQL all execute through Android's SQLiteDatabase.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class HgramHistoryDatabaseTest {

    private static final long SECONDS_PER_DAY = 86_400L;
    private static final long USER_A = 9_000_000_001L;
    private static final long USER_B = 9_000_000_002L;
    private static final long DIALOG_A = -1_000_000_000_001L;
    private static final long DIALOG_B = -1_000_000_000_002L;
    private static final long TOPIC_A = 4_294_967_297L;
    private static final long TOPIC_B = 4_294_967_298L;

    private Context context;
    private HgramHistoryDatabase database;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        deleteDatabaseFiles();
        database = new HgramHistoryDatabase(context);
    }

    @After
    public void tearDown() {
        if (database != null) {
            database.close();
            database = null;
        }
        deleteDatabaseFiles();
    }

    private void deleteDatabaseFiles() {
        context.deleteDatabase(HgramHistoryDatabase.DATABASE_NAME);
        final File databaseFile = context.getDatabasePath(HgramHistoryDatabase.DATABASE_NAME);
        new File(databaseFile.getPath() + "-wal").delete();
        new File(databaseFile.getPath() + "-shm").delete();
        new File(databaseFile.getPath() + "-journal").delete();
    }

    private static HgramHistoryDatabase.DeletedMessage deleted(long userId, long dialogId,
                                                               long topicId, int messageId,
                                                               long deleteDate, String mediaPath) {
        return new HgramHistoryDatabase.DeletedMessage(
                userId, dialogId, topicId, messageId, deleteDate, deleteDate,
                0L, 0L, new byte[]{(byte) messageId}, mediaPath);
    }

    private static HgramHistoryDatabase.EditRevision edit(long userId, long dialogId, int messageId,
                                                          long editDate, String text,
                                                          boolean original, String fingerprint) {
        return new HgramHistoryDatabase.EditRevision(
                userId, dialogId, messageId, editDate, text, null, null, original, fingerprint);
    }

    private static HgramHistoryDatabase.EditRevision editWithMedia(long userId, long dialogId,
                                                                    int messageId, long editDate,
                                                                    String text, boolean original,
                                                                    String fingerprint,
                                                                    String mediaPath) {
        final HgramHistoryDatabase.EditRevision revision = edit(
                userId, dialogId, messageId, editDate, text, original, fingerprint);
        revision.mediaLocalPath = mediaPath;
        return revision;
    }

    @Test
    public void sameSecondRevisionsKeepOriginalOrderAndDedupe() {
        final long dialogId = DIALOG_A;
        final int messageId = 77;

        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(edit(USER_A, dialogId, messageId,
                        1_000L, "v1", true, "fp-v1")));
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(edit(USER_A, dialogId, messageId,
                        1_000L, "v2", false, "fp-v2")));
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(edit(USER_A, dialogId, messageId,
                        1_000L, "v3", false, "fp-v3")));

        List<HgramHistoryDatabase.EditRevision> revisions =
                database.getEditRevisions(USER_A, dialogId, messageId);
        assertEquals(3, revisions.size());
        assertTrue(revisions.get(0).isOriginal);
        assertEquals("v1", revisions.get(0).text);
        assertEquals("v2", revisions.get(1).text);
        assertEquals("v3", revisions.get(2).text);

        assertEquals(HgramHistoryDatabase.EditAppendResult.DUPLICATE_CONTENT,
                database.appendEditRevision(edit(USER_A, dialogId, messageId,
                        1_000L, "v3", false, "fp-v3")));
        assertEquals(3, database.getEditRevisions(USER_A, dialogId, messageId).size());

        assertEquals(HgramHistoryDatabase.EditAppendResult.ORIGINAL_ALREADY_EXISTS,
                database.appendEditRevision(edit(USER_A, dialogId, messageId,
                        1_000L, "v1-replacement", true, "fp-v1-replacement")));
        revisions = database.getEditRevisions(USER_A, dialogId, messageId);
        assertEquals(3, revisions.size());
        assertEquals("v1", revisions.get(0).text);

        assertTrue(database.hasEditHistory(USER_A, dialogId, messageId));
        assertTrue(database.getEditedMessageIds(USER_A, dialogId,
                Arrays.asList(messageId, 999)).contains(messageId));

        final int autoPromotedId = 78;
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(edit(USER_A, dialogId, autoPromotedId,
                        1_000L, "first", false, "fp-first")));
        final List<HgramHistoryDatabase.EditRevision> promoted =
                database.getEditRevisions(USER_A, dialogId, autoPromotedId);
        assertEquals(1, promoted.size());
        assertTrue(promoted.get(0).isOriginal);
        assertEquals("first", promoted.get(0).text);
    }

    @Test
    public void mediaPathBackfillIsWriteOnce() {
        final int messageId = 55;
        assertTrue(database.insertDeletedMessage(
                deleted(USER_A, DIALOG_A, TOPIC_A, messageId,
                        1_700_000_000L, null)));

        assertTrue(database.updateDeletedMediaPath(
                USER_A, DIALOG_A, messageId, "/media/backfilled"));
        assertEquals("/media/backfilled",
                database.getDeletedMessage(USER_A, DIALOG_A, messageId).mediaLocalPath);

        assertFalse(database.updateDeletedMediaPath(
                USER_A, DIALOG_A, messageId, "/media/replacement"));
        assertEquals("/media/backfilled",
                database.getDeletedMessage(USER_A, DIALOG_A, messageId).mediaLocalPath);
    }

    @Test
    public void stableAccountDialogAnd64BitTopicScopesAreIsolated() {
        assertTrue(database.insertDeletedMessage(
                deleted(USER_A, DIALOG_A, TOPIC_A, 7, 1_700_000_000L, "/media/a")));
        assertTrue(database.insertDeletedMessage(
                deleted(USER_B, DIALOG_A, TOPIC_A, 7, 1_700_000_000L, "/media/b")));
        assertTrue(database.insertDeletedMessage(
                deleted(USER_A, DIALOG_B, TOPIC_A, 7, 1_700_000_000L, "/media/c")));
        assertTrue(database.insertDeletedMessage(
                deleted(USER_A, DIALOG_A, TOPIC_B, 8, 1_700_000_000L, "/media/d")));

        assertFalse(database.insertDeletedMessage(
                deleted(USER_A, DIALOG_A, TOPIC_A, 7, 1_800_000_000L, "/media/duplicate")));

        final List<HgramHistoryDatabase.DeletedMessage> topicA = database
                .getDeletedMessagesForTopic(USER_A, DIALOG_A, TOPIC_A,
                        0, Integer.MAX_VALUE, 50);
        assertEquals(1, topicA.size());
        assertEquals(7, topicA.get(0).messageId);
        assertEquals(TOPIC_A, topicA.get(0).topicId);
        assertEquals("/media/a", topicA.get(0).mediaLocalPath);

        final List<HgramHistoryDatabase.DeletedMessage> topicAAsc = database
                .getDeletedMessagesForTopicAsc(USER_A, DIALOG_A, TOPIC_A,
                        0, Integer.MAX_VALUE, 50);
        assertEquals(1, topicAAsc.size());
        assertEquals(7, topicAAsc.get(0).messageId);

        final List<HgramHistoryDatabase.DeletedMessage> topicB = database
                .getDeletedMessagesForTopic(USER_A, DIALOG_A, TOPIC_B,
                        0, Integer.MAX_VALUE, 50);
        assertEquals(1, topicB.size());
        assertEquals(8, topicB.get(0).messageId);
        assertEquals(TOPIC_B, topicB.get(0).topicId);

        final List<HgramHistoryDatabase.DeletedMessage> otherDialog = database
                .getDeletedMessagesForTopic(USER_A, DIALOG_B, TOPIC_A,
                        0, Integer.MAX_VALUE, 50);
        assertEquals(1, otherDialog.size());
        assertEquals("/media/c", otherDialog.get(0).mediaLocalPath);

        final List<HgramHistoryDatabase.DeletedMessage> otherAccount = database
                .getDeletedMessagesForTopic(USER_B, DIALOG_A, TOPIC_A,
                        0, Integer.MAX_VALUE, 50);
        assertEquals(1, otherAccount.size());
        assertEquals("/media/b", otherAccount.get(0).mediaLocalPath);

        assertTrue(database.getDeletedMessagesForTopic(USER_A, DIALOG_A, 0,
                0, Integer.MAX_VALUE, 50).isEmpty());
        assertNotNull(database.getDeletedMessage(USER_A, DIALOG_A, 7));
        assertNull(database.getDeletedMessage(USER_A, DIALOG_B, 8));
    }

    @Test
    public void clearHistorySeparatesOldFromAllAndKeepsOtherAccounts() {
        final long now = System.currentTimeMillis() / 1000L;
        final long old = now - 31L * SECONDS_PER_DAY;
        final long recent = now - 1L * SECONDS_PER_DAY;
        final long dialogId = DIALOG_A;
        final long topicId = TOPIC_A;

        assertTrue(database.insertDeletedMessage(
                deleted(USER_A, dialogId, topicId, 1, old, "/media/old")));
        assertTrue(database.insertDeletedMessage(
                deleted(USER_A, dialogId, topicId, 2, recent, "/media/recent")));
        assertTrue(database.insertDeletedMessage(
                deleted(USER_B, dialogId, topicId, 1, old, "/media/other")));

        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(editWithMedia(USER_A, dialogId, 10,
                        100L, "old-v1", true, "old-fp1", "/media/edit-old")));
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(editWithMedia(USER_A, dialogId, 10,
                        200L, "old-v2", false, "old-fp2", "/media/edit-old")));
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(editWithMedia(USER_A, dialogId, 11,
                        300L, "recent-v1", true, "recent-fp1", "/media/edit-recent")));
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(editWithMedia(USER_A, dialogId, 11,
                        400L, "recent-v2", false, "recent-fp2", "/media/edit-recent")));
        assertEquals(HgramHistoryDatabase.EditAppendResult.INSERTED,
                database.appendEditRevision(edit(USER_B, dialogId, 10,
                        100L, "other-v1", true, "other-fp1")));

        final SQLiteDatabase sql = database.getWritableDatabase();
        final ContentValues oldSave = new ContentValues(1);
        oldSave.put("saved_at", old);
        assertEquals(2, sql.update("edited_messages", oldSave,
                "user_id = ? AND message_id = ?",
                new String[]{Long.toString(USER_A), "10"}));

        final HgramHistoryDatabase.CleanupResult older =
                database.clearHistory(USER_A, 30);
        assertEquals(1, older.deletedMessageCount);
        assertEquals(2, older.deletedRevisionCount);
        assertTrue(older.mediaLocalPaths.contains("/media/old"));
        assertTrue(older.mediaLocalPaths.contains("/media/edit-old"));
        assertFalse(older.mediaLocalPaths.contains("/media/recent"));
        assertFalse(older.mediaLocalPaths.contains("/media/other"));

        assertNull(database.getDeletedMessage(USER_A, dialogId, 1));
        assertNotNull(database.getDeletedMessage(USER_A, dialogId, 2));
        assertTrue(database.getEditRevisions(USER_A, dialogId, 10).isEmpty());
        assertEquals(2, database.getEditRevisions(USER_A, dialogId, 11).size());
        assertNotNull(database.getDeletedMessage(USER_B, dialogId, 1));
        assertEquals(1, database.getEditRevisions(USER_B, dialogId, 10).size());

        final HgramHistoryDatabase.CleanupResult all = database.clearHistory(USER_A, 0);
        assertEquals(1, all.deletedMessageCount);
        assertEquals(2, all.deletedRevisionCount);
        assertTrue(all.mediaLocalPaths.contains("/media/recent"));
        assertTrue(all.mediaLocalPaths.contains("/media/edit-recent"));
        assertFalse(all.mediaLocalPaths.contains("/media/other"));

        assertNull(database.getDeletedMessage(USER_A, dialogId, 2));
        assertTrue(database.getEditRevisions(USER_A, dialogId, 11).isEmpty());
        assertNotNull(database.getDeletedMessage(USER_B, dialogId, 1));
        assertEquals(1, database.getEditRevisions(USER_B, dialogId, 10).size());
    }
}
