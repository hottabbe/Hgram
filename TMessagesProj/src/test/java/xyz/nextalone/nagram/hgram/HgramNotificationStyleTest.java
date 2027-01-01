package xyz.nextalone.nagram.hgram;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Icon;
import android.widget.RemoteViews;

import androidx.core.app.NotificationCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.telegram.messenger.ApplicationLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class HgramNotificationStyleTest {

    @Before
    public void setUp() {
        ApplicationLoader.applicationContext = ApplicationProvider.getApplicationContext();
    }

    @Test
    public void customBigContentBuildsWithCaption() {
        final Bitmap bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888);
        final RemoteViews views = HgramNotificationStyle.buildBigContentView(
                bitmap, "caption", null);
        assertNotNull(views);
        bitmap.recycle();
    }

    @Test
    public void customBigContentRejectsMissingBitmap() {
        assertNull(HgramNotificationStyle.buildBigContentView(null, "caption", null));
    }

    @Test
    public void mediaStyleKeepsExplicitLowAndMinPriority() {
        final Bitmap bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888);
        for (int priority : new int[]{
                NotificationCompat.PRIORITY_LOW, NotificationCompat.PRIORITY_MIN}) {
            final NotificationCompat.Builder builder = new NotificationCompat.Builder(
                    ApplicationLoader.applicationContext);
            builder.setPriority(priority);
            HgramNotificationStyle.apply(builder, bitmap, 1, "caption", null, null);
            assertEquals(priority, builder.build().priority);
        }
        bitmap.recycle();
    }

    @Test
    public void mediaBodyDoesNotRepeatConversationSender() {
        final StringBuilder body = new StringBuilder();
        HgramNotificationStyle.appendMessageLine(body, "📷 Alice: caption", "Alice", "Alice", true);
        HgramNotificationStyle.appendMessageLine(body, "🎞 Video", "Alice", "Alice", true);
        assertEquals("📷 Alice: caption\n\n🎞 Video", body.toString());
    }

    @Test
    public void mediaBodyKeepsGroupSender() {
        final StringBuilder body = new StringBuilder();
        HgramNotificationStyle.appendMessageLine(body, "📷 Photo", "Alice", "Group", false);
        assertEquals("Alice: 📷 Photo", body.toString());
    }

    @Test
    public void mediaStyleSetsSenderAsLargeIcon() {
        final Bitmap picture = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888);
        final Bitmap avatar = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        final NotificationCompat.Builder builder = new NotificationCompat.Builder(
                ApplicationLoader.applicationContext);
        HgramNotificationStyle.apply(builder, picture, 1, "caption", null,
                IconCompat.createWithBitmap(avatar));
        final Icon icon = builder.build().getLargeIcon();
        assertNotNull(icon);
        final BitmapDrawable drawable = (BitmapDrawable) icon.loadDrawable(
                ApplicationLoader.applicationContext);
        assertEquals(avatar.getWidth(), drawable.getBitmap().getWidth());
    }
}
