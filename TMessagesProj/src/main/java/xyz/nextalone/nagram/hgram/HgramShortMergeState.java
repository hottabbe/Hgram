package xyz.nextalone.nagram.hgram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Process-local state for short-message merging. The UI supplies plain entries and read
 * snapshots; regrouping, expansion retention and deferred read handling stay here so they can
 * be tested without an Activity, a RecyclerView or Android preferences.
 */
public final class HgramShortMergeState {
    private final HgramShortChainExpansion expansion;
    private String conversation = "";
    private Map<Integer, HgramShortMessageMerger.Chain> chains = new HashMap<>();
    private int contentSignature;
    private int readSignature;
    private int settingsVersion = -1;
    private boolean settingsEnabled;
    private boolean settingsCompact;
    private boolean refreshPosted;
    private boolean pendingRead;

    public HgramShortMergeState() {
        this(new HgramShortChainExpansion());
    }

    public HgramShortMergeState(HgramShortChainExpansion expansion) {
        this.expansion = expansion != null ? expansion : new HgramShortChainExpansion();
    }

    public static String conversationKey(int account, long dialogId, long topicId) {
        return account + ":" + dialogId + ":" + topicId;
    }

    /** Chat-level exclusions. Per-message exclusions are applied while creating entries. */
    public static boolean isContextAllowed(boolean enabled, boolean frozen, boolean filtered,
                                           boolean normalChat, boolean secret,
                                           boolean broadcastChannel, boolean compact) {
        return enabled && !frozen && !filtered && normalChat && !secret
                && !broadcastChannel && !compact;
    }

    /** Returns true only when the enabled state, version or compact exclusion changed. */
    public boolean updateSettings(int version, boolean enabled, boolean compact) {
        if (settingsVersion == version && settingsEnabled == enabled && settingsCompact == compact) {
            return false;
        }
        settingsVersion = version;
        settingsEnabled = enabled;
        settingsCompact = compact;
        return true;
    }

    public void setConversation(String key) {
        final String next = key != null ? key : "";
        if (Objects.equals(conversation, next)) {
            return;
        }
        conversation = next;
        chains.clear();
        contentSignature = 0;
        readSignature = 0;
        refreshPosted = false;
        pendingRead = false;
    }

    public HgramShortMessageMerger.Chain chainFor(int messageId) {
        return chains.get(messageId);
    }

    public boolean isExpanded(HgramShortMessageMerger.Chain chain) {
        return chain != null && expansion.contains(conversation, chain.key);
    }

    public boolean isCollapsed(HgramShortMessageMerger.Chain chain) {
        return chain != null && !isExpanded(chain);
    }

    public HgramShortMessageMerger.Chain displayChain(int messageId, boolean canMerge) {
        return canMerge ? chainFor(messageId) : null;
    }

    /** Only non-anchor members of a collapsed chain lose their normal row. */
    public boolean shouldHide(int messageId, boolean canMerge) {
        final HgramShortMessageMerger.Chain chain = chainFor(messageId);
        return canMerge && chain != null && messageId != chain.anchorId && isCollapsed(chain);
    }

    public boolean toggle(HgramShortMessageMerger.Chain chain) {
        return chain != null && expansion.toggle(conversation, chain.key);
    }

    public RebuildResult rebuild(List<HgramShortMessageMerger.Entry> entries,
                                 int maxChars, int maxWords, int maxWindowSeconds,
                                 int maxChainSize, boolean contextAllowed, boolean sourceKnown) {
        if (!contextAllowed) {
            return clear();
        }
        if (!sourceKnown) {
            // Reopen starts with an empty prefill. Keep restored expansion/read state until the
            // real source arrives, matching HgramShortChainExpansion.retainAllIfKnown().
            chains.clear();
            contentSignature = 0;
            return new RebuildResult(Collections.emptyList(), false, false);
        }

        final Map<Integer, HgramShortMessageMerger.Chain> previous = chains;
        final Map<Integer, HgramShortMessageMerger.Chain> next = HgramShortMessageMerger.build(
                entries != null ? entries : Collections.emptyList(),
                maxChars, maxWords, maxWindowSeconds, maxChainSize);
        chains = next;

        final Set<Integer> seenAnchors = new HashSet<>();
        final List<Integer> dissolvedAnchors = new ArrayList<>();
        for (HgramShortMessageMerger.Chain before : previous.values()) {
            if (!seenAnchors.add(before.anchorId)) continue;
            final HgramShortMessageMerger.Chain after = next.get(before.key);
            if (after == null || after.anchorId != before.anchorId
                    || !after.ids.equals(before.ids) || !after.text.equals(before.text)) {
                dissolvedAnchors.add(before.anchorId);
            }
        }
        Collections.sort(dissolvedAnchors);

        final Set<Integer> liveKeys = new HashSet<>();
        for (HgramShortMessageMerger.Chain chain : next.values()) liveKeys.add(chain.key);
        expansion.retainAllIfKnown(conversation, liveKeys, sourceKnown);

        final int nextContentSignature = signature(next, false);
        final int nextReadSignature = signature(next, true);
        final boolean contentChanged = nextContentSignature != contentSignature;
        final boolean readChanged = nextReadSignature != readSignature;
        contentSignature = nextContentSignature;
        readSignature = nextReadSignature;
        return new RebuildResult(dissolvedAnchors, contentChanged, readChanged);
    }

    public RebuildResult clear() {
        final Set<Integer> anchors = new HashSet<>();
        for (HgramShortMessageMerger.Chain chain : chains.values()) anchors.add(chain.anchorId);
        final List<Integer> dissolvedAnchors = new ArrayList<>(anchors);
        Collections.sort(dissolvedAnchors);
        chains.clear();
        expansion.clear(conversation);
        contentSignature = 0;
        readSignature = 0;
        refreshPosted = false;
        pendingRead = false;
        return new RebuildResult(dissolvedAnchors, false, false);
    }

    public boolean requestReadRefresh(boolean selectionMode) {
        if (!HgramShortMessageMerger.shouldRefreshChainsForRead(selectionMode)) {
            pendingRead = true;
            return false;
        }
        return true;
    }

    public boolean hasPendingRead() {
        return pendingRead;
    }

    /** Consumes the deferred receipt without rebuilding chains or touching expansion state. */
    public boolean flushPendingRead() {
        if (!pendingRead) return false;
        pendingRead = false;
        return true;
    }

    /** Replaces read counters only; key, anchor, member IDs and summary text remain stable. */
    public ReadResult applyRead(Map<Integer, ReadState> source) {
        if (chains.isEmpty() || source == null || source.isEmpty()) {
            return new ReadResult(Collections.emptySet());
        }
        final Map<Integer, HgramShortMessageMerger.Chain> unique = new HashMap<>();
        for (HgramShortMessageMerger.Chain chain : chains.values()) unique.put(chain.key, chain);

        final Map<Integer, HgramShortMessageMerger.Chain> replacements = new HashMap<>();
        final Set<Integer> changedKeys = new HashSet<>();
        for (HgramShortMessageMerger.Chain before : unique.values()) {
            int outgoing = 0;
            int read = 0;
            boolean complete = true;
            for (int id : before.ids) {
                final ReadState state = source.get(id);
                if (state == null) {
                    complete = false;
                    break;
                }
                if (!state.outgoing) continue;
                outgoing++;
                if (state.read) read++;
            }
            if (!complete) continue;
            final HgramShortMessageMerger.Chain after =
                    HgramShortMessageMerger.withReadCounts(before, outgoing, read);
            if (after != before) {
                replacements.put(before.key, after);
                changedKeys.add(before.key);
            }
        }
        // Every member ID must point at the same new snapshot. Updating only the iterated map
        // entry would leave recycled/split members on stale read counters until a full rebuild.
        for (Map.Entry<Integer, HgramShortMessageMerger.Chain> entry : chains.entrySet()) {
            final HgramShortMessageMerger.Chain replacement = replacements.get(entry.getValue().key);
            if (replacement != null) entry.setValue(replacement);
        }
        if (!changedKeys.isEmpty()) readSignature = signature(chains, true);
        return new ReadResult(changedKeys);
    }

    public boolean beginRefresh() {
        if (refreshPosted) return false;
        refreshPosted = true;
        return true;
    }

    public void finishRefresh() {
        refreshPosted = false;
    }

    public int size() {
        return chains.size();
    }

    private static int signature(Map<Integer, HgramShortMessageMerger.Chain> source, boolean read) {
        int result = 0;
        for (HgramShortMessageMerger.Chain chain : source.values()) {
            if (chain.anchorId == 0) continue;
            result += chain.anchorId * 31 + (read
                    ? chain.readState() * 17 + chain.outgoingCount
                    : chain.text.hashCode());
        }
        return result;
    }

    public static final class ReadState {
        public final boolean outgoing, read;

        public ReadState(boolean outgoing, boolean read) {
            this.outgoing = outgoing;
            this.read = read;
        }
    }

    public static final class RebuildResult {
        public final List<Integer> dissolvedAnchors;
        public final boolean contentChanged, readChanged;

        private RebuildResult(List<Integer> dissolvedAnchors, boolean contentChanged, boolean readChanged) {
            this.dissolvedAnchors = dissolvedAnchors;
            this.contentChanged = contentChanged;
            this.readChanged = readChanged;
        }
    }

    public static final class ReadResult {
        public final Set<Integer> changedKeys;

        private ReadResult(Set<Integer> changedKeys) {
            this.changedKeys = changedKeys;
        }
    }
}
