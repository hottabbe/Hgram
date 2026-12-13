package org.telegram.messenger.hgram.privacy;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.NekoXConfig;
import xyz.nextalone.nagram.NaConfig;
import xyz.nextalone.nagram.hgram.HgramConfig;

/** Central policy for Hgram content restrictions, TTL retention and archived copies. */
public final class HgramContentPolicy {

    private HgramContentPolicy() {
    }

    public static boolean allowNoForwardsBypass() {
        // Original Nagram "Force copy" switch remains the only source of truth.
        return NaConfig.INSTANCE.getForceCopy().Bool();
    }

    /** Screenshots use the existing HgramSettings preference as the only source. */
    public static boolean allowScreenshots() {
        return HgramConfig.isAllowScreenshotsEnabled();
    }

    /** Old hidden global switch; kept for content windows, never for passcode/payment reasons. */
    public static boolean legacyGlobalFlagSecureDisabled() {
        return NekoXConfig.disableFlagSecure;
    }

    public static boolean hideSponsored() {
        // Keep the original Neko preference so existing choices survive the move to Hgram settings.
        return NekoConfig.hideSponsoredMessage.Bool();
    }

    public static boolean isPaidContent(MessageObject message) {
        return message != null && (message.isPaid()
                || message.isInvoice()
                || message.type == MessageObject.TYPE_PAID_MEDIA
                || message.hasRevealedExtendedMedia());
    }

    public static boolean isEncryptedContent(MessageObject message) {
        return message != null && (DialogObject.isEncryptedDialog(message.getDialogId())
                || message.messageOwner instanceof TLRPC.TL_message_secret);
    }

    /**
     * Supported cloud TTL/view-once media. E2E, payment and non-media content stay out of the
     * persistent archive even when the user enables the switch.
     */
    public static boolean shouldPreserveTtl(MessageObject message) {
        if (!HgramPrivacyConfig.get(HgramPrivacyConfig.Flag.SAVE_TTL)
                || message == null || message.messageOwner == null) {
            return false;
        }
        if (isEncryptedContent(message) || isPaidContent(message)) {
            return false;
        }
        if (!(message.messageOwner instanceof TLRPC.TL_message)) {
            return false;
        }
        final TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
        if (media == null || (media.photo == null && media.document == null)) {
            return false;
        }
        return media.ttl_seconds != 0 || message.messageOwner.ttl > 0;
    }

    public static boolean canSaveTtlToGallery(MessageObject message) {
        return shouldPreserveTtl(message);
    }

    /** Archived deleted messages can be re-sent as a local copy, never as a forward. */
    public static boolean isArchivedLocalCopy(MessageObject message) {
        return message != null && message.messageOwner != null && message.isHgramDeleted
                && !isEncryptedContent(message) && !isPaidContent(message);
    }

    public static boolean canForwardArchived(MessageObject message) {
        if (!isArchivedLocalCopy(message)) {
            return false;
        }
        if (message.type == MessageObject.TYPE_TEXT
                || message.type == MessageObject.TYPE_EMOJIS
                || message.type == MessageObject.TYPE_ARTICLE) {
            return true;
        }
        final TLRPC.MessageMedia media = MessageObject.getMedia(message.messageOwner);
        return media != null && (media.photo != null || media.document != null);
    }

    /** True when forwarding must be replaced by a locally uploaded copy. */
    public static boolean shouldUseLocalCopy(MessageObject message) {
        if (message == null || message.messageOwner == null || isPaidContent(message)
                || isEncryptedContent(message)) {
            return false;
        }
        if (message.isHgramDeleted) {
            return true;
        }
        if (!allowNoForwardsBypass()) {
            return false;
        }
        if (message.messageOwner.noforwards) {
            return true;
        }
        final MessagesController controller = MessagesController.getInstance(message.currentAccount);
        return controller != null && controller.isPeerNoForwards(message.getDialogId());
    }
}
