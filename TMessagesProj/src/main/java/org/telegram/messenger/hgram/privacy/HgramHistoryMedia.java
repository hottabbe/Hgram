package org.telegram.messenger.hgram.privacy;

import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Collection;
import java.util.Locale;

/**
 * Media preservation for the local privacy history.
 *
 * <p>The source file is opened on the storage thread, before {@code FileLoader.deleteFiles} runs.
 * A POSIX descriptor keeps the data readable after the path is unlinked, so the expensive copy can
 * happen later on {@code HgramHistoryQueue} without racing the cache cleanup. Files are capped at
 * {@link #MAX_FILE_BYTES}; larger media is still archived as a text/blob snapshot, only the file is
 * skipped.
 */
public final class HgramHistoryMedia {

    public static final String MEDIA_DIR_NAME = "hgram_history_media";
    /** Hard cap for one preserved media file. */
    public static final long MAX_FILE_BYTES = 100L * 1024L * 1024L;

    private static final int MAX_DIRECTORY_DEPTH = 8;

    private HgramHistoryMedia() {
    }

    /**
     * Opens the best local copy of a message attachment. Must be called on the storage thread,
     * before the original file can be deleted.
     *
     * @return a handle to copy later, or {@code null} when there is no local file / it is too large
     */
    public static PendingCopy open(int account, TLRPC.Message message) {
        if (message == null) {
            return null;
        }
        File source = resolveSource(account, message);
        if (source == null) {
            return null;
        }
        long size = source.length();
        if (size <= 0 || size > MAX_FILE_BYTES) {
            return null;
        }
        FileInputStream stream = null;
        try {
            stream = new FileInputStream(source);
            FileChannel channel = stream.getChannel();
            long channelSize = channel.size();
            if (channelSize <= 0 || channelSize > MAX_FILE_BYTES) {
                closeQuietly(stream);
                return null;
            }
            return new PendingCopy(source, stream, channelSize, extensionOf(message));
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot open media " + source, t);
            closeQuietly(stream);
            return null;
        }
    }

    /** Creates a unique, private destination path inside the account's media directory. */
    public static File createDestination(long userId, long dialogId, int messageId, String extension) {
        File dir = userDirectory(userId);
        if (dir == null) {
            return null;
        }
        final String ext = sanitizeExtension(extension);
        final long now = System.currentTimeMillis();
        for (int attempt = 0; attempt < 32; attempt++) {
            String name = dialogId + "_" + messageId + "_" + now + (attempt == 0 ? "" : "_" + attempt) + "." + ext;
            File destination = new File(dir, name);
            try {
                if (destination.createNewFile()) {
                    // Best effort owner-only permissions; app-private storage is already private.
                    destination.setReadable(true, true);
                    destination.setWritable(true, true);
                    return destination;
                }
            } catch (Throwable t) {
                FileLog.e("HgramHistory: cannot create media destination", t);
                return null;
            }
        }
        return null;
    }

    /** Copies from the pre-opened descriptor. Safe to call off the storage/UI threads. */
    public static boolean copy(PendingCopy pending, File destination) {
        if (pending == null || pending.stream == null || destination == null) {
            return false;
        }
        FileOutputStream out = null;
        boolean success = false;
        try {
            out = new FileOutputStream(destination);
            FileChannel in = pending.stream.getChannel();
            FileChannel outChannel = out.getChannel();
            long position = 0;
            long remaining = pending.size;
            while (remaining > 0) {
                long written = in.transferTo(position, remaining, outChannel);
                if (written <= 0) {
                    break;
                }
                position += written;
                remaining -= written;
            }
            if (remaining > 0) {
                // Some FUSE/SD-card providers return 0 from transferTo; fall back to a buffer copy.
                in.position(position);
                byte[] buffer = new byte[64 * 1024];
                while (remaining > 0) {
                    int read = in.read(ByteBuffer.wrap(buffer, 0, (int) Math.min(buffer.length, remaining)));
                    if (read <= 0) {
                        break;
                    }
                    out.write(buffer, 0, read);
                    remaining -= read;
                }
            }
            out.getFD().sync();
            success = remaining == 0 && destination.length() == pending.size;
        } catch (Throwable t) {
            FileLog.e("HgramHistory: media copy failed", t);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            if (!success) {
                //noinspection ResultOfMethodCallIgnored
                destination.delete();
            }
        }
        return success;
    }

    public static void close(PendingCopy pending) {
        if (pending != null) {
            closeQuietly(pending.stream);
            pending.stream = null;
        }
    }

    /** The private directory for one stable account user id. */
    public static File userDirectory(long userId) {
        File root = rootDirectory();
        if (root == null) {
            return null;
        }
        File dir = new File(root, Long.toString(userId));
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return null;
        }
        return dir;
    }

    /** Existing per-user directory without creating it (for size accounting). */
    public static File existingUserDirectory(long userId) {
        File root = rootDirectory();
        if (root == null) {
            return null;
        }
        File dir = new File(root, Long.toString(userId));
        return dir.isDirectory() ? dir : null;
    }

    /** Recursively sums file sizes below {@code directory}; never follows symlinks out of it. */
    public static long directorySize(File directory) {
        if (directory == null || !directory.isDirectory()) {
            return 0;
        }
        long total = 0;
        String rootPath;
        try {
            rootPath = directory.getCanonicalPath();
        } catch (IOException e) {
            rootPath = directory.getAbsolutePath();
        }
        File[] children = directory.listFiles();
        if (children == null) {
            return 0;
        }
        for (File child : children) {
            total += sizeOf(child, rootPath, 0);
        }
        return total;
    }

    /**
     * Deletes the given paths if they are inside the history media root.
     *
     * @return the number of bytes that existed before deletion
     */
    public static long deleteFiles(Collection<String> paths) {
        if (paths == null || paths.isEmpty()) {
            return 0;
        }
        long freed = 0;
        for (String path : paths) {
            if (TextUtils.isEmpty(path)) {
                continue;
            }
            File file = new File(path);
            if (!isInsideMediaRoot(file)) {
                FileLog.e("HgramHistory: refusing to delete outside media root: " + path);
                continue;
            }
            long length = file.length();
            if (file.isFile() && file.delete()) {
                freed += Math.max(0, length);
            }
        }
        return freed;
    }

    /** Removes the per-user directory if it became empty. */
    public static void pruneEmptyDirectories(long userId) {
        File dir = new File(rootDirectory(), Long.toString(userId));
        File[] children = dir.listFiles();
        if (children != null && children.length == 0) {
            //noinspection ResultOfMethodCallIgnored
            dir.delete();
        }
    }

    /**
     * Deletes every file under one owner's directory (and the directory itself). Used by a full
     * per-owner clear to remove orphan copies that have no database row. Never touches another
     * owner's directory.
     *
     * @return bytes that existed before deletion
     */
    public static long deleteUserMedia(long userId) {
        File dir = existingUserDirectory(userId);
        if (dir == null) {
            return 0;
        }
        long[] freed = new long[1];
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isFile()) {
                    long length = child.length();
                    if (child.delete()) {
                        freed[0] += Math.max(0, length);
                    }
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        dir.delete();
        return freed[0];
    }

    private static File resolveSource(int account, TLRPC.Message message) {
        if (!TextUtils.isEmpty(message.attachPath)) {
            File attach = new File(message.attachPath);
            if (attach.isFile() && attach.length() > 0) {
                return attach;
            }
        }
        try {
            FileLoader loader = FileLoader.getInstance(account);
            // Do not block the storage thread on the per-account file-path queue: a cache miss
            // simply falls back to the deterministic default path below.
            File path = loader.getPathToMessage(message, false);
            if (path != null && path.isFile() && path.length() > 0) {
                return path;
            }
            path = loader.getPathToMessage(message, false, false);
            if (path != null && path.isFile() && path.length() > 0) {
                return path;
            }
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot resolve media path", t);
        }
        return null;
    }

    private static String extensionOf(TLRPC.Message message) {
        try {
            TLRPC.Document document = MessageObject.getDocument(message);
            if (document != null) {
                String name = FileLoader.getDocumentFileName(document);
                if (!TextUtils.isEmpty(name)) {
                    int dot = name.lastIndexOf('.');
                    if (dot >= 0 && dot + 1 < name.length()) {
                        return name.substring(dot + 1);
                    }
                }
                String mime = document.mime_type;
                if (!TextUtils.isEmpty(mime)) {
                    String fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                    if (!TextUtils.isEmpty(fromMime)) {
                        return fromMime;
                    }
                }
            } else if (MessageObject.getPhoto(message) != null) {
                return "jpg";
            }
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot resolve media extension", t);
        }
        return "bin";
    }

    private static String sanitizeExtension(String extension) {
        if (TextUtils.isEmpty(extension)) {
            return "bin";
        }
        StringBuilder builder = new StringBuilder(extension.length());
        String lower = extension.toLowerCase(Locale.US);
        for (int i = 0; i < lower.length() && builder.length() < 10; i++) {
            char c = lower.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
                builder.append(c);
            }
        }
        return builder.length() == 0 ? "bin" : builder.toString();
    }

    private static long sizeOf(File file, String rootPath, int depth) {
        if (file == null || depth > MAX_DIRECTORY_DEPTH) {
            return 0;
        }
        try {
            String canonical = file.getCanonicalPath();
            if (!canonical.equals(rootPath) && !canonical.startsWith(rootPath + File.separator)) {
                return 0;
            }
            if (file.isFile()) {
                return Math.max(0, file.length());
            }
            if (!file.isDirectory()) {
                return 0;
            }
            File[] children = file.listFiles();
            if (children == null) {
                return 0;
            }
            long total = 0;
            for (File child : children) {
                total += sizeOf(child, rootPath, depth + 1);
            }
            return total;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static boolean isInsideMediaRoot(File file) {        try {
            File root = rootDirectory();
            if (root == null) {
                return false;
            }
            String rootPath = root.getCanonicalPath();
            String path = file.getCanonicalPath();
            return path.startsWith(rootPath + File.separator);
        } catch (Throwable t) {
            return false;
        }
    }

    private static File rootDirectory() {
        File filesDir = ApplicationLoader.applicationContext == null
                ? null : ApplicationLoader.applicationContext.getFilesDir();
        if (filesDir == null) {
            filesDir = ApplicationLoader.getFilesDirFixed();
        }
        if (filesDir == null) {
            return null;
        }
        File root = new File(filesDir, MEDIA_DIR_NAME);
        if ((!root.isDirectory() && !root.mkdirs()) || !root.isDirectory()) {
            return null;
        }
        return root;
    }

    private static void closeQuietly(FileInputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** Handle to a source file whose descriptor was opened before the file could be unlinked. */
    public static final class PendingCopy {
        public final File source;
        public final long size;
        public final String extension;
        FileInputStream stream;

        private PendingCopy(File source, FileInputStream stream, long size, String extension) {
            this.source = source;
            this.stream = stream;
            this.size = size;
            this.extension = extension;
        }
    }
}
