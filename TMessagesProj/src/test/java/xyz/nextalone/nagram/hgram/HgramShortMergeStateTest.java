package xyz.nextalone.nagram.hgram;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Pure state tests: no Android context, preferences, views or devices are involved. */
public class HgramShortMergeStateTest {
    private static final int MAX_CHARS = HgramShortMessageMerger.DEFAULT_MAX_CHARS;
    private static final int MAX_WORDS = HgramShortMessageMerger.DEFAULT_MAX_WORDS;
    private static final int MAX_WINDOW = HgramShortMessageMerger.DEFAULT_MAX_WINDOW_SECONDS;
    private static final int MAX_CHAIN = HgramShortMessageMerger.DEFAULT_MAX_CHAIN_SIZE;

    private HgramShortMessageMerger.Entry entry(int id, int date, String text,
                                                  boolean outgoing, boolean read) {
        return new HgramShortMessageMerger.Entry(id, date, 1,
                outgoing ? Long.MIN_VALUE : 7L, text, true, outgoing, read);
    }

    private List<HgramShortMessageMerger.Entry> entries(boolean newestRead, boolean oldestRead) {
        return Arrays.asList(
                entry(3, 300, "third", true, newestRead),
                entry(2, 200, "second", true, false),
                entry(1, 100, "first", true, oldestRead));
    }

    private List<HgramShortMessageMerger.Entry> allReadEntries() {
        return Arrays.asList(
                entry(3, 300, "third", true, true),
                entry(2, 200, "second", true, true),
                entry(1, 100, "first", true, true));
    }

    private HgramShortMergeState.RebuildResult rebuild(HgramShortMergeState state,
                                                       List<HgramShortMessageMerger.Entry> entries) {
        return state.rebuild(entries, MAX_CHARS, MAX_WORDS, MAX_WINDOW, MAX_CHAIN, true, true);
    }

    @Test
    public void anchorKeyAndHiddenMembersStayStable() {
        final HgramShortMergeState state = new HgramShortMergeState();
        state.setConversation(HgramShortMergeState.conversationKey(2, -100, 9));
        rebuild(state, entries(false, true));

        final HgramShortMessageMerger.Chain chain = state.chainFor(3);
        assertEquals(3, chain.anchorId);
        assertEquals(1, chain.key);
        assertEquals(Arrays.asList(1, 2, 3), chain.ids);
        assertSame(chain, state.chainFor(1));
        assertSame(chain, state.chainFor(2));
        assertFalse(state.shouldHide(3, true));
        assertTrue(state.shouldHide(2, true));
        assertTrue(state.shouldHide(1, true));
        assertFalse(state.shouldHide(2, false));
        assertNull(state.displayChain(2, false));

        assertTrue(state.toggle(chain));
        assertTrue(state.isExpanded(chain));
        assertFalse(state.shouldHide(2, true));
        assertSame(chain, state.displayChain(2, true));
        assertFalse(state.toggle(chain));
        assertTrue(state.shouldHide(2, true));
    }

    @Test
    public void expansionSurvivesReadOnlySnapshotsAndRebuilds() {
        final HgramShortMergeState state = new HgramShortMergeState();
        rebuild(state, entries(false, true));
        final HgramShortMessageMerger.Chain before = state.chainFor(3);
        assertEquals(2, before.readState());
        assertTrue(state.toggle(before));

        final Map<Integer, HgramShortMergeState.ReadState> read = new HashMap<>();
        for (int id : before.ids) read.put(id, new HgramShortMergeState.ReadState(true, true));
        final HgramShortMergeState.ReadResult update = state.applyRead(read);
        assertEquals(1, update.changedKeys.size());
        assertTrue(update.changedKeys.contains(before.key));

        final HgramShortMessageMerger.Chain after = state.chainFor(3);
        assertEquals(3, after.readState());
        assertEquals(before.anchorId, after.anchorId);
        assertEquals(before.key, after.key);
        assertEquals(before.ids, after.ids);
        assertEquals(before.text, after.text);
        assertSame(after, state.chainFor(1));
        assertSame(after, state.chainFor(2));
        assertTrue(state.isExpanded(after));

        final HgramShortMergeState.RebuildResult rebuilt = rebuild(state, allReadEntries());
        assertFalse(rebuilt.contentChanged);
        assertFalse(rebuilt.readChanged);
        assertTrue(rebuilt.dissolvedAnchors.isEmpty());
        assertTrue(state.isExpanded(state.chainFor(3)));
        assertFalse(state.shouldHide(2, true));
    }

    @Test
    public void readOnlyRebuildKeepsExpansionAndChangesOnlyReadSignature() {
        final HgramShortMergeState state = new HgramShortMergeState();
        rebuild(state, entries(false, true));
        final HgramShortMessageMerger.Chain before = state.chainFor(3);
        assertTrue(state.toggle(before));

        final HgramShortMergeState.RebuildResult update = rebuild(state, allReadEntries());
        assertFalse(update.contentChanged);
        assertTrue(update.readChanged);
        assertTrue(update.dissolvedAnchors.isEmpty());
        final HgramShortMessageMerger.Chain after = state.chainFor(3);
        assertEquals(before.anchorId, after.anchorId);
        assertEquals(before.key, after.key);
        assertEquals(before.ids, after.ids);
        assertEquals(before.text, after.text);
        assertEquals(3, after.readState());
        assertTrue(state.isExpanded(after));
        assertFalse(state.shouldHide(2, true));
    }

    @Test
    public void incompleteReadSnapshotDoesNotPartiallyUpdateAChain() {
        final HgramShortMergeState state = new HgramShortMergeState();
        rebuild(state, entries(false, true));
        final HgramShortMessageMerger.Chain before = state.chainFor(3);

        final Map<Integer, HgramShortMergeState.ReadState> incomplete = new HashMap<>();
        incomplete.put(1, new HgramShortMergeState.ReadState(true, true));
        incomplete.put(2, new HgramShortMergeState.ReadState(true, true));
        assertTrue(state.applyRead(incomplete).changedKeys.isEmpty());
        assertSame(before, state.chainFor(3));
        assertEquals(2, before.readState());
    }

    @Test
    public void selectionDefersReadAndFlushPreservesExpansion() {
        final HgramShortMergeState state = new HgramShortMergeState();
        rebuild(state, entries(false, true));
        final HgramShortMessageMerger.Chain before = state.chainFor(3);
        assertTrue(state.toggle(before));

        assertFalse(state.requestReadRefresh(true));
        assertTrue(state.hasPendingRead());
        assertSame(before, state.chainFor(3));
        assertEquals(2, before.readState());
        assertTrue(state.isExpanded(before));

        assertTrue(state.flushPendingRead());
        assertFalse(state.flushPendingRead());
        assertFalse(state.hasPendingRead());
        final Map<Integer, HgramShortMergeState.ReadState> read = new HashMap<>();
        for (int id : before.ids) read.put(id, new HgramShortMergeState.ReadState(true, true));
        assertTrue(state.applyRead(read).changedKeys.contains(before.key));
        assertEquals(3, state.chainFor(3).readState());
        assertTrue(state.isExpanded(state.chainFor(3)));
        assertFalse(state.shouldHide(1, true));
    }

    @Test
    public void compactSecretAndBroadcastChannelContextsAreExcluded() {
        assertTrue(HgramShortMergeState.isContextAllowed(true, false, false, true, false, false, false));
        assertFalse(HgramShortMergeState.isContextAllowed(false, false, false, true, false, false, false));
        assertFalse(HgramShortMergeState.isContextAllowed(true, true, false, true, false, false, false));
        assertFalse(HgramShortMergeState.isContextAllowed(true, false, true, true, false, false, false));
        assertFalse(HgramShortMergeState.isContextAllowed(true, false, false, false, false, false, false));
        assertFalse(HgramShortMergeState.isContextAllowed(true, false, false, true, true, false, false));
        assertFalse(HgramShortMergeState.isContextAllowed(true, false, false, true, false, true, false));
        assertFalse(HgramShortMergeState.isContextAllowed(true, false, false, true, false, false, true));

        final HgramShortMergeState state = new HgramShortMergeState();
        final boolean[][] excludedContexts = {
                {false, false, false, false}, // disabled
                {true, true, false, false},   // secret
                {true, false, true, false},   // broadcast channel
                {true, false, false, true},   // compact
        };
        for (boolean[] context : excludedContexts) {
            rebuild(state, entries(false, true));
            assertTrue(state.toggle(state.chainFor(3)));
            final HgramShortMergeState.RebuildResult cleared = state.rebuild(
                    entries(false, true), MAX_CHARS, MAX_WORDS, MAX_WINDOW, MAX_CHAIN,
                    HgramShortMergeState.isContextAllowed(context[0], false, false, true,
                            context[1], context[2], context[3]), true);
            assertEquals(0, state.size());
            assertNull(state.chainFor(3));
            assertFalse(state.isExpanded(state.chainFor(3)));
            assertFalse(cleared.dissolvedAnchors.isEmpty());
        }
    }

    @Test
    public void compactSettingChangeInvalidatesCachedUiState() {
        final HgramShortMergeState state = new HgramShortMergeState();
        assertTrue(state.updateSettings(3, true, false));
        assertFalse(state.updateSettings(3, true, false));
        assertTrue(state.updateSettings(3, true, true));
        assertFalse(state.updateSettings(3, true, true));
        assertTrue(state.updateSettings(4, true, true));
    }

    @Test
    public void emptyPrefillKeepsExpansionUntilRealSourceArrives() {
        final HgramShortMergeState state = new HgramShortMergeState();
        rebuild(state, entries(false, true));
        final HgramShortMessageMerger.Chain chain = state.chainFor(3);
        assertTrue(state.toggle(chain));

        state.rebuild(Arrays.asList(), MAX_CHARS, MAX_WORDS, MAX_WINDOW, MAX_CHAIN, true, false);
        assertEquals(0, state.size());
        rebuild(state, entries(false, true));
        assertTrue(state.isExpanded(state.chainFor(3)));
        assertFalse(state.shouldHide(2, true));
    }
}
