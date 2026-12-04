package xyz.nextalone.nagram.hgram;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.SharedConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.AnimatedFileDrawable;

import static org.telegram.messenger.AndroidUtilities.dp;

/** Canvas pager owned by the leading cell of a compact media group. */
public final class HgramParallaxAlbum {
    public static final int NONE = 0;
    public static final int PRESSED = 1;
    public static final int HANDLED = 2;
    public static final int TAP = 3;

    private static final float PARALLAX = .20f;
    private static final float CONTENT_SCALE = 1.07f;
    private static final float MAX_EDGE_PULL = .25f;
    private static final FloatPropertyCompat<HgramParallaxAlbum> POSITION =
            new FloatPropertyCompat<HgramParallaxAlbum>("albumPosition") {
                @Override
                public float getValue(HgramParallaxAlbum album) {
                    return album.scrollPosition + album.edgePull;
                }

                @Override
                public void setValue(HgramParallaxAlbum album, float value) {
                    album.setPosition(value);
                }
            };

    private final View host;
    private final Card[] cards = new Card[3];
    private final ImageReceiver playback;
    private final RectF bounds = new RectF();
    private final RectF cardBounds = new RectF();
    private final Path viewportClip = new Path();
    private final Path cardClip = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SpringAnimation spring;
    private final int touchSlop;
    private final int minFling;
    private final int maxFling;
    private final Runnable resizePreviews = this::resizePreviews;
    private final Runnable refreshPlayback = this::updatePlayback;

    private MessageObject[] messages;
    private String[] counters;
    private int account;
    private int playbackIndex = -1;
    private boolean attached;
    private boolean visible = true;
    private float radius;
    private String filter;
    private float scrollPosition;
    // Only the visual rubber-band displacement can go outside the album.
    private float edgePull;
    private int pointer = -1;
    private float downX;
    private float downY;
    private float dragStart;
    private boolean dragging;
    private boolean vertical;
    private VelocityTracker velocity;
    private float filterWidth;
    private float filterHeight;
    private boolean resizePosted;

    public HgramParallaxAlbum(View host) {
        this.host = host;
        ViewConfiguration config = ViewConfiguration.get(host.getContext());
        touchSlop = config.getScaledTouchSlop();
        minFling = config.getScaledMinimumFlingVelocity();
        maxFling = config.getScaledMaximumFlingVelocity();
        for (int i = 0; i < cards.length; i++) {
            cards[i] = new Card(host);
        }
        playback = new ImageReceiver(host);
        playback.setUseSharedAnimationQueue(true);
        playback.setAllowLoadingOnAttachedOnly(true);
        playback.setAllowStartAnimation(false);
        playback.setDelegate((receiver, set, thumb, memCache) -> {
            if (set) {
                resumePlayback();
            }
        });
        text.setColor(Color.WHITE);
        text.setTextSize(dp(12));
        text.setTypeface(AndroidUtilities.bold());
        spring = new SpringAnimation(this, POSITION)
                .setSpring(new SpringForce().setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY).setStiffness(360f));
        spring.setMinimumVisibleChange(.001f);
        spring.addEndListener((animation, canceled, value, velocity) -> {
            if (!canceled) {
                setPosition(spring.getSpring().getFinalPosition());
                updatePlayback();
            }
        });
    }

    public static boolean supports(MessageObject message) {
        // Keep Telegram's native reveal and ephemeral-media handling for protected groups.
        TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
        return (message.isPhoto() || message.isVideo() || message.isGif()) && !message.isLivePhoto()
                && !message.isSensitive() && !message.isEphemeral() && !message.needDrawBluredPreview()
                && (media == null || !media.spoiler);
    }

    public void bind(MessageObject.GroupedMessages group, int account) {
        int count = group.messages.size();
        boolean same = getCount() == count && this.account == account;
        for (int i = 0; same && i < count; i++) {
            same = messages[i] == group.messages.get(group.reversed ? count - 1 - i : i);
        }
        if (same) {
            return;
        }
        clear();
        this.account = account;
        messages = new MessageObject[count];
        counters = new String[count];
        for (int i = 0; i < count; i++) {
            messages[i] = group.messages.get(group.reversed ? count - 1 - i : i);
            counters[i] = (i + 1) + " / " + count;
        }
    }

    public void clear() {
        spring.cancel();
        finishTouch();
        stopPlayback();
        host.removeCallbacks(resizePreviews);
        host.removeCallbacks(refreshPlayback);
        resizePosted = false;
        for (Card card : cards) {
            card.clear();
        }
        messages = null;
        counters = null;
        scrollPosition = 0;
        edgePull = 0;
        bounds.setEmpty();
        filter = null;
    }

    public void setAttached(boolean attached) {
        if (this.attached == attached) {
            return;
        }
        this.attached = attached;
        if (attached) {
            for (Card card : cards) {
                card.image.onAttachedToWindow();
            }
            playback.onAttachedToWindow();
            updateCards();
            updatePlayback();
        } else {
            spring.cancel();
            finishTouch();
            setPosition(getIndex());
            stopPlayback();
            for (Card card : cards) {
                card.clear();
                card.image.onDetachedFromWindow();
            }
            playback.onDetachedFromWindow();
        }
    }

    public void setVisible(boolean visible) {
        if (this.visible != visible) {
            this.visible = visible;
            host.removeCallbacks(refreshPlayback);
            host.post(refreshPlayback);
        }
    }

    public void setBounds(float x, float y, float width, float height, float radius) {
        if (bounds.left == x && bounds.top == y && bounds.width() == width
                && bounds.height() == height && this.radius == radius) {
            return;
        }
        // The footer can animate its height without changing the appropriate cache size.
        boolean sizeChanged = filter == null || Math.abs(filterWidth - width) > filterWidth * .2f
                || Math.abs(filterHeight - height) > filterHeight * .2f;
        bounds.set(x, y, x + width, y + height);
        this.radius = radius;
        viewportClip.rewind();
        viewportClip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
        if (sizeChanged && !bounds.isEmpty() && !resizePosted) {
            resizePosted = true;
            host.post(resizePreviews);
        }
    }

    private void resizePreviews() {
        resizePosted = false;
        if (messages == null || bounds.isEmpty()) {
            return;
        }
        // ImageLoader filters are in dp; prepare their keys outside drawing.
        filterWidth = bounds.width();
        filterHeight = bounds.height();
        int w = Math.max(1, (int) (filterWidth / AndroidUtilities.density));
        int h = Math.max(1, (int) (filterHeight / AndroidUtilities.density));
        filter = w + "_" + h;
        for (Card card : cards) {
            card.clear();
        }
        updateCards();
        updatePlayback();
    }

    public int getCount() {
        return messages == null ? 0 : messages.length;
    }

    public int getIndex() {
        return Math.round(scrollPosition);
    }

    public MessageObject getCurrentMessage() {
        return messages == null ? null : messages[getIndex()];
    }

    public boolean contains(float x, float y) {
        return messages != null && bounds.contains(x, y);
    }

    public boolean step(int delta) {
        int target = getIndex() + delta;
        if (messages == null || target < 0 || target >= getCount()) {
            return false;
        }
        settle(target, 0);
        return true;
    }

    public ImageReceiver getPlaceImage(MessageObject message, boolean closing) {
        if (messages == null || bounds.isEmpty()) {
            return null;
        }
        int index = getIndex();
        if (closing) {
            for (int i = 0; i < messages.length; i++) {
                if (sameMessage(messages[i], message)) {
                    index = i;
                    break;
                }
            }
        }
        if (!sameMessage(messages[index], message)) {
            return null;
        }
        if (closing) {
            spring.cancel();
            finishTouch();
            setPosition(index);
            updatePlayback();
        }
        Card card = getCard(index);
        if (card == null || !card.image.hasBitmapImage()) {
            return null;
        }
        card.image.setImageCoords(bounds);
        // PhotoViewer derives the clipping insets from the full bitmap region and the
        // ImageReceiver bounds. Compute both at rest, including the pager's cover zoom.
        int bitmapWidth = card.image.getBitmapWidth();
        int bitmapHeight = card.image.getBitmapHeight();
        if (bitmapWidth > 0 && bitmapHeight > 0) {
            float scale = CONTENT_SCALE * Math.max(bounds.width() / bitmapWidth, bounds.height() / bitmapHeight);
            float halfWidth = bitmapWidth * scale / 2f;
            float halfHeight = bitmapHeight * scale / 2f;
            card.image.getDrawRegion().set(bounds.centerX() - halfWidth, bounds.centerY() - halfHeight,
                    bounds.centerX() + halfWidth, bounds.centerY() + halfHeight);
        }
        card.image.setRoundRadius(Math.round(radius));
        return card.image;
    }

    private static boolean sameMessage(MessageObject first, MessageObject second) {
        return first == second || second != null && first.getId() == second.getId()
                && first.getDialogId() == second.getDialogId();
    }

    public int onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            finishTouch();
            if (!contains(event.getX(), event.getY())) {
                return NONE;
            }
            pointer = event.getPointerId(0);
            downX = event.getX();
            downY = event.getY();
            velocity = VelocityTracker.obtain();
            velocity.addMovement(event);
            return PRESSED;
        }
        if (pointer == -1) {
            return NONE;
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN || bounds.isEmpty()) {
            if (dragging) {
                settle(getIndex(), 0);
            }
            finishTouch();
            return HANDLED;
        }
        int pointerIndex = event.findPointerIndex(pointer);
        if (pointerIndex < 0) {
            return HANDLED;
        }
        velocity.addMovement(event);
        float dx = event.getX(pointerIndex) - downX;
        float dy = event.getY(pointerIndex) - downY;
        if (action == MotionEvent.ACTION_MOVE) {
            if (!dragging && !vertical && Math.max(Math.abs(dx), Math.abs(dy)) > touchSlop) {
                vertical = Math.abs(dy) >= Math.abs(dx);
                if (!vertical) {
                    spring.cancel();
                    dragging = true;
                    // Recover the finger-space position if another drag catches the edge spring.
                    dragStart = scrollPosition + edgePull / (MAX_EDGE_PULL - Math.abs(edgePull));
                    playback.stopAnimation();
                    if (host.getParent() != null) {
                        host.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
            }
            if (dragging) {
                float raw = dragStart - layoutDirection() * dx / bounds.width();
                setPosition(rubberBand(raw, getCount()));
            }
            return dragging || vertical ? HANDLED : PRESSED;
        }
        if (action == MotionEvent.ACTION_UP) {
            boolean tap = !dragging && !vertical && !spring.isRunning()
                    && Math.max(Math.abs(dx), Math.abs(dy)) <= touchSlop
                    && contains(event.getX(pointerIndex), event.getY(pointerIndex))
                    && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout();
            if (dragging) {
                velocity.computeCurrentVelocity(1000, maxFling);
                float speed = -layoutDirection() * velocity.getXVelocity(pointer);
                float fling = Math.abs(speed) >= minFling && edgePull == 0 ? speed / bounds.width() : 0;
                int target = flingTarget(scrollPosition, fling, getCount());
                float springSpeed = clamp(speed / bounds.width(), -4f, 4f);
                finishTouch();
                settle(target, springSpeed);
            } else {
                finishTouch();
            }
            return tap ? TAP : HANDLED;
        }
        return HANDLED;
    }

    private void finishTouch() {
        if (dragging && host.getParent() != null) {
            host.getParent().requestDisallowInterceptTouchEvent(false);
        }
        dragging = false;
        vertical = false;
        pointer = -1;
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    private void settle(int target, float speed) {
        spring.cancel();
        playback.stopAnimation();
        float displacement = target - scrollPosition - edgePull;
        // Initial velocity must not push the critical spring through its destination.
        float limit = 18f * Math.abs(displacement);
        spring.setStartVelocity(displacement > 0 ? clamp(speed, 0, limit) : clamp(speed, -limit, 0));
        spring.animateToFinalPosition(target);
    }

    private void setPosition(float position) {
        scrollPosition = clamp(position, 0, Math.max(0, getCount() - 1));
        edgePull = position - scrollPosition;
        updateCards();
        host.postInvalidateOnAnimation();
    }

    private void updateCards() {
        if (!attached || messages == null || filter == null) {
            return;
        }
        int index = getIndex();
        int first = Math.max(0, index - 1);
        int last = Math.min(getCount() - 1, index + 1);
        for (Card card : cards) {
            if (card.index < first || card.index > last) {
                card.clear();
            }
        }
        for (int i = first; i <= last; i++) {
            Card card = cards[i % cards.length];
            if (card.index != i) {
                card.bind(account, i, messages[i], filter);
            }
        }
    }

    private Card getCard(int index) {
        Card card = cards[index % cards.length];
        return card.index == index ? card : null;
    }

    private void updatePlayback() {
        MessageObject message = getCurrentMessage();
        if (message == null || !attached || !visible || filter == null || dragging || spring.isRunning()
                || HgramConfig.isAntiPeekActive()
                || !(message.isGif() ? SharedConfig.isAutoplayGifs() : message.isVideo() && SharedConfig.isAutoplayVideo())
                || message.isSending()
                || !(message.mediaExists || message.attachPathExists || message.canStreamVideo()
                     && DownloadController.getInstance(account).canDownloadMedia(message))) {
            stopPlayback();
            return;
        }
        int index = getIndex();
        if (playbackIndex != index) {
            stopPlayback();
            playbackIndex = index;
            playback.setCurrentAccount(account);
            ImageLocation file = message.attachPathExists
                    ? ImageLocation.getForVideoPath(message.messageOwner.attachPath)
                    : ImageLocation.getForDocument(message.getDocument());
            TLRPC.Document document = message.getDocument();
            playback.setImage(file, ImageLoader.AUTOPLAY_FILTER, null, document == null ? 0 : document.size,
                    null, message, 0);
        }
        resumePlayback();
    }

    private void resumePlayback() {
        if (visible && attached && playbackIndex == getIndex() && !dragging && !spring.isRunning()) {
            AnimatedFileDrawable animation = playback.getAnimation();
            if (animation != null && !animation.isRunning()) {
                playback.startAnimation();
            }
        }
    }

    private void stopPlayback() {
        if (playbackIndex != -1) {
            playback.stopAnimation();
            playback.setImageBitmap((Drawable) null);
            playbackIndex = -1;
        }
    }

    public boolean draw(Canvas canvas, int background) {
        if (messages == null || bounds.isEmpty()) {
            return false;
        }
        int save = canvas.save();
        canvas.clipPath(viewportClip);
        paint.setColor(background);
        canvas.drawRect(bounds, paint);
        float position = scrollPosition + edgePull;
        int left = (int) Math.floor(scrollPosition);
        drawCard(canvas, left, position);
        if (left + 1 < getCount()) {
            drawCard(canvas, left + 1, position);
        }
        Card active = getCard(getIndex());
        if (active == null || active.image.getVisible()) {
            String label = counters[getIndex()];
            float right = bounds.right - dp(8);
            float top = bounds.top + dp(8);
            float x = right - text.measureText(label) - dp(14);
            paint.setColor(0xB8000000);
            canvas.drawRoundRect(x, top, right, top + dp(22), dp(11), dp(11), paint);
            canvas.drawText(label, x + dp(7), top + dp(15), text);
        }
        canvas.restoreToCount(save);
        return true;
    }

    private void drawCard(Canvas canvas, int index, float position) {
        float relative = layoutDirection() * (index - position);
        if (Math.abs(relative) >= 1f) {
            return;
        }
        Card card = getCard(index);
        if (card == null) {
            return;
        }
        if (!card.image.getVisible()) {
            return;
        }
        float distance = Math.abs(relative);
        float width = bounds.width();
        cardBounds.set(bounds);
        cardBounds.offset(relative * width, 0);
        cardBounds.inset(0, bounds.height() * .025f * distance);
        int save = canvas.save();
        cardClip.rewind();
        cardClip.addRoundRect(cardBounds, radius, radius, Path.Direction.CW);
        canvas.clipPath(cardClip);
        // The extra crop includes the full parallax excursion plus the base 7% zoom.
        float shift = -relative * PARALLAX * width;
        float scale = CONTENT_SCALE + 2f * PARALLAX * distance;
        float extraX = width * (scale - 1f) / 2f;
        float extraY = cardBounds.height() * (scale - 1f) / 2f;
        card.image.setImageCoords(cardBounds.left - extraX + shift, cardBounds.top - extraY,
                width * scale, cardBounds.height() * scale);
        card.image.draw(canvas);
        boolean playing = false;
        if (visible && playbackIndex == index && !dragging && !spring.isRunning()) {
            AnimatedFileDrawable animation = playback.getAnimation();
            if (animation != null && animation.hasBitmap()) {
                playback.setImageCoords(card.image.getImageX(), card.image.getImageY(),
                        card.image.getImageWidth(), card.image.getImageHeight());
                playback.draw(canvas);
                playing = true;
            }
        }
        paint.setColor(((int) (distance * 65)) << 24);
        canvas.drawRect(cardBounds, paint);
        if (card.duration != null) {
            drawVideoBadge(canvas, card, playing);
        } else {
            drawProgress(canvas, card, false);
        }
        canvas.restoreToCount(save);
    }

    private void drawVideoBadge(Canvas canvas, Card card, boolean playing) {
        float left = cardBounds.left + dp(8);
        float top = cardBounds.top + dp(8);
        float right = left + card.durationWidth + dp(30);
        paint.setColor(0xB8000000);
        canvas.drawRoundRect(left, top, right, top + dp(22), dp(11), dp(11), paint);
        canvas.drawText(card.duration, left + dp(8), top + dp(15), text);
        float x = right - dp(13);
        float y = top + dp(11);
        paint.setColor(Color.WHITE);
        canvas.drawRect(x - dp(4), y - dp(2), x - dp(1), y + dp(2), paint);
        cardClip.rewind();
        cardClip.moveTo(x - dp(2), y - dp(2));
        cardClip.lineTo(x + dp(1), y - dp(5));
        cardClip.lineTo(x + dp(1), y + dp(5));
        cardClip.lineTo(x - dp(2), y + dp(2));
        cardClip.close();
        canvas.drawPath(cardClip, paint);
        paint.setStrokeWidth(dp(1));
        canvas.drawLine(x + dp(3), y - dp(2), x + dp(7), y + dp(2), paint);
        canvas.drawLine(x + dp(7), y - dp(2), x + dp(3), y + dp(2), paint);
        if (!playing) {
            drawProgress(canvas, card, true);
        }
    }

    private void drawProgress(Canvas canvas, Card card, boolean showPlay) {
        long[] sizes = ImageLoader.getInstance().getFileProgressSizes(card.fileName);
        float progress = sizes != null && sizes[1] > 0 ? sizes[0] / (float) sizes[1] : 0;
        boolean loading = sizes != null && progress < 1f;
        if (!showPlay && !loading) {
            return;
        }
        float x = cardBounds.centerX();
        float y = cardBounds.centerY();
        paint.setColor(0x99000000);
        canvas.drawCircle(x, y, dp(21), paint);
        paint.setColor(Color.WHITE);
        if (loading) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            canvas.drawArc(x - dp(16), y - dp(16), x + dp(16), y + dp(16),
                    -90, Math.max(8f, 360f * progress), false, paint);
            paint.setStyle(Paint.Style.FILL);
        } else {
            cardClip.rewind();
            cardClip.moveTo(x - dp(5), y - dp(8));
            cardClip.lineTo(x + dp(8), y);
            cardClip.lineTo(x - dp(5), y + dp(8));
            cardClip.close();
            canvas.drawPath(cardClip, paint);
        }
    }

    private static float layoutDirection() {
        return LocaleController.isRTL ? -1f : 1f;
    }

    static int flingTarget(float position, float pagesPerSecond, int count) {
        float projected = position + clamp(.15f * pagesPerSecond, -.65f, .65f);
        return Math.round(clamp(projected, 0, count - 1));
    }

    static float rubberBand(float position, int count) {
        float clamped = clamp(position, 0, count - 1);
        float excess = position - clamped;
        return clamped + excess * MAX_EDGE_PULL / (1f + Math.abs(excess));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private final class Card implements DownloadController.FileDownloadProgressListener {
        final ImageReceiver image;
        int index = -1;
        int observerTag;
        int account;
        String fileName;
        String duration;
        float durationWidth;

        Card(View host) {
            image = new ImageReceiver(host);
            image.setAllowLoadingOnAttachedOnly(true);
            image.setAllowStartAnimation(false);
        }

        void clear() {
            if (index != -1) {
                DownloadController.getInstance(account).removeLoadingFileObserver(this);
                image.setImageBitmap((Drawable) null);
                image.setVisible(true, false);
                index = -1;
            }
        }

        void bind(int account, int index, MessageObject message, String filter) {
            this.index = index;
            if (observerTag == 0 || this.account != account) {
                observerTag = DownloadController.getInstance(account).generateObserverTag();
            }
            this.account = account;
            fileName = message.isSending() ? message.messageOwner.attachPath : message.getFileName();
            if (fileName != null && !fileName.isEmpty() && (message.isSending() || !message.mediaExists)) {
                DownloadController.getInstance(account).addLoadingFileObserver(fileName, this);
            }
            boolean video = message.isVideo();
            duration = video ? AndroidUtilities.formatDuration((int) message.getDuration(), false)
                    : message.isGif() ? "GIF" : null;
            durationWidth = duration == null ? 0 : text.measureText(duration);
            image.setCurrentAccount(account);
            TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
            TLRPC.Document document = message.getDocument();
            TLRPC.Photo photo = media == null ? null : media.photo;
            if (photo != null) {
                TLRPC.PhotoSize full = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, AndroidUtilities.getPhotoSize());
                TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(photo.sizes, 40);
                image.setImage(ImageLocation.getForPhoto(full, photo), filter,
                        ImageLocation.getForPhoto(thumb, photo), "b1", message.strippedThumb, 0, "jpg", message, 1);
            } else if (document != null) {
                TLRPC.PhotoSize full = FileLoader.getClosestPhotoSizeWithSize(document.thumbs, AndroidUtilities.getPhotoSize());
                TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 40);
                ImageLocation poster = ImageLocation.getForDocument(full, document);
                String posterFilter = filter;
                if (poster == null) {
                    if (message.attachPathExists || message.mediaExists) {
                        poster = message.attachPathExists ? ImageLocation.getForVideoPath(message.messageOwner.attachPath)
                                : ImageLocation.getForDocument(document);
                    } else {
                        poster = ImageLocation.getForDocument(MessageObject.getDocumentVideoThumb(document), document);
                    }
                    if (poster != null) {
                        posterFilter += "_pframe";
                    }
                }
                image.setImage(poster, posterFilter, ImageLocation.getForDocument(thumb, document),
                        "b1", message.strippedThumb, 0, null, message, 1);
            }
        }

        @Override
        public int getObserverTag() {
            return observerTag;
        }

        @Override
        public void onFailedDownload(String fileName, boolean canceled) {
            host.invalidate();
        }

        @Override
        public void onSuccessDownload(String fileName) {
            host.post(() -> {
                if (index >= 0 && fileName.equals(this.fileName)) {
                    MessageObject message = messages[index];
                    message.mediaExists = true;
                    image.setImageBitmap((Drawable) null);
                    bind(account, index, message, filter);
                    updatePlayback();
                    host.invalidate();
                }
            });
        }

        @Override
        public void onProgressDownload(String fileName, long downloaded, long total) {
            host.postInvalidateOnAnimation();
        }

        @Override
        public void onProgressUpload(String fileName, long uploaded, long total, boolean encrypted) {
            host.postInvalidateOnAnimation();
        }
    }
}
