/*
 * This is the source code of AyuGram for Android.
 *
 * We do not and cannot prevent the use of our code,
 * but be respectful and credit the original author.
 *
 * Copyright @Radolyn, 2023
 */

package tw.nekomimi.nekogram.helpers;

import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.util.LongSparseArray;

import com.google.gson.Gson;
import com.google.gson.annotations.Expose;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.TranscribeButton;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import xyz.nextalone.nagram.NaConfig;

public class AyuFilter {
    private static final Gson GSON = new Gson();
    private static final Object CACHE_LOCK = new Object();

    public static ArrayList<FilterModel> getRegexFilters() {
        var str = NaConfig.INSTANCE.getRegexFiltersData().String();

        FilterModel[] arr = GSON.fromJson(str, FilterModel[].class);
        if (arr == null) {
            return new ArrayList<>();
        }

        return new ArrayList<>(Arrays.stream(arr).filter(f -> f != null && f.regex != null).collect(Collectors.toList()));
    }

    public static void addFilter(String text, boolean caseInsensitive) {
        var list = getRegexFilters();

        FilterModel filterModel = new FilterModel();
        filterModel.regex = text;
        filterModel.caseInsensitive = caseInsensitive;
        filterModel.enabledGroups = new ArrayList<>();
        filterModel.disabledGroups = new ArrayList<>();
        filterModel.enabledGroups.add(0L);
        list.add(0, filterModel);
        var str = GSON.toJson(list);
        NaConfig.INSTANCE.getRegexFiltersData().setConfigString(str);

        AyuFilter.rebuildCache();
    }

    public static void editFilter(int filterIdx, String text, boolean caseInsensitive) {
        var list = getRegexFilters();

        FilterModel filterModel = list.get(filterIdx);
        filterModel.regex = text;
        filterModel.caseInsensitive = caseInsensitive;

        var str = GSON.toJson(list);
        NaConfig.INSTANCE.getRegexFiltersData().setConfigString(str);

        AyuFilter.rebuildCache();
    }

    public static void saveFilter(ArrayList<FilterModel> filterModels1) {
        var str = GSON.toJson(filterModels1);
        NaConfig.INSTANCE.getRegexFiltersData().setConfigString(str);

        AyuFilter.rebuildCache();
    }

    public static void removeFilter(int filterIdx) {
        var list = getRegexFilters();
        list.remove(filterIdx);

        var str = GSON.toJson(list);
        NaConfig.INSTANCE.getRegexFiltersData().setConfigString(str);

        AyuFilter.rebuildCache();
    }

    public static CharSequence getMessageText(MessageObject selectedObject, MessageObject.GroupedMessages selectedObjectGroup) {
        CharSequence messageTextToTranslate = null;
        if (selectedObject.type != MessageObject.TYPE_EMOJIS && selectedObject.type != MessageObject.TYPE_ANIMATED_STICKER && selectedObject.type != MessageObject.TYPE_STICKER) {
            messageTextToTranslate = getMessageCaption(selectedObject, selectedObjectGroup);
            if (messageTextToTranslate == null && selectedObject.isPoll()) {
                try {
                    TLRPC.Poll poll = ((TLRPC.TL_messageMediaPoll) selectedObject.messageOwner.media).poll;
                    StringBuilder pollText = new StringBuilder(poll.question.text).append("\n");
                    for (TLRPC.PollAnswer answer : poll.answers)
                        pollText.append("\n\uD83D\uDD18 ").append(answer.text.text);
                    messageTextToTranslate = pollText.toString();
                } catch (Exception ignored) {
                }
            }
            if (messageTextToTranslate == null && MessageObject.isMediaEmpty(selectedObject.messageOwner)) {
                messageTextToTranslate = getMessageContent(selectedObject);
            }
            if (messageTextToTranslate != null && Emoji.fullyConsistsOfEmojis(messageTextToTranslate)) {
                messageTextToTranslate = null;
            }
        }
        if (selectedObject.translated || selectedObject.isRestrictedMessage) {
            messageTextToTranslate = null;
        }
        return messageTextToTranslate;
    }

    private static CharSequence getMessageCaption(MessageObject messageObject, MessageObject.GroupedMessages group) {
        String restrictionReason = MessagesController.getInstance(UserConfig.selectedAccount).getRestrictionReason(messageObject.messageOwner.restriction_reason);
        if (!TextUtils.isEmpty(restrictionReason)) {
            return restrictionReason;
        }
        if (messageObject.isVoiceTranscriptionOpen() && !TranscribeButton.isTranscribing(messageObject)) {
            return messageObject.getVoiceTranscription();
        }
        if (messageObject.caption != null) {
            return messageObject.caption;
        }
        if (group == null) {
            return null;
        }
        CharSequence caption = null;
        for (int a = 0, N = group.messages.size(); a < N; a++) {
            MessageObject message = group.messages.get(a);
            if (message.caption != null) {
                if (caption != null) {
                    return null;
                }
                caption = message.caption;
            }
        }
        return caption;
    }

    private static CharSequence getMessageContent(MessageObject messageObject) {
        SpannableStringBuilder str = new SpannableStringBuilder();
        String restrictionReason = MessagesController.getInstance(UserConfig.selectedAccount).getRestrictionReason(messageObject.messageOwner.restriction_reason);
        if (!TextUtils.isEmpty(restrictionReason)) {
            str.append(restrictionReason);
        } else if (messageObject.caption != null) {
            str.append(messageObject.caption);
        } else {
            str.append(messageObject.messageText);
        }
        return str.toString();
    }

    private static volatile ArrayList<FilterModel> filterModels;
    private static final ConcurrentHashMap<Long, ConcurrentHashMap<Integer, Boolean>> filteredCache = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger revision =
            new java.util.concurrent.atomic.AtomicInteger();

    public static void clearCache() {
        synchronized (CACHE_LOCK) {
            filteredCache.clear();
        }
    }

    /** Monotonic rule-set revision; changes after every successful cache rebuild. */
    public static int getRevision() {
        return revision.get();
    }

    public static void rebuildCache() {
        ArrayList<FilterModel> loaded = getRegexFilters();
        ArrayList<FilterModel> ready = new ArrayList<>(loaded.size());

        for (var filter : loaded) {
            if (filter == null || filter.regex == null) {
                continue;
            }
            try {
                filter.buildPattern();
                ready.add(filter);
            } catch (Exception ignored) {
            }
        }

        synchronized (CACHE_LOCK) {
            filterModels = ready;
            filteredCache.clear();
            revision.incrementAndGet();
        }
    }

    /**
     * Text/dialog matcher shared by chat previews, downloads and the Hgram collapse/hide bridge.
     * Compiled patterns are immutable, so this is safe to call from a worker thread.
     */
    public static boolean isFiltered(CharSequence text, long dialogId) {
        if (!NaConfig.INSTANCE.getRegexFiltersEnabled().Bool()) {
            return false;
        }

        if (TextUtils.isEmpty(text)) {
            return false;
        }

        ArrayList<FilterModel> models = filterModels;
        if (models == null) {
            rebuildCache();
            models = filterModels;
        }
        if (models == null) {
            return false;
        }

        for (var pattern : models) {
            if (!pattern.isEnabled(dialogId)) {
                continue;
            }
            if (pattern.pattern.matcher(text).find()) {
                return true;
            }
        }

        return false;
    }

    /** True when at least one enabled rule applies to this dialog. */
    public static boolean hasEnabledRules(long dialogId) {
        ArrayList<FilterModel> models = filterModels;
        if (models == null) {
            rebuildCache();
            models = filterModels;
        }
        if (models == null) {
            return false;
        }
        for (var pattern : models) {
            if (pattern.isEnabled(dialogId)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFiltered(MessageObject msg, MessageObject.GroupedMessages group) {
        if (!NaConfig.INSTANCE.getRegexFiltersEnabled().Bool()) {
            return false;
        }

        if (msg == null) {
            return false;
        }

        if (filterModels == null) {
            rebuildCache();
        }

        long dialogId = msg.getDialogId();
        // Nagram: lock-free reads/writes (ConcurrentHashMap); this runs on every getItemViewType()/bind
        var cached = filteredCache.get(dialogId);
        if (cached != null) {
            Boolean res = cached.get(msg.getId());
            if (res != null) {
                return res;
            }
        }

        boolean res = isFiltered(getMessageText(msg, group), dialogId);

        cached = filteredCache.computeIfAbsent(dialogId, k -> new ConcurrentHashMap<>());
        cached.put(msg.getId(), res);
        if (group != null && group.messages != null && !group.messages.isEmpty()) {
            for (var m : group.messages) {
                cached.put(m.getId(), res);
            }
        }

        return res;
    }

    public static class FilterModel {
        @Expose
        public String regex;
        @Expose
        public boolean caseInsensitive;
        @Expose
        public ArrayList<Long> enabledGroups;
        @Expose
        public ArrayList<Long> disabledGroups;
        public Pattern pattern;

        public void buildPattern() {
            var flags = Pattern.MULTILINE;
            if (caseInsensitive) {
                flags |= Pattern.CASE_INSENSITIVE;
            }
            pattern = Pattern.compile(regex, flags);
        }

        public boolean defaultStatus() {
            return enabledGroups != null && enabledGroups.contains(0L);
        }

        public boolean isEnabled(Long id) {
            boolean status = defaultStatus();
            if (id == 0L) return status;
            if (status) {
                if (disabledGroups != null && disabledGroups.contains(id)) {
                    return false;
                }
            } else {
                if (enabledGroups != null && enabledGroups.contains(id)) {
                    return true;
                }
            }
            return status;
        }

        public void setEnabled(boolean enabled, Long id) {
            if (enabledGroups == null) {
                enabledGroups = new ArrayList<>();
            }
            if (disabledGroups == null) {
                disabledGroups = new ArrayList<>();
            }
            enabledGroups.remove(id);
            disabledGroups.remove(id);
            if (enabled) {
                enabledGroups.add(id);
            } else {
                disabledGroups.add(id);
            }
        }
    }
}
