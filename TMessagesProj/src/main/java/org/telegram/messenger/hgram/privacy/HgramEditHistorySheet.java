package org.telegram.messenger.hgram.privacy;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BottomSheetWithRecyclerListView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import xyz.nextalone.nagram.hgram.HgramHapticProfile;
import xyz.nextalone.nagram.hgram.HgramHaptics;

/**
 * Themed bottom sheet with the locally stored edit revisions of one message.
 *
 * <p>Data is loaded asynchronously from {@link HgramHistoryManager}; the sheet never touches
 * SQLite on the UI thread. Stored revisions are shown original-first, then the live message is
 * appended as the "Current" row.
 */
public final class HgramEditHistorySheet extends BottomSheetWithRecyclerListView {

    private static final int ROW_VERSION = 0;
    private static final int ROW_STATUS = 1;

    private final int account;
    private final long dialogId;
    private final int messageId;
    private final MessageObject currentMessage;
    private ArrayList<Row> items;
    private Adapter adapter;

    public HgramEditHistorySheet(BaseFragment fragment, int account, long dialogId,
                                 int messageId, MessageObject currentMessage) {
        super(fragment, false, false);
        this.account = account;
        this.dialogId = dialogId;
        this.messageId = messageId;
        this.currentMessage = currentMessage;
        setShowHandle(true);
        topPadding = 0.35f;
        rows().add(Row.status(LocaleController.getString(R.string.Loading)));
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        HgramHistoryManager.getInstance(account).loadEditHistory(dialogId, messageId, versions -> {
            rows().clear();
            if (versions == null || versions.isEmpty()) {
                if (currentMessage == null) {
                    rows().add(Row.status(LocaleController.getString(R.string.HgramPrivacyHistoryLoadError), true));
                }
            } else {
                for (int i = 0; i < versions.size(); i++) {
                    rows().add(Row.version(versions.get(i), false, i, versions.size()));
                }
            }
            if (currentMessage != null) {
                HgramHistoryManager.EditVersion current = currentVersion();
                if (current != null) {
                    rows().add(Row.version(current, true, versions == null ? 0 : versions.size(), 0));
                }
            }
            if (rows().isEmpty()) {
                rows().add(Row.status(LocaleController.getString(R.string.HgramPrivacyHistoryLoadError), true));
            }
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
            if (actionBar != null) {
                actionBar.setTitle(LocaleController.getString(R.string.HgramPrivacyEditHistory));
                actionBar.setSubtitle(LocaleController.formatString(
                        R.string.HgramPrivacyEditVersionCount, rows().size()));
            }
        });
    }

    @Override
    protected CharSequence getTitle() {
        return LocaleController.getString(R.string.HgramPrivacyEditHistory);
    }

    @Override
    protected RecyclerListView.SelectionAdapter createAdapter(RecyclerListView listView) {
        adapter = new Adapter();
        return adapter;
    }

    private ArrayList<Row> rows() {
        if (items == null) {
            items = new ArrayList<>();
        }
        return items;
    }

    private HgramHistoryManager.EditVersion currentVersion() {
        if (currentMessage == null || currentMessage.messageOwner == null) {
            return null;
        }
        TLRPC.Message owner = currentMessage.messageOwner;
        long date = owner.edit_date > 0 ? owner.edit_date : owner.date;
        String media = currentMessage.hgramMediaPath;
        if (TextUtils.isEmpty(media) && !TextUtils.isEmpty(owner.attachPath)
                && new File(owner.attachPath).isFile()) {
            media = owner.attachPath;
        }
        return new HgramHistoryManager.EditVersion(date, false, owner.message,
                owner.entities == null ? new ArrayList<>() : owner.entities, media);
    }

    private static final class Row {
        final HgramHistoryManager.EditVersion version;
        final boolean current;
        final boolean status;
        final boolean error;
        final String statusText;
        final int index;
        final int total;

        private Row(HgramHistoryManager.EditVersion version, boolean current, boolean status,
                    boolean error, String statusText, int index, int total) {
            this.version = version;
            this.current = current;
            this.status = status;
            this.error = error;
            this.statusText = statusText;
            this.index = index;
            this.total = total;
        }

        static Row version(HgramHistoryManager.EditVersion version, boolean current, int index, int total) {
            return new Row(version, current, false, false, null, index, total);
        }

        static Row status(String text) {
            return new Row(null, false, true, false, text, 0, 0);
        }

        static Row status(String text, boolean error) {
            return new Row(null, false, true, error, text, 0, 0);
        }
    }

    private final class Adapter extends RecyclerListView.SelectionAdapter {

        @Override
        public int getItemCount() {
            return rows().size();
        }

        @Override
        public int getItemViewType(int position) {
            return rows().get(position).status ? ROW_STATUS : ROW_VERSION;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == ROW_STATUS) {
                return new RecyclerListView.Holder(new StatusCell(getContext()));
            }
            return new RecyclerListView.Holder(new VersionCell(getContext()));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Row row = rows().get(position);
            if (holder.itemView instanceof StatusCell) {
                ((StatusCell) holder.itemView).bind(row.statusText, row.error);
            } else if (holder.itemView instanceof VersionCell) {
                ((VersionCell) holder.itemView).bind(row);
            }
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return holder.itemView instanceof VersionCell;
        }
    }

    private final class VersionCell extends FrameLayout {

        private final TextView dateView;
        private final TextView badgeView;
        private final ImageView copyView;
        private final TextView bodyView;
        private final TextView mediaView;
        private HgramHistoryManager.EditVersion version;

        VersionCell(Context context) {
            super(context);
            setPadding(dp(12), dp(6), dp(12), dp(6));
            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable background = new GradientDrawable();
            background.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            background.setCornerRadius(dp(12));
            card.setBackground(background);
            addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            LinearLayout header = new LinearLayout(context);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            dateView = new TextView(context);
            dateView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            dateView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            header.addView(dateView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

            badgeView = new TextView(context);
            badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            badgeView.setPadding(dp(8), dp(2), dp(8), dp(2));
            header.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            copyView = new ImageView(context);
            copyView.setContentDescription(LocaleController.getString(R.string.Copy));
            copyView.setImageResource(R.drawable.msg_copy);
            copyView.setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            copyView.setPadding(dp(8), dp(8), dp(8), dp(8));
            header.addView(copyView, LayoutHelper.createLinear(36, 36));
            copyView.setOnClickListener(v -> {
                if (version == null) {
                    return;
                }
                AndroidUtilities.addToClipboard(version.text == null ? "" : version.text);
                HgramHaptics.play(v, HgramHapticProfile.PLACE_LIST_ITEMS);
                Toast.makeText(getContext(), LocaleController.getString(R.string.HgramPrivacyEditCopied), Toast.LENGTH_SHORT).show();
            });

            bodyView = new TextView(context);
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            bodyView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            bodyView.setLineSpacing(dp(2), 1f);
            bodyView.setTextIsSelectable(true);
            card.addView(bodyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            mediaView = new TextView(context);
            mediaView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            mediaView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText));
            mediaView.setPadding(0, dp(6), 0, 0);
            card.addView(mediaView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }

        void bind(Row row) {
            version = row.version;
            if (version == null) {
                return;
            }
            dateView.setText(LocaleController.formatDateTime(version.date, true));
            String badge;
            if (row.current) {
                badge = LocaleController.getString(R.string.HgramPrivacyEditCurrent);
            } else if (version.original) {
                badge = LocaleController.getString(R.string.HgramPrivacyEditOriginal);
            } else {
                badge = LocaleController.formatString(R.string.HgramPrivacyEditRevision,
                        Math.max(1, row.index));
            }
            badgeView.setText(badge);
            int accent = row.current || version.original
                    ? Theme.getColor(Theme.key_windowBackgroundWhiteBlueText)
                    : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
            badgeView.setTextColor(accent);
            GradientDrawable badgeBackground = new GradientDrawable();
            badgeBackground.setColor(Theme.multAlpha(accent, 0.12f));
            badgeBackground.setCornerRadius(dp(8));
            badgeView.setBackground(badgeBackground);

            CharSequence text = version.text == null ? "" : version.text;
            SpannableStringBuilder builder = new SpannableStringBuilder(text);
            if (version.entities != null && !version.entities.isEmpty()) {
                MessageObject.addEntitiesToText(builder, version.entities, false, true, false, false);
            }
            CharSequence formatted = Emoji.replaceEmoji(builder, bodyView.getPaint().getFontMetricsInt(), false);
            bodyView.setText(formatted);

            boolean hasMedia = !TextUtils.isEmpty(version.mediaLocalPath) && new File(version.mediaLocalPath).isFile();
            if (!TextUtils.isEmpty(version.mediaLocalPath)) {
                mediaView.setVisibility(VISIBLE);
                String mediaLabel = hasMedia
                        ? LocaleController.getString(R.string.HgramPrivacyEditMedia)
                        : LocaleController.getString(R.string.HgramPrivacyMediaUnavailable);
                mediaView.setText(mediaLabel);
            } else {
                mediaView.setVisibility(GONE);
            }
        }
    }

    private static final class StatusCell extends FrameLayout {

        private final TextView textView;

        StatusCell(Context context) {
            super(context);
            setPadding(dp(24), dp(32), dp(24), dp(32));
            textView = new TextView(context);
            textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            textView.setGravity(Gravity.CENTER);
            textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
            addView(textView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        void bind(String text, boolean error) {
            textView.setText(error
                    ? LocaleController.getString(R.string.HgramPrivacyHistoryLoadError)
                    : text);
        }
    }
}
