package org.telegram.messenger.hgram.privacy;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.RecyclerListView;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.settings.HgramSubmenuDialog;
import xyz.nextalone.nagram.hgram.HgramHapticProfile;
import xyz.nextalone.nagram.hgram.HgramHaptics;

/**
 * Settings screen for the isolated Hgram history archive and TTL retention.
 *
 * <p>Options that already have an original Nagram/Hgram control (ghost mode, Force copy,
 * screenshots and regex filters) are intentionally not repeated here. The sponsored-message
 * switch is the exception: it is shown in the Content section but still reads and writes the
 * single {@link NekoConfig#hideSponsoredMessage} value used by the rest of the app. The only
 * filter-related option is the new chat presentation mode; rules are still edited in the
 * original NekoX regex-filter screen.</p>
 *
 * <p>Most switches are persisted through {@link HgramPrivacyConfig}. Storage statistics and
 * cleanup go through {@link HgramHistoryManager}, which runs its work on the per-account history
 * queue and delivers callbacks on the UI thread.</p>
 */
public class HgramPrivacySettingsActivity extends BaseNekoSettingsActivity {

    private int rowHistoryHeader;
    private int rowHistorySaveDeleted;
    private int rowHistorySavePrivate;
    private int rowHistorySaveGroups;
    private int rowHistorySaveChannels;
    private int rowHistoryIgnoreOwn;
    private int rowHistorySaveEdits;
    private int rowHistorySaveMedia;
    private int rowHistoryKeepAfterKick;
    private int rowHistoryDeletedMark;
    private int rowHistoryEditedMark;
    private int rowHistoryInfo;
    private int rowHistoryShadow;

    private int rowContentHeader;
    private int rowContentSaveTtl;
    private int rowContentHideSponsored;
    private int rowContentFilterMode;
    private int rowContentInfo;
    private int rowContentShadow;

    private int rowStorageHeader;
    private int rowStorageSize;
    private int rowStorageClear;
    private int rowStorageInfo;

    private long storageBytes = -1;
    private boolean storageLoading;
    private boolean storageClearing;
    private int storageRequestId;

    private boolean destroyed;

    @Override
    protected void updateRows() {
        super.updateRows();

        rowHistoryHeader = addRow();
        rowHistorySaveDeleted = addRow();
        rowHistorySavePrivate = addRow();
        rowHistorySaveGroups = addRow();
        rowHistorySaveChannels = addRow();
        rowHistoryIgnoreOwn = addRow();
        rowHistorySaveEdits = addRow();
        rowHistorySaveMedia = addRow();
        rowHistoryKeepAfterKick = addRow();
        rowHistoryDeletedMark = addRow();
        rowHistoryEditedMark = addRow();
        rowHistoryInfo = addRow();
        rowHistoryShadow = addRow();

        rowContentHeader = addRow();
        rowContentSaveTtl = addRow();
        rowContentHideSponsored = addRow();
        rowContentFilterMode = addRow();
        rowContentInfo = addRow();
        rowContentShadow = addRow();

        rowStorageHeader = addRow();
        rowStorageSize = addRow();
        rowStorageClear = addRow();
        rowStorageInfo = addRow();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (listAdapter != null) {
            refreshStorageStats();
            listAdapter.notifyDataSetChanged();
        }
    }

    @Override
    public void onInsets(int left, int top, int right, int bottom) {
        if (listView != null) {
            listView.setPadding(0, top + ActionBar.getCurrentActionBarHeight(), 0,
                    bottom + AndroidUtilities.dp(8));
        }
    }

    @Override
    public void onFragmentDestroy() {
        destroyed = true;
        super.onFragmentDestroy();
    }

    private void notifyAllRows() {
        if (!destroyed && listAdapter != null) {
            listAdapter.notifyDataSetChanged();
        }
    }

    private void notifyRow(int row) {
        if (!destroyed && listAdapter != null && row >= 0 && row < rowCount) {
            listAdapter.notifyItemChanged(row);
        }
    }

    private boolean isDeletedDetail(int row) {
        return row == rowHistorySavePrivate
                || row == rowHistorySaveGroups
                || row == rowHistorySaveChannels
                || row == rowHistoryIgnoreOwn
                || row == rowHistorySaveMedia
                || row == rowHistoryKeepAfterKick
                || row == rowHistoryDeletedMark;
    }

    private boolean isRowEnabled(int row) {
        if (isDeletedDetail(row)) {
            return HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_DELETED);
        }
        if (row == rowHistoryEditedMark) {
            return HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_EDITS);
        }
        return true;
    }

    private HgramPrivacyConfig.Flag flagForRow(int row) {
        if (row == rowHistorySaveDeleted) return HgramPrivacyConfig.Flag.SAVE_DELETED;
        if (row == rowHistorySavePrivate) return HgramPrivacyConfig.Flag.SAVE_PRIVATE;
        if (row == rowHistorySaveGroups) return HgramPrivacyConfig.Flag.SAVE_GROUPS;
        if (row == rowHistorySaveChannels) return HgramPrivacyConfig.Flag.SAVE_CHANNELS;
        if (row == rowHistoryIgnoreOwn) return HgramPrivacyConfig.Flag.IGNORE_OWN_DELETES;
        if (row == rowHistorySaveEdits) return HgramPrivacyConfig.Flag.SAVE_EDITS;
        if (row == rowHistorySaveMedia) return HgramPrivacyConfig.Flag.SAVE_MEDIA;
        if (row == rowHistoryKeepAfterKick) return HgramPrivacyConfig.Flag.KEEP_AFTER_KICK;
        if (row == rowContentSaveTtl) return HgramPrivacyConfig.Flag.SAVE_TTL;
        return null;
    }

    private boolean isCheckRow(int row) {
        return row == rowContentHideSponsored || flagForRow(row) != null;
    }

    private boolean isHeaderRow(int row) {
        return row == rowHistoryHeader || row == rowContentHeader
                || row == rowStorageHeader;
    }

    private boolean isInfoRow(int row) {
        return row == rowHistoryInfo || row == rowContentInfo || row == rowStorageInfo;
    }

    private boolean isShadowRow(int row) {
        return row == rowHistoryShadow || row == rowContentShadow;
    }

    private int headerResForRow(int row) {
        if (row == rowHistoryHeader) return R.string.HgramPrivacyHistoryHeader;
        if (row == rowContentHeader) return R.string.HgramPrivacyContentHeader;
        return R.string.HgramPrivacyStorageHeader;
    }

    private int infoResForRow(int row) {
        if (row == rowHistoryInfo) return R.string.HgramPrivacyHistoryInfo;
        if (row == rowContentInfo) return R.string.HgramPrivacyContentInfo;
        return R.string.HgramPrivacyStorageInfo;
    }

    private int checkTitleResForRow(int row) {
        if (row == rowHistorySaveDeleted) return R.string.HgramPrivacySaveDeleted;
        if (row == rowHistorySavePrivate) return R.string.HgramPrivacySavePrivate;
        if (row == rowHistorySaveGroups) return R.string.HgramPrivacySaveGroups;
        if (row == rowHistorySaveChannels) return R.string.HgramPrivacySaveChannels;
        if (row == rowHistoryIgnoreOwn) return R.string.HgramPrivacyIgnoreOwnDeletes;
        if (row == rowHistorySaveEdits) return R.string.HgramPrivacySaveEdits;
        if (row == rowHistorySaveMedia) return R.string.HgramPrivacySaveDeletedMedia;
        if (row == rowHistoryKeepAfterKick) return R.string.HgramPrivacyKeepAfterKick;
        if (row == rowContentSaveTtl) return R.string.HgramPrivacySaveTtl;
        if (row == rowContentHideSponsored) return R.string.HgramPrivacyHideSponsoredAds;
        return 0;
    }

    private int checkInfoResForRow(int row) {
        if (row == rowHistorySaveDeleted) return R.string.HgramPrivacySaveDeletedInfo;
        if (row == rowHistorySaveMedia) return R.string.HgramPrivacySaveMediaInfo;
        if (row == rowContentSaveTtl) return R.string.HgramPrivacySaveTtlInfo;
        if (row == rowContentHideSponsored) return R.string.HgramPrivacyHideSponsoredAdsInfo;
        return 0;
    }

    private int settingsTitleResForRow(int row) {
        if (row == rowHistoryDeletedMark) return R.string.HgramPrivacyDeletedMark;
        if (row == rowHistoryEditedMark) return R.string.HgramPrivacyEditedMark;
        if (row == rowContentFilterMode) return R.string.HgramPrivacyFilterMode;
        if (row == rowStorageSize) return R.string.HgramPrivacyStorageSize;
        return R.string.HgramPrivacyClearHistory;
    }

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position < 0 || position >= rowCount) {
            return;
        }
        if (!isRowEnabled(position)) {
            Toast.makeText(getParentActivity(), LocaleController.getString(
                    R.string.HgramPrivacyMasterOff), Toast.LENGTH_SHORT).show();
            return;
        }

        if (position == rowContentHideSponsored) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_TOGGLES);
            final boolean checked = NekoConfig.hideSponsoredMessage.toggleConfigBool();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(checked);
            } else {
                notifyRow(position);
            }
            NotificationCenter.getGlobalInstance().postNotificationNameInternal(
                    NotificationCenter.hgramSponsoredAdsChanged, true);
            return;
        }

        final HgramPrivacyConfig.Flag flag = flagForRow(position);
        if (flag != null) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_TOGGLES);
            final boolean value = !HgramPrivacyConfig.get(flag);
            HgramPrivacyConfig.set(flag, value);
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(value);
            }
            notifyAllRows();
            return;
        }

        if (position == rowHistoryDeletedMark) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_LIST_ITEMS);
            showMarkEditor(true);
        } else if (position == rowHistoryEditedMark) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_LIST_ITEMS);
            showMarkEditor(false);
        } else if (position == rowContentFilterMode) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_LIST_ITEMS);
            showFilterModeSheet();
        } else if (position == rowStorageSize) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_LIST_ITEMS);
            refreshStorageStats();
        } else if (position == rowStorageClear) {
            HgramHaptics.play(view, HgramHapticProfile.PLACE_LIST_ITEMS);
            showClearHistorySheet();
        }
    }

    @Override
    protected String getActionBarTitle() {
        return LocaleController.getString(R.string.HgramPrivacySettingsTitle);
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    private String markValue(String value, int defaultRes) {
        return TextUtils.isEmpty(value)
                ? LocaleController.getString(defaultRes) : value;
    }

    private String filterModeValue() {
        return LocaleController.getString(HgramChatFilterController.getInstance().getDisplayMode()
                == HgramChatFilterController.DisplayMode.HIDE
                ? R.string.HgramPrivacyFilterModeHide
                : R.string.HgramPrivacyFilterModeCollapse);
    }

    private String storageValue() {
        if (storageClearing) {
            return LocaleController.getString(R.string.HgramPrivacyClearing);
        }
        if (storageLoading) {
            return LocaleController.getString(R.string.HgramPrivacyStorageLoading);
        }
        if (storageBytes < 0) {
            return LocaleController.getString(R.string.HgramPrivacyHistoryLoadError);
        }
        return AndroidUtilities.formatFileSize(storageBytes);
    }

    private void bindCheckCell(TextCheckCell cell, int row, boolean divider) {
        final boolean checked;
        if (row == rowContentHideSponsored) {
            checked = NekoConfig.hideSponsoredMessage.Bool();
        } else {
            final HgramPrivacyConfig.Flag flag = flagForRow(row);
            if (flag == null) {
                return;
            }
            checked = HgramPrivacyConfig.get(flag);
        }
        final int titleRes = checkTitleResForRow(row);
        final int infoRes = checkInfoResForRow(row);
        if (infoRes != 0) {
            cell.setTextAndValueAndCheck(LocaleController.getString(titleRes),
                    LocaleController.getString(infoRes), checked, true, divider);
        } else {
            cell.setTextAndCheck(LocaleController.getString(titleRes), checked, divider);
        }
        cell.setEnabled(isRowEnabled(row));
    }

    private void bindSettingsCell(TextSettingsCell cell, int row, boolean divider) {
        final String title = LocaleController.getString(settingsTitleResForRow(row));
        final String value;
        if (row == rowHistoryDeletedMark) {
            value = markValue(HgramPrivacyConfig.getDeletedMark(),
                    R.string.HgramPrivacyDeletedMarkDefault);
        } else if (row == rowHistoryEditedMark) {
            value = markValue(HgramPrivacyConfig.getEditedMark(),
                    R.string.HgramPrivacyEditedMarkDefault);
        } else if (row == rowContentFilterMode) {
            value = filterModeValue();
        } else if (row == rowStorageSize) {
            value = storageValue();
        } else {
            value = storageClearing
                    ? LocaleController.getString(R.string.HgramPrivacyClearing) : "";
        }
        cell.setTextAndValue(title, value, divider);
        final boolean enabled = isRowEnabled(row);
        cell.setEnabled(enabled);
        cell.setAlpha(enabled ? 1.0f : 0.5f);
    }

    private class ListAdapter extends BaseListAdapter {
        ListAdapter(Context context) {
            super(context);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final RecyclerView.ViewHolder holder = super.onCreateViewHolder(parent, viewType);
            if (holder.itemView instanceof HeaderCell) {
                holder.itemView.setTag(RecyclerListView.TAG_NOT_SECTION);
                final HeaderCell header = (HeaderCell) holder.itemView;
                header.setTextSize(16);
                header.setTextColor(Theme.multAlpha(
                        Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()),
                        0.55f));
                header.setTopMargin(12);
                header.setBottomMargin(2);
                header.setHeight(42);
            }
            if (holder.itemView instanceof TextSettingsCell) {
                ((TextSettingsCell) holder.itemView).setBetterLayout(false);
            }
            return holder;
        }

        @Override
        public int getItemViewType(int position) {
            final int row = position;
            if (isShadowRow(row)) return TYPE_SHADOW;
            if (isHeaderRow(row)) return TYPE_HEADER;
            if (isCheckRow(row)) return TYPE_CHECK;
            if (isInfoRow(row)) return TYPE_INFO_PRIVACY;
            return TYPE_SETTINGS;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
                                     boolean partial, boolean divider) {
            final int row = position;
            if (isHeaderRow(row)) {
                ((HeaderCell) holder.itemView).setText(
                        LocaleController.getString(headerResForRow(row)));
            } else if (isInfoRow(row)) {
                ((TextInfoPrivacyCell) holder.itemView).setText(
                        LocaleController.getString(infoResForRow(row)));
            } else if (isCheckRow(row)) {
                bindCheckCell((TextCheckCell) holder.itemView, row, divider);
            } else {
                bindSettingsCell((TextSettingsCell) holder.itemView, row, divider);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Storage statistics / cleanup
    // ---------------------------------------------------------------------------------------------

    private void refreshStorageStats() {
        if (storageClearing || storageLoading) {
            return;
        }
        final int requestId = ++storageRequestId;
        final int account = currentAccount;
        storageLoading = true;
        storageBytes = -1;
        notifyRow(rowStorageSize);
        try {
            HgramHistoryManager.getStorageStats(account, size ->
                    AndroidUtilities.runOnUIThread(() -> {
                        if (requestId != storageRequestId || isFinished || destroyed
                                || account != currentAccount) {
                            return;
                        }
                        storageLoading = false;
                        storageBytes = size == null ? -1 : Math.max(0L, size);
                        notifyRow(rowStorageSize);
                    }));
        } catch (RuntimeException exception) {
            storageLoading = false;
            storageBytes = -1;
            notifyRow(rowStorageSize);
        }
    }

    private void showClearHistorySheet() {
        if (getParentActivity() == null || storageClearing) {
            return;
        }
        final HgramSubmenuDialog.Builder builder = new HgramSubmenuDialog.Builder(
                getParentActivity(), getResourceProvider())
                .title(LocaleController.getString(R.string.HgramPrivacyClearHistory))
                .message(LocaleController.getString(R.string.HgramPrivacyClearHistoryInfo))
                .option(LocaleController.getString(R.string.HgramPrivacyClearOlder30), false,
                        () -> confirmClearHistory(30))
                .option(LocaleController.getString(R.string.HgramPrivacyClearAll), false,
                        () -> confirmClearHistory(0));
        builder.footerButton(LocaleController.getString(R.string.Cancel), null, true);
        builder.show();
    }

    private void confirmClearHistory(int olderThanDays) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .asSettingsSheet()
                .setTitle(LocaleController.getString(R.string.HgramPrivacyClearConfirmTitle))
                .setMessage(LocaleController.getString(olderThanDays == 0
                        ? R.string.HgramPrivacyClearConfirmAll
                        : R.string.HgramPrivacyClearConfirmOlder))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.Clear),
                        (d, which) -> clearHistory(olderThanDays))
                .create();
        dialog.setOnShowListener(d -> {
            final View positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (positive instanceof TextView) {
                ((TextView) positive).setTextColor(
                        Theme.getColor(Theme.key_text_RedRegular, getResourceProvider()));
            }
        });
        dialog.show();
    }

    private void clearHistory(int olderThanDays) {
        if (storageClearing) {
            return;
        }
        storageRequestId++;
        storageLoading = false;
        storageClearing = true;
        notifyRow(rowStorageSize);
        notifyRow(rowStorageClear);
        final int account = currentAccount;
        try {
            HgramHistoryManager.clearHistory(account, olderThanDays, success ->
                    AndroidUtilities.runOnUIThread(() -> {
                        if (isFinished || destroyed || account != currentAccount) {
                            return;
                        }
                        storageClearing = false;
                        final boolean cleared = Boolean.TRUE.equals(success);
                        notifyRow(rowStorageClear);
                        notifyRow(rowStorageSize);
                        if (getParentActivity() != null) {
                            Toast.makeText(getParentActivity(), LocaleController.getString(
                                    cleared ? R.string.HgramPrivacyCleared
                                            : R.string.HgramPrivacyClearFailed),
                                    Toast.LENGTH_SHORT).show();
                        }
                        refreshStorageStats();
                    }));
        } catch (RuntimeException exception) {
            storageClearing = false;
            notifyRow(rowStorageSize);
            notifyRow(rowStorageClear);
            if (getParentActivity() != null) {
                Toast.makeText(getParentActivity(),
                        LocaleController.getString(R.string.HgramPrivacyClearFailed),
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Mark editors
    // ---------------------------------------------------------------------------------------------

    private void showMarkEditor(boolean deleted) {
        final Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        final String current = deleted
                ? HgramPrivacyConfig.getDeletedMark() : HgramPrivacyConfig.getEditedMark();
        final int defaultRes = deleted
                ? R.string.HgramPrivacyDeletedMarkDefault : R.string.HgramPrivacyEditedMarkDefault;
        final String defaultMark = LocaleController.getString(defaultRes);

        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setHint(defaultMark);
        input.setText(current);
        input.setSelection(input.getText().length());
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        styleDialogInput(input);

        final TextView preview = new TextView(activity);
        preview.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        preview.setTextColor(Theme.getColor(Theme.key_dialogTextGray, getResourceProvider()));
        preview.setPadding(AndroidUtilities.dp(2), AndroidUtilities.dp(8),
                AndroidUtilities.dp(2), 0);
        final Runnable updatePreview = () -> {
            final String value = input.getText().toString().trim();
            preview.setText(LocaleController.formatString(R.string.HgramPrivacyMarkPreview,
                    value.isEmpty() ? defaultMark : value));
        };
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { updatePreview.run(); }
        });
        updatePreview.run();

        final LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(4),
                AndroidUtilities.dp(20), AndroidUtilities.dp(4));
        container.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(activity, getResourceProvider())
                .asSettingsSheet()
                .setTitle(LocaleController.getString(deleted
                        ? R.string.HgramPrivacyDeletedMark : R.string.HgramPrivacyEditedMark))
                .setMessage(LocaleController.getString(R.string.HgramPrivacyMarkHint))
                .setView(container)
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setNeutralButton(LocaleController.getString(R.string.HgramPrivacyMarkUseDefault),
                        (dialog, which) -> saveMark(deleted, ""))
                .setPositiveButton(LocaleController.getString(R.string.Save),
                        (dialog, which) -> saveMark(deleted, input.getText().toString()))
                .show();
    }

    private void saveMark(boolean deleted, String value) {
        if (deleted) {
            HgramPrivacyConfig.setDeletedMark(value);
        } else {
            HgramPrivacyConfig.setEditedMark(value);
        }
        notifyRow(deleted ? rowHistoryDeletedMark : rowHistoryEditedMark);
        if (getParentActivity() != null) {
            Toast.makeText(getParentActivity(),
                    LocaleController.getString(R.string.HgramPrivacyMarkSaved),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void styleDialogInput(EditText input) {
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, getResourceProvider()));
        input.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray, getResourceProvider()));
        input.setBackground(Theme.createEditTextDrawable(getParentActivity(), true));
        final int padding = AndroidUtilities.dp(10);
        input.setPadding(padding, padding, padding, padding);
    }

    // ---------------------------------------------------------------------------------------------
    // Filter display mode
    // ---------------------------------------------------------------------------------------------

    private void showFilterModeSheet() {
        if (getParentActivity() == null) {
            return;
        }
        final HgramChatFilterController controller = HgramChatFilterController.getInstance();
        final HgramChatFilterController.DisplayMode current = controller.getDisplayMode();
        new HgramSubmenuDialog.Builder(getParentActivity(), getResourceProvider())
                .title(LocaleController.getString(R.string.HgramPrivacyFilterMode))
                .message(LocaleController.getString(R.string.HgramPrivacyFilterModeInfo))
                .option(LocaleController.getString(R.string.HgramPrivacyFilterModeCollapse),
                        current == HgramChatFilterController.DisplayMode.COLLAPSE,
                        () -> setFilterMode(HgramChatFilterController.DisplayMode.COLLAPSE))
                .option(LocaleController.getString(R.string.HgramPrivacyFilterModeHide),
                        current == HgramChatFilterController.DisplayMode.HIDE,
                        () -> setFilterMode(HgramChatFilterController.DisplayMode.HIDE))
                .footerButton(LocaleController.getString(R.string.Cancel), null, true)
                .show();
    }

    private void setFilterMode(HgramChatFilterController.DisplayMode mode) {
        HgramChatFilterController.getInstance().setDisplayMode(mode);
        notifyRow(rowContentFilterMode);
    }
}
