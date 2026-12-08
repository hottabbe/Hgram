package org.telegram.messenger.hgram.privacy;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.secretmedia.EncryptedFileInputStream;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Single background path for saving eligible cloud TTL media to the gallery.
 *
 * <p>Encrypted cache files are decrypted to a private app-cache temporary file first; `.enc`
 * bytes never reach MediaController / MediaStore. Android &lt; 29 copies even plain app-internal
 * sources to external app cache because MediaController rejects {@code /data/data/...} paths via
 * {@code isInternalUri}. All temporary cleanup happens on {@link Utilities#globalQueue}.</p>
 */
public final class HgramTtlMediaSaver {

    private static final int ENCRYPTED_KEY_SIZE = 32 + 16;
    private static final int BUFFER_SIZE = 64 * 1024;

    private HgramTtlMediaSaver() {
    }

    public static void save(Activity activity, int account, MessageObject messageObject,
                            Runnable onUnavailable) {
        if (activity == null || messageObject == null
                || !HgramContentPolicy.canSaveTtlToGallery(messageObject)) {
            postUnavailable(onUnavailable);
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            File temporary = null;
            try {
                final File source = resolveSource(account, messageObject);
                if (source == null || !source.isFile() || source.length() <= 0) {
                    postUnavailable(onUnavailable);
                    return;
                }
                final String sourceName = source.getName();
                final boolean encrypted = sourceName.endsWith(".enc");
                final String baseName = encrypted
                        ? sourceName.substring(0, sourceName.length() - 4) : sourceName;
                final String displayName = baseName;
                final File saveFile;
                if (encrypted || Build.VERSION.SDK_INT < 29) {
                    // Android <29 rejects /data/data paths inside MediaController.saveFile.
                    // Keep the decrypted/plain temporary outside internal storage.
                    final Context context = ApplicationLoader.applicationContext;
                    final File cacheDir = context == null ? null : context.getExternalCacheDir();
                    if (cacheDir == null) {
                        postUnavailable(onUnavailable);
                        return;
                    }
                    final File tempDir = new File(cacheDir, "hgram_ttl");
                    if (!tempDir.exists() && !tempDir.mkdirs()) {
                        postUnavailable(onUnavailable);
                        return;
                    }
                    final String extension = extensionOf(baseName);
                    temporary = new File(tempDir, "hgram_ttl_" + account + "_"
                            + System.nanoTime() + "." + extension);
                    if (encrypted) {
                        final File keyFile = new File(FileLoader.getInternalCacheDir(),
                                baseName + ".enc.key");
                        if (!keyFile.isFile() || keyFile.length() != ENCRYPTED_KEY_SIZE) {
                            postUnavailable(onUnavailable);
                            return;
                        }
                        try (InputStream input = new EncryptedFileInputStream(source, keyFile);
                             FileOutputStream output = new FileOutputStream(temporary)) {
                            copy(input, output);
                        }
                    } else {
                        try (InputStream input = new FileInputStream(source);
                             FileOutputStream output = new FileOutputStream(temporary)) {
                            copy(input, output);
                        }
                    }
                    if (!temporary.isFile() || temporary.length() <= 0
                            || temporary.length() != source.length()) {
                        postUnavailable(onUnavailable);
                        return;
                    }
                    saveFile = temporary;
                } else {
                    saveFile = source;
                }

                final File cleanup = temporary;
                final int type = messageObject.isRoundVideo() || messageObject.isVideo() ? 1
                        : messageObject.isVoice() || messageObject.isMusic() ? 3 : 0;
                AndroidUtilities.runOnUIThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        cleanupAsync(cleanup);
                        postUnavailable(onUnavailable);
                        return;
                    }
                    try {
                        MediaController.saveFileWithResult(saveFile.getAbsolutePath(), activity,
                                type, displayName, null, (uri, success) -> {
                                    cleanupAsync(cleanup);
                                    if (!success || uri == null) {
                                        postUnavailable(onUnavailable);
                                    }
                                }, true);
                    } catch (Throwable t) {
                        FileLog.e("Hgram: saveFile failed synchronously", t);
                        cleanupAsync(cleanup);
                        postUnavailable(onUnavailable);
                    }
                });
            } catch (Throwable t) {
                FileLog.e("Hgram: cannot prepare TTL media for gallery", t);
                cleanupAsync(temporary);
                postUnavailable(onUnavailable);
            }
        });
    }

    private static void copy(InputStream input, FileOutputStream output) throws Exception {
        final byte[] buffer = new byte[BUFFER_SIZE];
        int read;
        // EncryptedFileInputStream implements only read(byte[], off, len); use it explicitly.
        while ((read = input.read(buffer, 0, buffer.length)) > 0) {
            output.write(buffer, 0, read);
        }
        output.getFD().sync();
    }

    private static String extensionOf(String name) {
        final int dot = name.lastIndexOf('.');
        return dot >= 0 && dot + 1 < name.length() ? name.substring(dot + 1) : "dat";
    }

    private static void cleanupAsync(File file) {
        if (file == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        });
    }

    private static void postUnavailable(Runnable onUnavailable) {
        if (onUnavailable != null) {
            AndroidUtilities.runOnUIThread(onUnavailable);
        }
    }

    private static File resolveSource(int account, MessageObject messageObject) {
        final TLRPC.Message owner = messageObject.messageOwner;
        if (owner == null) {
            return null;
        }
        if (!TextUtils.isEmpty(owner.attachPath)) {
            final File attach = new File(owner.attachPath);
            if (attach.isFile() && attach.length() > 0) {
                return attach;
            }
        }
        File file = FileLoader.getInstance(account).getPathToMessage(owner);
        if (file != null && file.isFile() && file.length() > 0) {
            return file;
        }
        if (file != null) {
            final File encrypted = new File(file.getAbsolutePath() + ".enc");
            if (encrypted.isFile() && encrypted.length() > 0) {
                return encrypted;
            }
        }
        final TLRPC.Document document = messageObject.getDocument();
        if (document != null) {
            file = FileLoader.getInstance(account).getPathToAttach(document, null, true);
            if (file != null && file.isFile() && file.length() > 0) {
                return file;
            }
            if (file != null) {
                final File encrypted = new File(file.getAbsolutePath() + ".enc");
                if (encrypted.isFile() && encrypted.length() > 0) {
                    return encrypted;
                }
            }
        }
        return null;
    }
}
