package tw.nekomimi.nekogram.settings;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.RecyclerListView;

import xyz.nextalone.nagram.hgram.HgramConfig;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.telegram.messenger.AndroidUtilities.dp;

/** Local examples only. This view never reads the user's messages or photos. */
final class HgramSettingsPreviewCell extends LinearLayout implements Theme.Colorable {
    private final Theme.ResourcesProvider provider;
    private final LinearLayout stage;
    private final TextView caption;
    private final TextView first;
    private final TextView second;
    private final Album album;

    HgramSettingsPreviewCell(Context context, Theme.ResourcesProvider provider, boolean chat) {
        super(context);
        this.provider = provider;
        setLayoutParams(new RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        setOrientation(VERTICAL);
        setTag(RecyclerListView.TAG_NOT_SECTION);
        setPadding(dp(12), dp(6), dp(12), dp(12));
        stage = new LinearLayout(context);
        stage.setOrientation(VERTICAL);
        stage.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        stage.setMinimumHeight(dp(120));
        stage.setPadding(dp(16), dp(12), dp(16), dp(12));
        stage.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        addView(stage, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        if (chat) {
            first = bubble(context);
            second = bubble(context);
            album = null;
        } else {
            first = second = null;
            album = new Album(context);
            stage.addView(album, new LayoutParams(MATCH_PARENT, dp(112)));
        }
        caption = new TextView(context);
        caption.setGravity(Gravity.CENTER);
        caption.setTextSize(13);
        caption.setPadding(0, dp(7), 0, 0);
        caption.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(caption, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        updateColors();
    }

    private TextView bubble(Context context) {
        TextView view = new TextView(context);
        view.setTextSize(16);
        view.setPadding(dp(13), dp(8), dp(13), dp(8));
        LayoutParams params = new LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        params.topMargin = dp(3);
        stage.addView(view, params);
        return view;
    }

    @Override
    public void updateColors() {
        int bg = Theme.getColor(Theme.key_windowBackgroundWhite, provider);
        int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, provider);
        stage.setBackground(Theme.createRoundRectDrawable(dp(16), ColorUtils.blendARGB(bg, accent, .13f)));
        caption.setTextColor(ColorUtils.blendARGB(bg,
                Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, provider), .68f));
        if (album != null) {
            album.invalidate();
        } else {
            for (TextView view : new TextView[]{first, second}) {
                view.setBackground(Theme.createRoundRectDrawable(dp(14),
                        Theme.getColor(Theme.key_chat_outBubble, provider)));
                view.setTextColor(Theme.getColor(Theme.key_chat_messageTextOut, provider));
            }
        }
    }

    void bind() {
        if (album == null) {
            boolean merged = HgramConfig.isShortMessageMergeEnabled();
            String one = LocaleController.getString(R.string.HgramPreviewFirst);
            String two = LocaleController.getString(R.string.HgramPreviewSecond);
            first.setText(merged ? one + "\n" + two : one);
            second.setText(two);
            second.setVisibility(merged ? GONE : VISIBLE);
            caption.setText(LocaleController.getString(merged
                    ? R.string.HgramPreviewMerged : R.string.HgramPreviewSeparate));
        } else {
            album.compact = HgramConfig.isCompactMediaAlbumsEnabled();
            album.invalidate();
            caption.setText(LocaleController.getString(album.compact
                    ? R.string.HgramPreviewSinglePhoto : R.string.HgramPreviewAlbum));
        }
    }

    private final class Album extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private boolean compact;

        Album(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = Math.min(getWidth(), dp(240));
            float h = getHeight();
            canvas.translate((getWidth() - w) / 2f, 0);
            photo(canvas, 0, 0, compact ? w : w * .6f - dp(1), h, Theme.key_avatar_backgroundBlue);
            if (compact) {
                for (int i = -1; i <= 1; i++) {
                    paint.setColor(i == -1 ? 0xffffffff : 0x80ffffff);
                    canvas.drawCircle(w / 2 + i * dp(10), h - dp(11), dp(3), paint);
                }
            } else {
                photo(canvas, w * .6f + dp(1), 0, w, h / 2 - dp(1), Theme.key_avatar_backgroundOrange);
                photo(canvas, w * .6f + dp(1), h / 2 + dp(1), w, h, Theme.key_avatar_backgroundViolet);
            }
        }

        private void photo(Canvas canvas, float left, float top, float right, float bottom, int key) {
            int sky = Theme.getColor(key, provider);
            float width = right - left;
            float height = bottom - top;
            canvas.save();
            canvas.translate(left, top);
            rect.set(0, 0, width, height);
            path.rewind();
            path.addRoundRect(rect, dp(9), dp(9), Path.Direction.CW);
            canvas.clipPath(path);
            canvas.drawColor(ColorUtils.blendARGB(sky, 0xffffffff, .53f));
            paint.setColor(0xe6ffffff);
            canvas.drawCircle(width * .74f, height * .28f, height * .12f, paint);
            path.rewind();
            path.moveTo(0, height * .66f);
            path.lineTo(width * .3f, height * .24f);
            path.lineTo(width, height);
            path.lineTo(0, height);
            paint.setColor(sky);
            canvas.drawPath(path, paint);
            path.rewind();
            path.moveTo(0, height);
            path.lineTo(width * .74f, height * .47f);
            path.lineTo(width, height * .68f);
            path.lineTo(width, height);
            paint.setColor(ColorUtils.blendARGB(sky, 0xff000000, .25f));
            canvas.drawPath(path, paint);
            canvas.restore();
        }
    }
}
