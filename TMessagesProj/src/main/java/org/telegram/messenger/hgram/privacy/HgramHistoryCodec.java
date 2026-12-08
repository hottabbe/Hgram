package org.telegram.messenger.hgram.privacy;

import android.text.TextUtils;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;

/**
 * Binary codec for the local privacy history.
 *
 * <p>Messages are stored exactly as {@code cache4.db} stores them (a native TL blob), so a future
 * layer change can still be skipped instead of crashing a chat. {@link NativeByteBuffer} is always
 * returned to its pool in {@code finally}; the trailing {@code attachPath} of outgoing messages is
 * read with the stable account user id and then cleared, so a stale cache path is never resurrected.
 *
 * <p>Everything here is pure Java/native-buffer code and thread-safe: no UI or database access.
 */
public final class HgramHistoryCodec {

    /** Defensive cap: a corrupt row must not make us allocate/parse an unbounded blob. */
    private static final int MAX_MESSAGE_BLOB_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ENTITIES = 10_000;

    private HgramHistoryCodec() {
    }

    /** Serializes a message with NativeByteBuffer or returns {@code null} if it cannot encode. */
    public static byte[] serializeMessage(TLRPC.Message message) {
        if (message == null) {
            return null;
        }
        NativeByteBuffer buffer = null;
        try {
            buffer = new NativeByteBuffer(message.getObjectSize());
            message.serializeToStream(buffer);
            int length = buffer.position();
            if (length <= 0 || length > MAX_MESSAGE_BLOB_BYTES) {
                return null;
            }
            byte[] bytes = new byte[length];
            buffer.rewind();
            buffer.buffer.get(bytes);
            return bytes;
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot serialize message " + message.id, t);
            return null;
        } finally {
            if (buffer != null) {
                buffer.reuse();
            }
        }
    }

    /**
     * Deserializes a stored message. Returns {@code null} for a corrupt/oversized/unsupported blob.
     *
     * @param currentUserId stable account user id used by the trailing attach-path format
     */
    public static TLRPC.Message deserializeMessage(byte[] blob, long currentUserId) {
        if (blob == null || blob.length == 0 || blob.length > MAX_MESSAGE_BLOB_BYTES) {
            return null;
        }
        NativeByteBuffer buffer = null;
        try {
            buffer = new NativeByteBuffer(blob.length);
            buffer.buffer.put(blob);
            buffer.rewind();
            int constructor = buffer.readInt32(false);
            TLRPC.Message message = TLRPC.Message.TLdeserialize(buffer, constructor, false);
            if (message == null) {
                return null;
            }
            // Consume the optional trailing attach path only when the serialized format contains it.
            try {
                message.readAttachPath(buffer, currentUserId);
            } catch (Throwable ignored) {
                // A truncated trailer must not invalidate the message body.
            }
            // Never resurrect a cache path from an old blob; the manager sets the archive path.
            message.attachPath = "";
            return message;
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot deserialize stored message", t);
            return null;
        } finally {
            if (buffer != null) {
                buffer.reuse();
            }
        }
    }

    /** Serializes an entity list; only non-null entities are written. */
    public static byte[] serializeEntities(ArrayList<TLRPC.MessageEntity> entities) {
        SerializedData data = null;
        try {
            int count = 0;
            if (entities != null) {
                for (int i = 0; i < entities.size(); i++) {
                    if (entities.get(i) != null) {
                        count++;
                    }
                }
            }
            data = new SerializedData(4 + count * 16);
            data.writeInt32(count);
            if (entities != null) {
                for (int i = 0; i < entities.size(); i++) {
                    TLRPC.MessageEntity entity = entities.get(i);
                    if (entity != null) {
                        entity.serializeToStream(data);
                    }
                }
            }
            return data.toByteArray();
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot serialize entities", t);
            return null;
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
    }

    /** Deserializes an entity list; stops at the first unknown constructor. */
    public static ArrayList<TLRPC.MessageEntity> deserializeEntities(byte[] blob) {
        ArrayList<TLRPC.MessageEntity> result = new ArrayList<>();
        if (blob == null || blob.length == 0 || blob.length > MAX_MESSAGE_BLOB_BYTES) {
            return result;
        }
        SerializedData data = null;
        try {
            data = new SerializedData(blob);
            int count = data.readInt32(false);
            if (count <= 0 || count > MAX_ENTITIES) {
                return result;
            }
            for (int i = 0; i < count; i++) {
                int constructor = data.readInt32(false);
                TLRPC.MessageEntity entity = TLRPC.MessageEntity.TLdeserialize(data, constructor, false);
                if (entity == null) {
                    // Unknown/newer constructor: keep the prefix, never guess the remaining layout.
                    break;
                }
                result.add(entity);
            }
        } catch (Throwable t) {
            FileLog.e("HgramHistory: cannot deserialize entities", t);
        } finally {
            if (data != null) {
                data.cleanup();
            }
        }
        return result;
    }

    /**
     * True when the visible content is unchanged. Used to reject {@code updateEditMessage} noise
     * (reactions, views, inline keyboards, link previews) before a revision is written.
     */
    public static boolean sameContent(TLRPC.Message oldMessage, TLRPC.Message newMessage) {
        if (oldMessage == null || newMessage == null) {
            return false;
        }
        if (!TextUtils.equals(oldMessage.message, newMessage.message)) {
            return false;
        }
        if (!sameEntities(oldMessage.entities, newMessage.entities)) {
            return false;
        }
        return TextUtils.equals(mediaIdentity(oldMessage), mediaIdentity(newMessage));
    }

    /**
     * Identity of the attached media for revision de-duplication. A web page is deliberately
     * ignored: {@code updateEditMessage} also fires when only its preview changed.
     */
    public static String mediaIdentity(TLRPC.Message message) {
        if (message == null) {
            return "";
        }
        TLRPC.MessageMedia media = MessageObject.getMedia(message);
        if (media == null
                || media instanceof TLRPC.TL_messageMediaEmpty
                || media instanceof TLRPC.TL_messageMediaWebPage) {
            return "";
        }
        StringBuilder builder = new StringBuilder(media.getClass().getSimpleName());
        TLRPC.Photo photo = MessageObject.getPhoto(message);
        if (photo != null) {
            builder.append(":p").append(photo.id);
        }
        TLRPC.Document document = MessageObject.getDocument(message);
        if (document != null) {
            builder.append(":d").append(document.id);
        }
        return builder.toString();
    }

    private static boolean sameEntities(ArrayList<TLRPC.MessageEntity> a, ArrayList<TLRPC.MessageEntity> b) {
        int sizeA = a == null ? 0 : a.size();
        int sizeB = b == null ? 0 : b.size();
        if (sizeA != sizeB) {
            return false;
        }
        for (int i = 0; i < sizeA; i++) {
            if (!sameEntity(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameEntity(TLRPC.MessageEntity a, TLRPC.MessageEntity b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.getClass() != b.getClass()) {
            return false;
        }
        if (a.offset != b.offset || a.length != b.length) {
            return false;
        }
        if (!TextUtils.equals(a.url, b.url) || !TextUtils.equals(a.language, b.language)) {
            return false;
        }
        if (a instanceof TLRPC.TL_messageEntityMentionName) {
            return ((TLRPC.TL_messageEntityMentionName) a).user_id
                    == ((TLRPC.TL_messageEntityMentionName) b).user_id;
        }
        if (a instanceof TLRPC.TL_inputMessageEntityMentionName) {
            return ((TLRPC.TL_inputMessageEntityMentionName) a).user_id
                    == ((TLRPC.TL_inputMessageEntityMentionName) b).user_id;
        }
        if (a instanceof TLRPC.TL_messageEntityCustomEmoji) {
            return ((TLRPC.TL_messageEntityCustomEmoji) a).document_id
                    == ((TLRPC.TL_messageEntityCustomEmoji) b).document_id;
        }
        return true;
    }
}
